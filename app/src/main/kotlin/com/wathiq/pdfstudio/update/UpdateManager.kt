package com.wathiq.pdfstudio.update

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * In-app update engine backed by GitHub Releases of the public
 * `DRAGON-SO/Wathiq-PDF-Studio` repository. No extra dependencies: plain
 * [HttpURLConnection] (HTTPS only, GitHub hosts only) and `org.json`
 * for the GitHub release document. The pure decisions live in
 * [UpdatePolicy] and [UpdateManifestParser] so JVM unit tests cover them.
 *
 * Safety properties:
 * - An update is offered only when the metadata `versionCode` is strictly
 *   greater than the installed one, so an equal/older release can never
 *   produce a phantom update loop.
 * - The APK URL comes only from the release asset matching the metadata's
 *   `apkAssetName`, cross-checked against the asset `digest`/`size` when
 *   GitHub provides them.
 * - Before install, the downloaded file must match the metadata SHA-256,
 *   package name, versionCode, and versionName, and its signing
 *   certificates must match the installed app's exactly (zero
 *   certificates are rejected).
 * - Installation always goes through a [PackageInstaller] session with
 *   user action required; nothing is ever installed silently.
 */
@Singleton
class UpdateManager @Inject constructor(
    @ApplicationContext private val context: Context
) {

    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val stateLock = Any()

    @Volatile
    private var downloadJob: Job? = null

    @Volatile
    private var installJob: Job? = null

    /** Live download connection, disconnected on cancel to unblock reads. */
    @Volatile
    private var activeConnection: HttpURLConnection? = null

    private val prefs
        get() = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    // ------------------------------------------------------------------ check

    /**
     * Checks the latest GitHub release for a newer version.
     *
     * Automatic checks ([manual] = false) run at most once per
     * [AUTO_CHECK_INTERVAL_MS], never re-offer a dismissed versionCode, and
     * fail silently back to [UpdateState.Idle] (or the previously known
     * [UpdateState.Available]). Manual checks always run, always show a
     * dismissed version again, and surface failures as [UpdateState.Failed].
     */
    suspend fun checkForUpdate(manual: Boolean) {
        val previous: UpdateState
        synchronized(stateLock) {
            when (_state.value) {
                is UpdateState.Checking,
                is UpdateState.Downloading,
                is UpdateState.Verifying,
                is UpdateState.ReadyToInstall,
                is UpdateState.Installing -> return
                else -> Unit
            }
            if (!manual &&
                !UpdatePolicy.isAutoCheckDue(
                    lastCheckMs = prefs.getLong(KEY_LAST_CHECK_MS, 0L),
                    nowMs = System.currentTimeMillis(),
                    intervalMs = AUTO_CHECK_INTERVAL_MS
                )
            ) {
                return
            }
            previous = _state.value
            _state.value = UpdateState.Checking
        }
        // Record the attempt so automatic checks stay throttled even when
        // the network or GitHub rate limit fails.
        prefs.edit().putLong(KEY_LAST_CHECK_MS, System.currentTimeMillis()).apply()

        try {
            val update = withContext(Dispatchers.IO) { fetchLatestUpdate() }
            synchronized(stateLock) {
                _state.value = when {
                    update == null -> UpdateState.UpToDate
                    !manual &&
                        prefs.getLong(KEY_DISMISSED_VERSION_CODE, -1L) == update.versionCode ->
                        UpdateState.Idle
                    else -> UpdateState.Available(update)
                }
            }
        } catch (e: CancellationException) {
            synchronized(stateLock) { _state.value = restoreAfterAutoFailure(previous) }
            throw e
        } catch (e: UpdateException) {
            onCheckFailure(manual, previous, e.reason)
        } catch (e: Exception) {
            onCheckFailure(manual, previous, UpdateFailure.NETWORK)
        }
    }

    private fun onCheckFailure(manual: Boolean, previous: UpdateState, reason: UpdateFailure) {
        synchronized(stateLock) {
            _state.value = if (manual) {
                val known = (previous as? UpdateState.Available)?.update
                    ?: (previous as? UpdateState.Failed)?.update
                UpdateState.Failed(reason, known)
            } else {
                restoreAfterAutoFailure(previous)
            }
        }
    }

    private fun restoreAfterAutoFailure(previous: UpdateState): UpdateState =
        if (previous is UpdateState.Available) previous else UpdateState.Idle

    /**
     * Returns the advertised update, or null when the latest release is not
     * strictly newer than the installed version. Throws [UpdateException]
     * with a precise [UpdateFailure] otherwise.
     */
    private fun fetchLatestUpdate(): AvailableUpdate? {
        val releaseBytes = fetchBytes(
            url = LATEST_RELEASE_URL,
            accept = ACCEPT_GITHUB_JSON,
            maxBytes = MAX_RELEASE_JSON_BYTES,
            notFoundReason = UpdateFailure.NO_RELEASE
        )
        val release = parseJsonObject(releaseBytes)
        val assets = release.optJSONArray("assets")
            ?: throw UpdateException(UpdateFailure.BAD_METADATA)

        val metadataAsset = findAsset(assets, METADATA_ASSET_NAME)
            ?: throw UpdateException(UpdateFailure.BAD_METADATA)
        val metadataUrl = assetDownloadUrl(metadataAsset)
        val metadataBytes = fetchBytes(
            url = metadataUrl,
            accept = ACCEPT_JSON,
            maxBytes = MAX_METADATA_BYTES,
            notFoundReason = UpdateFailure.BAD_METADATA
        )
        val metadata = UpdateManifestParser.parse(String(metadataBytes, Charsets.UTF_8))
            ?: throw UpdateException(UpdateFailure.BAD_METADATA)

        // Already on this (or a newer) version: report up-to-date without
        // requiring the APK asset to be present or intact, so a manual
        // check on the latest release always answers "latest version".
        if (metadata.versionCode <= currentVersionCode()) return null

        val apkAsset = findAsset(assets, metadata.apkAssetName)
            ?: throw UpdateException(UpdateFailure.BAD_METADATA)
        val apkUrl = assetDownloadUrl(apkAsset)
        crossCheckAsset(apkAsset, metadata)

        val candidate = AvailableUpdate(
            versionCode = metadata.versionCode,
            versionName = metadata.versionName,
            notesAr = metadata.notesAr,
            notesEn = metadata.notesEn,
            apkUrl = apkUrl,
            apkSizeBytes = metadata.sizeBytes,
            sha256 = metadata.sha256
        )
        // Final phantom-update guard (strictly greater versionCode only).
        return (UpdatePolicy.decide(currentVersionCode(), candidate)
            as? UpdateState.Available)?.update
    }

    private fun findAsset(assets: JSONArray, name: String): JSONObject? {
        for (i in 0 until assets.length()) {
            val asset = assets.optJSONObject(i) ?: continue
            if (asset.optString("name") == name) {
                val state = asset.optString("state")
                if (state.isNotEmpty() && state != "uploaded") {
                    throw UpdateException(UpdateFailure.BAD_METADATA)
                }
                return asset
            }
        }
        return null
    }

    private fun assetDownloadUrl(asset: JSONObject): String {
        val url = asset.optString("browser_download_url")
        if (url.isBlank() || !UpdatePolicy.isAllowedHttpsUrl(url)) {
            throw UpdateException(UpdateFailure.BAD_METADATA)
        }
        return url
    }

    /** Cross-checks the APK asset against the metadata when GitHub reports them. */
    private fun crossCheckAsset(asset: JSONObject, metadata: UpdateMetadata) {
        val digest = asset.optString("digest")
        if (digest.isNotEmpty()) {
            val expected = "sha256:" + metadata.sha256
            if (!digest.equals(expected, ignoreCase = true)) {
                throw UpdateException(UpdateFailure.BAD_METADATA)
            }
        }
        if (asset.has("size") && !asset.isNull("size")) {
            val assetSize = asset.optLong("size", -1L)
            if (assetSize != metadata.sizeBytes) {
                throw UpdateException(UpdateFailure.BAD_METADATA)
            }
        }
    }

    // --------------------------------------------------------------- download

    /**
     * Starts downloading the currently [UpdateState.Available] update (or
     * retries after a [UpdateState.Failed] that carries one). If the target
     * file already exists with a matching SHA-256, the download is skipped
     * and the state goes straight through verification to
     * [UpdateState.ReadyToInstall].
     */
    fun startDownload() {
        val update: AvailableUpdate
        synchronized(stateLock) {
            update = when (val current = _state.value) {
                is UpdateState.Available -> current.update
                is UpdateState.Failed -> current.update ?: return
                else -> return
            }
            if (downloadJob?.isActive == true || installJob?.isActive == true) return
            _state.value = UpdateState.Downloading(update, 0L, update.apkSizeBytes)
        }
        downloadJob = scope.launch { runDownload(update) }
    }

    /** Cancels an in-progress download and deletes the partial file. */
    fun cancelDownload() {
        val job = downloadJob
        if (job?.isActive == true) {
            activeConnection?.disconnect()
            job.cancel()
        }
    }

    private suspend fun runDownload(update: AvailableUpdate) {
        val dir = updatesDir()
        val target = File(dir, apkFileName(update))
        val partial = File(dir, apkFileName(update) + PARTIAL_SUFFIX)
        try {
            if (!dir.exists() && !dir.mkdirs()) {
                throw UpdateException(UpdateFailure.DOWNLOAD_FAILED)
            }
            // Drop APKs of other versions left in cache (e.g. a ready
            // update superseded by a newer release) so cache/updates
            // never accumulates stale installers.
            dir.listFiles()?.forEach { file ->
                if (file != target && file != partial &&
                    file.name.startsWith("wathiq-") &&
                    (file.name.endsWith(".apk") ||
                        file.name.endsWith(".apk" + PARTIAL_SUFFIX))
                ) {
                    file.delete()
                }
            }

            // Already downloaded and intact: never download twice.
            if (target.isFile &&
                target.length() == update.apkSizeBytes &&
                sha256Hex(target) == update.sha256
            ) {
                setState(UpdateState.Verifying(update))
                val failure = verifyPackage(target, update)
                if (failure != null) {
                    target.delete()
                    setState(UpdateState.Failed(failure, update))
                } else {
                    setState(UpdateState.ReadyToInstall(update))
                }
                return
            }
            target.delete()
            partial.delete()

            downloadToFile(update, partial)
            if (partial.length() != update.apkSizeBytes) {
                partial.delete()
                throw UpdateException(UpdateFailure.DOWNLOAD_FAILED)
            }
            if (!partial.renameTo(target)) {
                // Same directory, so this should not happen; fall back to copy.
                partial.inputStream().use { input ->
                    FileOutputStream(target).use { output -> input.copyTo(output) }
                }
                partial.delete()
            }

            setState(UpdateState.Verifying(update))
            if (sha256Hex(target) != update.sha256) {
                target.delete()
                setState(UpdateState.Failed(UpdateFailure.HASH_MISMATCH, update))
                return
            }
            val failure = verifyPackage(target, update)
            if (failure != null) {
                target.delete()
                setState(UpdateState.Failed(failure, update))
                return
            }
            setState(UpdateState.ReadyToInstall(update))
        } catch (e: CancellationException) {
            partial.delete()
            setState(UpdateState.Failed(UpdateFailure.CANCELLED, update))
        } catch (e: UpdateException) {
            partial.delete()
            setState(UpdateState.Failed(e.reason, update))
        } catch (e: Exception) {
            partial.delete()
            val reason = if (currentCoroutineContext().isActive) {
                UpdateFailure.DOWNLOAD_FAILED
            } else {
                UpdateFailure.CANCELLED
            }
            setState(UpdateState.Failed(reason, update))
        } finally {
            activeConnection = null
        }
    }

    private suspend fun downloadToFile(update: AvailableUpdate, partial: File) {
        val connection = openConnection(
            url = update.apkUrl,
            accept = ACCEPT_OCTET_STREAM,
            readTimeoutMs = DOWNLOAD_READ_TIMEOUT_MS
        )
        activeConnection = connection
        try {
            val code = connection.responseCode
            if (code != HttpURLConnection.HTTP_OK) {
                throw UpdateException(
                    httpFailure(
                        code,
                        UpdateFailure.DOWNLOAD_FAILED,
                        UpdateFailure.DOWNLOAD_FAILED
                    )
                )
            }
            val contentLength = connection.contentLengthLong
            if (contentLength > 0L && contentLength != update.apkSizeBytes) {
                throw UpdateException(UpdateFailure.DOWNLOAD_FAILED)
            }
            connection.inputStream.use { input ->
                FileOutputStream(partial).use { output ->
                    val buffer = ByteArray(BUFFER_SIZE)
                    var downloaded = 0L
                    var lastReported = 0L
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        downloaded += read
                        if (downloaded > update.apkSizeBytes) {
                            throw UpdateException(UpdateFailure.DOWNLOAD_FAILED)
                        }
                        output.write(buffer, 0, read)
                        if (downloaded - lastReported >= PROGRESS_STEP_BYTES ||
                            downloaded == update.apkSizeBytes
                        ) {
                            lastReported = downloaded
                            setState(
                                UpdateState.Downloading(
                                    update, downloaded, update.apkSizeBytes
                                )
                            )
                        }
                    }
                    output.flush()
                }
            }
        } catch (e: IOException) {
            // A disconnect from cancelDownload() surfaces here as IOException
            // while the coroutine is cancelled; report it as cancellation.
            currentCoroutineContext().ensureActive()
            throw UpdateException(UpdateFailure.DOWNLOAD_FAILED)
        } finally {
            connection.disconnect()
            if (activeConnection === connection) activeConnection = null
        }
    }

    // ---------------------------------------------------------------- install

    /**
     * Installs the verified APK via a [PackageInstaller] session. The user
     * always confirms through the system UI; nothing is installed silently.
     * Without the unknown-sources permission the state becomes
     * [UpdateState.Failed] with [UpdateFailure.INSTALL_PERMISSION_DENIED];
     * call [openInstallPermissionSettings] and then [install] again.
     */
    fun install() {
        val update: AvailableUpdate
        synchronized(stateLock) {
            update = when (val current = _state.value) {
                is UpdateState.ReadyToInstall -> current.update
                is UpdateState.Failed -> {
                    if (current.reason != UpdateFailure.INSTALL_PERMISSION_DENIED &&
                        current.reason != UpdateFailure.INSTALL_FAILED
                    ) {
                        return
                    }
                    current.update ?: return
                }
                else -> return
            }
            if (downloadJob?.isActive == true || installJob?.isActive == true) return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                !context.packageManager.canRequestPackageInstalls()
            ) {
                _state.value =
                    UpdateState.Failed(UpdateFailure.INSTALL_PERMISSION_DENIED, update)
                return
            }
            _state.value = UpdateState.Verifying(update)
        }
        installJob = scope.launch { runInstall(update) }
    }

    private suspend fun runInstall(update: AvailableUpdate) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !context.packageManager.canRequestPackageInstalls()
        ) {
            setState(UpdateState.Failed(UpdateFailure.INSTALL_PERMISSION_DENIED, update))
            return
        }
        val apk = File(updatesDir(), apkFileName(update))
        if (!apk.isFile || apk.length() != update.apkSizeBytes) {
            setState(UpdateState.Failed(UpdateFailure.DOWNLOAD_FAILED, update))
            return
        }
        // Re-verify immediately before handing the file to the installer.
        if (sha256Hex(apk) != update.sha256) {
            apk.delete()
            setState(UpdateState.Failed(UpdateFailure.HASH_MISMATCH, update))
            return
        }
        val failure = verifyPackage(apk, update)
        if (failure != null) {
            apk.delete()
            setState(UpdateState.Failed(failure, update))
            return
        }

        setState(UpdateState.Installing(update))
        val installer = context.packageManager.packageInstaller
        var sessionId = -1
        try {
            val params = PackageInstaller.SessionParams(
                PackageInstaller.SessionParams.MODE_FULL_INSTALL
            ).apply {
                setAppPackageName(context.packageName)
                setSize(apk.length())
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    setRequireUserAction(
                        PackageInstaller.SessionParams.USER_ACTION_REQUIRED
                    )
                }
            }
            sessionId = installer.createSession(params)
            UpdateInstallBridge.register { status -> onInstallStatus(status, update) }
            installer.openSession(sessionId).use { session ->
                session.openWrite(APK_SESSION_NAME, 0L, apk.length()).use { output ->
                    FileInputStream(apk).use { input -> input.copyTo(output) }
                    session.fsync(output)
                }
                session.commit(installStatusSender(sessionId))
            }
            // Terminal result arrives via UpdateInstallReceiver.
        } catch (e: Exception) {
            UpdateInstallBridge.clear()
            if (sessionId >= 0) {
                try {
                    installer.abandonSession(sessionId)
                } catch (ignored: Exception) {
                    // Session may already be gone; the failure state stands.
                }
            }
            setState(UpdateState.Failed(UpdateFailure.INSTALL_FAILED, update))
        }
    }

    private fun installStatusSender(sessionId: Int): android.content.IntentSender {
        val intent = Intent(context, UpdateInstallReceiver::class.java)
            .setAction(UpdateInstallReceiver.ACTION)
            .setPackage(context.packageName)
        // FLAG_MUTABLE is required so PackageInstaller can fill in the
        // status extras; the intent itself is explicit and app-private.
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        return PendingIntent.getBroadcast(context, sessionId, intent, flags).intentSender
    }

    private fun onInstallStatus(status: Int, update: AvailableUpdate) {
        when (status) {
            PackageInstaller.STATUS_SUCCESS -> {
                File(updatesDir(), apkFileName(update)).delete()
                setState(UpdateState.UpToDate)
            }
            PackageInstaller.STATUS_FAILURE_ABORTED ->
                setState(UpdateState.Failed(UpdateFailure.CANCELLED, update))
            else ->
                setState(UpdateState.Failed(UpdateFailure.INSTALL_FAILED, update))
        }
    }

    /** Opens the system screen where the user can allow installs from this app. */
    fun openInstallPermissionSettings() {
        val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:" + context.packageName)
            )
        } else {
            Intent(Settings.ACTION_SECURITY_SETTINGS)
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(intent)
        } catch (e: Exception) {
            // No settings screen available; the failure state remains visible.
        }
    }

    // -------------------------------------------------------------------- misc

    /**
     * Dismisses the currently offered update. Its versionCode is remembered
     * so automatic checks do not offer it again; a manual check still does.
     */
    fun dismissAvailable() {
        synchronized(stateLock) {
            val current = _state.value
            if (current is UpdateState.Available) {
                prefs.edit()
                    .putLong(KEY_DISMISSED_VERSION_CODE, current.update.versionCode)
                    .apply()
                _state.value = UpdateState.Idle
            }
        }
    }

    /**
     * Clears a failure: back to [UpdateState.Available] when an update is
     * known (so the user can retry), otherwise [UpdateState.Idle].
     */
    fun resetFailure() {
        synchronized(stateLock) {
            val current = _state.value
            if (current is UpdateState.Failed) {
                _state.value = current.update
                    ?.let { UpdateState.Available(it) }
                    ?: UpdateState.Idle
            }
        }
    }

    private fun setState(newState: UpdateState) {
        synchronized(stateLock) { _state.value = newState }
    }

    private fun updatesDir(): File = File(context.cacheDir, UPDATES_DIR_NAME)

    private fun apkFileName(update: AvailableUpdate): String =
        "wathiq-" + update.versionCode + ".apk"

    // ------------------------------------------------------------- verification

    /**
     * Verifies package name, versionCode (strictly newer than installed and
     * equal to the metadata), versionName (equal to the metadata, so the
     * version the user was shown is the version inside the APK), and
     * signing certificates of the APK at [apk]. Returns the failure
     * reason, or null when the APK is acceptable.
     */
    private fun verifyPackage(apk: File, update: AvailableUpdate): UpdateFailure? {
        val pm = context.packageManager
        val archive = archivePackageInfo(pm, apk.absolutePath)
            ?: return UpdateFailure.PACKAGE_MISMATCH
        if (archive.packageName != context.packageName) {
            return UpdateFailure.PACKAGE_MISMATCH
        }
        val archiveVersion = versionCodeOf(archive)
        if (archiveVersion < currentVersionCode()) return UpdateFailure.DOWNGRADE
        if (archiveVersion != update.versionCode) return UpdateFailure.PACKAGE_MISMATCH
        if (archive.versionName != update.versionName) {
            return UpdateFailure.PACKAGE_MISMATCH
        }

        val installed = installedPackageInfo(pm) ?: return UpdateFailure.SIGNATURE_MISMATCH
        val archiveCerts = certificateFingerprints(archive)
        val installedCerts = certificateFingerprints(installed)
        if (archiveCerts.isEmpty() || installedCerts.isEmpty()) {
            return UpdateFailure.SIGNATURE_MISMATCH
        }
        if (archiveCerts != installedCerts) return UpdateFailure.SIGNATURE_MISMATCH
        return null
    }

    private fun signingFlags(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            @Suppress("DEPRECATION")
            PackageManager.GET_SIGNATURES
        }

    private fun archivePackageInfo(pm: PackageManager, path: String): PackageInfo? =
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageArchiveInfo(
                    path,
                    PackageManager.PackageInfoFlags.of(signingFlags().toLong())
                )
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageArchiveInfo(path, signingFlags())
            }
        } catch (e: Exception) {
            null
        }

    private fun installedPackageInfo(pm: PackageManager): PackageInfo? =
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(
                    context.packageName,
                    PackageManager.PackageInfoFlags.of(signingFlags().toLong())
                )
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(context.packageName, signingFlags())
            }
        } catch (e: Exception) {
            null
        }

    private fun currentVersionCode(): Long {
        val info = try {
            context.packageManager.getPackageInfo(context.packageName, 0)
        } catch (e: Exception) {
            return Long.MAX_VALUE // Unknown installed version: offer nothing.
        }
        return versionCodeOf(info)
    }

    private fun versionCodeOf(info: PackageInfo): Long =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.longVersionCode
        } else {
            @Suppress("DEPRECATION")
            info.versionCode.toLong()
        }

    /** SHA-256 fingerprints of the signing certificates; empty if none. */
    private fun certificateFingerprints(info: PackageInfo): Set<String> {
        val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.signingInfo?.apkContentsSigners
        } else {
            @Suppress("DEPRECATION")
            info.signatures
        } ?: return emptySet()
        val digest = MessageDigest.getInstance("SHA-256")
        return signatures.mapTo(mutableSetOf()) { signature ->
            digest.reset()
            digest.digest(signature.toByteArray()).toHex()
        }
    }

    private suspend fun sha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(BUFFER_SIZE)
            while (true) {
                currentCoroutineContext().ensureActive()
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().toHex()
    }

    private fun ByteArray.toHex(): String =
        joinToString("") { byte -> "%02x".format(byte) }

    // -------------------------------------------------------------------- HTTP

    private class UpdateException(val reason: UpdateFailure) : Exception()

    /**
     * Opens a GET connection, following redirects manually so every hop is
     * re-validated as HTTPS on a GitHub host. The caller owns the returned
     * connection and must disconnect it.
     */
    private fun openConnection(
        url: String,
        accept: String,
        readTimeoutMs: Int = READ_TIMEOUT_MS
    ): HttpURLConnection {
        var current = url
        repeat(MAX_REDIRECTS + 1) { hop ->
            if (!UpdatePolicy.isAllowedHttpsUrl(current)) {
                throw UpdateException(UpdateFailure.BAD_METADATA)
            }
            val connection = URL(current).openConnection() as HttpURLConnection
            connection.instanceFollowRedirects = false
            connection.requestMethod = "GET"
            connection.connectTimeout = CONNECT_TIMEOUT_MS
            connection.readTimeout = readTimeoutMs
            connection.useCaches = false
            connection.setRequestProperty("Accept", accept)
            connection.setRequestProperty("User-Agent", userAgent())
            connection.setRequestProperty("Accept-Encoding", "identity")
            if (URL(current).host == GITHUB_API_HOST) {
                connection.setRequestProperty("X-GitHub-Api-Version", GITHUB_API_VERSION)
            }
            val code = try {
                connection.responseCode
            } catch (e: IOException) {
                connection.disconnect()
                throw e
            }
            if (code == HttpURLConnection.HTTP_MOVED_PERM ||
                code == HttpURLConnection.HTTP_MOVED_TEMP ||
                code == HttpURLConnection.HTTP_SEE_OTHER ||
                code == 307 || code == 308
            ) {
                val location = connection.getHeaderField("Location")
                connection.disconnect()
                if (location.isNullOrBlank() || hop == MAX_REDIRECTS) {
                    throw UpdateException(UpdateFailure.NETWORK)
                }
                current = URL(URL(current), location).toString()
            } else {
                return connection
            }
        }
        throw UpdateException(UpdateFailure.NETWORK)
    }

    private fun fetchBytes(
        url: String,
        accept: String,
        maxBytes: Int,
        notFoundReason: UpdateFailure
    ): ByteArray {
        val connection = try {
            openConnection(url, accept)
        } catch (e: UpdateException) {
            throw e
        } catch (e: IOException) {
            throw UpdateException(UpdateFailure.NETWORK)
        }
        try {
            val code = connection.responseCode
            if (code != HttpURLConnection.HTTP_OK) {
                throw UpdateException(
                    httpFailure(code, notFoundReason, UpdateFailure.NETWORK)
                )
            }
            if (connection.contentLengthLong > maxBytes) {
                throw UpdateException(UpdateFailure.BAD_METADATA)
            }
            return readCapped(connection.inputStream, maxBytes)
        } catch (e: UpdateException) {
            throw e
        } catch (e: IOException) {
            throw UpdateException(UpdateFailure.NETWORK)
        } finally {
            connection.disconnect()
        }
    }

    private fun readCapped(input: InputStream, maxBytes: Int): ByteArray {
        input.use { stream ->
            val buffer = ByteArray(BUFFER_SIZE)
            val out = java.io.ByteArrayOutputStream()
            while (true) {
                val read = stream.read(buffer)
                if (read < 0) break
                if (out.size() + read > maxBytes) {
                    throw UpdateException(UpdateFailure.BAD_METADATA)
                }
                out.write(buffer, 0, read)
            }
            return out.toByteArray()
        }
    }

    private fun httpFailure(
        code: Int,
        notFoundReason: UpdateFailure,
        otherReason: UpdateFailure
    ): UpdateFailure =
        when (code) {
            HttpURLConnection.HTTP_NOT_FOUND -> notFoundReason
            HttpURLConnection.HTTP_FORBIDDEN, 429 -> UpdateFailure.RATE_LIMITED
            else -> otherReason
        }

    private fun userAgent(): String {
        val versionName = try {
            context.packageManager
                .getPackageInfo(context.packageName, 0)
                .versionName
                ?.filter { it.isLetterOrDigit() || it in ".-_" }
                ?.ifBlank { null }
        } catch (e: Exception) {
            null
        } ?: "unknown"
        return "WathiqPDFStudio/$versionName (Android)"
    }

    // -------------------------------------------------------------------- JSON

    private fun parseJsonObject(bytes: ByteArray): JSONObject =
        try {
            JSONObject(String(bytes, Charsets.UTF_8))
        } catch (e: JSONException) {
            throw UpdateException(UpdateFailure.BAD_METADATA)
        }
    private companion object {
        const val LATEST_RELEASE_URL =
            "https://api.github.com/repos/DRAGON-SO/Wathiq-PDF-Studio/releases/latest"
        const val GITHUB_API_HOST = "api.github.com"
        const val GITHUB_API_VERSION = "2022-11-28"
        const val METADATA_ASSET_NAME = "wathiq-update.json"

        const val ACCEPT_GITHUB_JSON = "application/vnd.github+json"
        const val ACCEPT_JSON = "application/json"
        const val ACCEPT_OCTET_STREAM = "application/octet-stream"

        const val PREFS_NAME = "wathiq_update"
        const val KEY_LAST_CHECK_MS = "last_check_ms"
        const val KEY_DISMISSED_VERSION_CODE = "dismissed_version_code"
        const val AUTO_CHECK_INTERVAL_MS = 12L * 60L * 60L * 1000L

        const val UPDATES_DIR_NAME = "updates"
        const val PARTIAL_SUFFIX = ".part"
        const val APK_SESSION_NAME = "wathiq-update"

        const val CONNECT_TIMEOUT_MS = 15_000
        const val READ_TIMEOUT_MS = 30_000
        const val DOWNLOAD_READ_TIMEOUT_MS = 60_000
        const val MAX_REDIRECTS = 5
        const val BUFFER_SIZE = 64 * 1024
        const val PROGRESS_STEP_BYTES = 64L * 1024L
        const val MAX_RELEASE_JSON_BYTES = 1024 * 1024
        const val MAX_METADATA_BYTES = 256 * 1024
    }
}

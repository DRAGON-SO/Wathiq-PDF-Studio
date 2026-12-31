package com.wathiq.pdfstudio.update

/**
 * A newer release advertised by the `wathiq-update.json` asset of the latest
 * GitHub release. [apkUrl] is always the `browser_download_url` of the asset
 * whose name matches the metadata's `apkAssetName`; [sha256] is the lowercase
 * hex digest the downloaded APK must match before it is offered for install.
 */
data class AvailableUpdate(
    val versionCode: Long,
    val versionName: String,
    val notesAr: String,
    val notesEn: String,
    val apkUrl: String,
    val apkSizeBytes: Long,
    val sha256: String
)

/** Every failure the update engine can report. No user-facing text lives here. */
enum class UpdateFailure {
    NETWORK,
    RATE_LIMITED,
    NO_RELEASE,
    BAD_METADATA,
    DOWNLOAD_FAILED,
    HASH_MISMATCH,
    SIGNATURE_MISMATCH,
    PACKAGE_MISMATCH,
    DOWNGRADE,
    INSTALL_PERMISSION_DENIED,
    INSTALL_FAILED,
    CANCELLED
}

/**
 * Update engine state.
 *
 * Flow: [Idle] -> [Checking] -> [UpToDate] | [Available] -> [Downloading]
 * -> [Verifying] -> [ReadyToInstall] -> [Installing] -> [UpToDate].
 * Any step can end in [Failed]; when an update was already known it is
 * carried in [Failed.update] so the UI can offer a retry.
 */
sealed interface UpdateState {

    data object Idle : UpdateState

    data object Checking : UpdateState

    data object UpToDate : UpdateState

    data class Available(val update: AvailableUpdate) : UpdateState

    data class Downloading(
        val update: AvailableUpdate,
        val downloadedBytes: Long,
        val totalBytes: Long
    ) : UpdateState

    data class Verifying(val update: AvailableUpdate) : UpdateState

    data class ReadyToInstall(val update: AvailableUpdate) : UpdateState

    data class Installing(val update: AvailableUpdate) : UpdateState

    data class Failed(
        val reason: UpdateFailure,
        val update: AvailableUpdate?
    ) : UpdateState
}

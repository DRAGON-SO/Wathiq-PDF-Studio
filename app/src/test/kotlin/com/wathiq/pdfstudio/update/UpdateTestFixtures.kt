package com.wathiq.pdfstudio.update

/**
 * Shared fixtures for the update-logic tests.
 *
 * The pure decisions live in `UpdatePolicy` (version comparison,
 * HTTPS/host allow-list) and `UpdateManifestParser` (metadata parsing
 * and validation, dependency-free so it runs on the JVM), extracted
 * from the Android-bound [UpdateManager], which delegates to them.
 * [UpdateContractTest] covers the contract types in `UpdateModels.kt`;
 * [UpdatePolicyTest] and [UpdateManifestParserTest] cover the pure
 * logic against the documented behaviour (see `docs/UPDATE_RELEASE.md`).
 *
 * Manifest format (`wathiq-update.json`, schemaVersion 1):
 * `versionCode`, `versionName`, `apkAssetName`, `sha256`, `sizeBytes`,
 * `notes: { ar, en }`. The APK URL is not in the manifest; it comes from
 * the matching release asset's `browser_download_url`.
 */
internal object UpdateTestFixtures {

    /** 64 lowercase hex characters: a syntactically valid SHA-256 digest. */
    const val VALID_SHA256: String =
        "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"

    const val VALID_APK_URL: String =
        "https://github.com/DRAGON-SO/Wathiq-PDF-Studio/releases/download/" +
            "v2.0.0/wathiq-2.0.0.apk"

    fun update(
        versionCode: Long = 10L,
        versionName: String = "2.0.0",
        notesAr: String = "تحسينات وإصلاحات",
        notesEn: String = "Improvements and fixes",
        apkUrl: String = VALID_APK_URL,
        apkSizeBytes: Long = 52_428_800L,
        sha256: String = VALID_SHA256
    ): AvailableUpdate = AvailableUpdate(
        versionCode = versionCode,
        versionName = versionName,
        notesAr = notesAr,
        notesEn = notesEn,
        apkUrl = apkUrl,
        apkSizeBytes = apkSizeBytes,
        sha256 = sha256
    )

    /**
     * Builds a `wathiq-update.json` document. Pass `null` for a field to
     * omit it entirely (incomplete-manifest cases). Numeric parameters are
     * inserted raw so wrong-type cases can pass e.g. `versionCode = "\"10\""`;
     * string parameters are inserted inside quotes.
     */
    fun manifestJson(
        schemaVersion: String? = "1",
        versionCode: String? = "10",
        versionName: String? = "2.0.0",
        apkAssetName: String? = "wathiq-2.0.0.apk",
        sha256: String? = VALID_SHA256,
        sizeBytes: String? = "52428800",
        notesAr: String? = "تحسينات وإصلاحات",
        notesEn: String? = "Improvements and fixes",
        includeNotesObject: Boolean = true,
        extraFields: String? = null
    ): String {
        val fields = mutableListOf<String>()
        if (schemaVersion != null) fields += "\"schemaVersion\": $schemaVersion"
        if (versionCode != null) fields += "\"versionCode\": $versionCode"
        if (versionName != null) fields += "\"versionName\": \"$versionName\""
        if (apkAssetName != null) fields += "\"apkAssetName\": \"$apkAssetName\""
        if (sha256 != null) fields += "\"sha256\": \"$sha256\""
        if (sizeBytes != null) fields += "\"sizeBytes\": $sizeBytes"
        if (includeNotesObject) {
            val notes = mutableListOf<String>()
            if (notesAr != null) notes += "\"ar\": \"$notesAr\""
            if (notesEn != null) notes += "\"en\": \"$notesEn\""
            fields += notes.joinToString(
                prefix = "\"notes\": {",
                postfix = "}",
                separator = ", "
            )
        }
        if (extraFields != null) fields += extraFields
        return fields.joinToString(prefix = "{", postfix = "}", separator = ", ")
    }
}

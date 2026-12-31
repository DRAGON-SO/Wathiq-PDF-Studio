package com.wathiq.pdfstudio.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Parsing/validation contract for [UpdateManifestParser.parse] (see
 * [UpdateTestFixtures] for the required pure extraction and the manifest
 * format). A complete, well-formed `wathiq-update.json` yields the exact
 * field values; anything malformed, incomplete or invalid — unsupported
 * schemaVersion, bad SHA-256 format, unsafe `apkAssetName`, non-positive
 * versionCode/size, oversized APK, blank versionName — is rejected with
 * null and must never throw. This mirrors the engine's documented
 * `BAD_METADATA` behaviour.
 */
class UpdateManifestParserTest {

    // ---- Valid manifests -------------------------------------------------

    @Test
    fun `valid manifest parses with exact field values`() {
        val parsed = UpdateManifestParser.parse(UpdateTestFixtures.manifestJson())

        assertEquals(10L, parsed?.versionCode)
        assertEquals("2.0.0", parsed?.versionName)
        assertEquals("wathiq-2.0.0.apk", parsed?.apkAssetName)
        assertEquals(UpdateTestFixtures.VALID_SHA256, parsed?.sha256)
        assertEquals(52_428_800L, parsed?.sizeBytes)
        assertEquals("تحسينات وإصلاحات", parsed?.notesAr)
        assertEquals("Improvements and fixes", parsed?.notesEn)
    }

    @Test
    fun `valid manifest keeps arabic and english notes verbatim`() {
        val json = UpdateTestFixtures.manifestJson(
            notesAr = "إصلاح عرض الملفات الكبيرة",
            notesEn = "Fix large-file rendering"
        )

        val parsed = UpdateManifestParser.parse(json)

        assertEquals("إصلاح عرض الملفات الكبيرة", parsed?.notesAr)
        assertEquals("Fix large-file rendering", parsed?.notesEn)
    }

    @Test
    fun `empty release notes are accepted`() {
        val json = UpdateTestFixtures.manifestJson(notesAr = "", notesEn = "")

        val parsed = UpdateManifestParser.parse(json)

        assertEquals("", parsed?.notesAr)
        assertEquals("", parsed?.notesEn)
    }

    @Test
    fun `unknown extra fields are ignored for forward compatibility`() {
        val json = UpdateTestFixtures.manifestJson(
            extraFields = "\"minSupportedVersionCode\": 3, \"channel\": \"stable\""
        )

        val parsed = UpdateManifestParser.parse(json)

        assertEquals(10L, parsed?.versionCode)
        assertEquals("2.0.0", parsed?.versionName)
    }

    @Test
    fun `surrounding whitespace is tolerated`() {
        val json = "  \n" + UpdateTestFixtures.manifestJson() + "\n  "

        val parsed = UpdateManifestParser.parse(json)

        assertEquals(10L, parsed?.versionCode)
    }

    @Test
    fun `utf8 bom prefix is tolerated`() {
        val json = "\uFEFF" + UpdateTestFixtures.manifestJson()

        val parsed = UpdateManifestParser.parse(json)

        assertEquals(10L, parsed?.versionCode)
    }

    @Test
    fun `large versionCode and size parse as long values`() {
        val json = UpdateTestFixtures.manifestJson(
            versionCode = "3000000000",
            sizeBytes = "1999999999"
        )

        val parsed = UpdateManifestParser.parse(json)

        assertEquals(3_000_000_000L, parsed?.versionCode)
        assertEquals(1_999_999_999L, parsed?.sizeBytes)
    }

    @Test
    fun `uppercase sha256 is accepted and normalised to lowercase`() {
        val json = UpdateTestFixtures.manifestJson(
            sha256 = UpdateTestFixtures.VALID_SHA256.uppercase()
        )

        val parsed = UpdateManifestParser.parse(json)

        assertEquals(UpdateTestFixtures.VALID_SHA256, parsed?.sha256)
    }

    // ---- Malformed JSON --------------------------------------------------

    @Test
    fun `empty input is rejected`() {
        assertNull(UpdateManifestParser.parse(""))
        assertNull(UpdateManifestParser.parse("   "))
    }

    @Test
    fun `non json text is rejected`() {
        assertNull(UpdateManifestParser.parse("not json at all"))
        assertNull(UpdateManifestParser.parse("<html>404</html>"))
    }

    @Test
    fun `truncated json is rejected`() {
        val valid = UpdateTestFixtures.manifestJson()

        assertNull(UpdateManifestParser.parse(valid.dropLast(10)))
        assertNull(UpdateManifestParser.parse("{"))
        assertNull(UpdateManifestParser.parse("{\"versionCode\": 10"))
    }

    @Test
    fun `json array instead of object is rejected`() {
        assertNull(UpdateManifestParser.parse("[1, 2, 3]"))
        assertNull(UpdateManifestParser.parse("[]"))
    }

    @Test
    fun `json null and primitives are rejected`() {
        assertNull(UpdateManifestParser.parse("null"))
        assertNull(UpdateManifestParser.parse("42"))
        assertNull(UpdateManifestParser.parse("\"update\""))
        assertNull(UpdateManifestParser.parse("true"))
    }

    @Test
    fun `empty object is rejected as incomplete`() {
        assertNull(UpdateManifestParser.parse("{}"))
    }

    // ---- Incomplete manifests: every required field ----------------------

    @Test
    fun `manifest missing schemaVersion is rejected`() {
        assertNull(
            UpdateManifestParser.parse(UpdateTestFixtures.manifestJson(schemaVersion = null))
        )
    }

    @Test
    fun `manifest missing versionCode is rejected`() {
        assertNull(
            UpdateManifestParser.parse(UpdateTestFixtures.manifestJson(versionCode = null))
        )
    }

    @Test
    fun `manifest missing versionName is rejected`() {
        assertNull(
            UpdateManifestParser.parse(UpdateTestFixtures.manifestJson(versionName = null))
        )
    }

    @Test
    fun `manifest missing apkAssetName is rejected`() {
        assertNull(
            UpdateManifestParser.parse(UpdateTestFixtures.manifestJson(apkAssetName = null))
        )
    }

    @Test
    fun `manifest missing sha256 is rejected`() {
        assertNull(
            UpdateManifestParser.parse(UpdateTestFixtures.manifestJson(sha256 = null))
        )
    }

    @Test
    fun `manifest missing sizeBytes is rejected`() {
        assertNull(
            UpdateManifestParser.parse(UpdateTestFixtures.manifestJson(sizeBytes = null))
        )
    }

    @Test
    fun `manifest missing notes object is rejected`() {
        assertNull(
            UpdateManifestParser.parse(
                UpdateTestFixtures.manifestJson(includeNotesObject = false)
            )
        )
    }

    @Test
    fun `manifest missing arabic notes is rejected`() {
        assertNull(
            UpdateManifestParser.parse(UpdateTestFixtures.manifestJson(notesAr = null))
        )
    }

    @Test
    fun `manifest missing english notes is rejected`() {
        assertNull(
            UpdateManifestParser.parse(UpdateTestFixtures.manifestJson(notesEn = null))
        )
    }

    // ---- Wrong field types ------------------------------------------------

    @Test
    fun `versionCode as string is rejected`() {
        val json = UpdateTestFixtures.manifestJson(versionCode = "\"10\"")

        assertNull(UpdateManifestParser.parse(json))
    }

    @Test
    fun `fractional versionCode is rejected`() {
        val json = UpdateTestFixtures.manifestJson(versionCode = "10.5")

        assertNull(UpdateManifestParser.parse(json))
    }

    @Test
    fun `sizeBytes as string is rejected`() {
        val json = UpdateTestFixtures.manifestJson(sizeBytes = "\"52428800\"")

        assertNull(UpdateManifestParser.parse(json))
    }

    @Test
    fun `versionName as number is rejected`() {
        val json = UpdateTestFixtures.manifestJson().replace(
            "\"versionName\": \"2.0.0\"",
            "\"versionName\": 200"
        )

        assertNull(UpdateManifestParser.parse(json))
    }

    @Test
    fun `null field values are rejected`() {
        val json = UpdateTestFixtures.manifestJson().replace(
            "\"sha256\": \"${UpdateTestFixtures.VALID_SHA256}\"",
            "\"sha256\": null"
        )

        assertNull(UpdateManifestParser.parse(json))
    }

    // ---- Invalid values ---------------------------------------------------

    @Test
    fun `unsupported schemaVersion is rejected`() {
        assertNull(
            UpdateManifestParser.parse(UpdateTestFixtures.manifestJson(schemaVersion = "0"))
        )
        assertNull(
            UpdateManifestParser.parse(UpdateTestFixtures.manifestJson(schemaVersion = "2"))
        )
    }

    @Test
    fun `zero and negative versionCode are rejected`() {
        assertNull(UpdateManifestParser.parse(UpdateTestFixtures.manifestJson(versionCode = "0")))
        assertNull(UpdateManifestParser.parse(UpdateTestFixtures.manifestJson(versionCode = "-5")))
    }

    @Test
    fun `zero and negative sizeBytes are rejected`() {
        assertNull(UpdateManifestParser.parse(UpdateTestFixtures.manifestJson(sizeBytes = "0")))
        assertNull(UpdateManifestParser.parse(UpdateTestFixtures.manifestJson(sizeBytes = "-1")))
    }

    @Test
    fun `sizeBytes above the apk cap is rejected`() {
        // Engine cap: MAX_APK_BYTES = 2_000_000_000.
        assertNull(
            UpdateManifestParser.parse(
                UpdateTestFixtures.manifestJson(sizeBytes = "2000000001")
            )
        )
    }

    @Test
    fun `blank versionName is rejected`() {
        assertNull(UpdateManifestParser.parse(UpdateTestFixtures.manifestJson(versionName = "")))
        assertNull(UpdateManifestParser.parse(UpdateTestFixtures.manifestJson(versionName = "   ")))
    }

    @Test
    fun `unsafe apkAssetName values are rejected`() {
        assertNull(
            UpdateManifestParser.parse(UpdateTestFixtures.manifestJson(apkAssetName = ""))
        )
        assertNull(
            UpdateManifestParser.parse(
                UpdateTestFixtures.manifestJson(apkAssetName = "dir/wathiq.apk")
            )
        )
        assertNull(
            UpdateManifestParser.parse(
                UpdateTestFixtures.manifestJson(apkAssetName = "dir\\\\wathiq.apk")
            )
        )
        assertNull(
            UpdateManifestParser.parse(
                UpdateTestFixtures.manifestJson(apkAssetName = "wathiq.zip")
            )
        )
        assertNull(
            UpdateManifestParser.parse(
                UpdateTestFixtures.manifestJson(apkAssetName = "wathiq")
            )
        )
    }

    // ---- SHA-256 format ---------------------------------------------------

    @Test
    fun `sha256 shorter than 64 hex chars is rejected`() {
        val json = UpdateTestFixtures.manifestJson(
            sha256 = UpdateTestFixtures.VALID_SHA256.dropLast(1)
        )

        assertNull(UpdateManifestParser.parse(json))
    }

    @Test
    fun `sha256 longer than 64 hex chars is rejected`() {
        val json = UpdateTestFixtures.manifestJson(
            sha256 = UpdateTestFixtures.VALID_SHA256 + "a"
        )

        assertNull(UpdateManifestParser.parse(json))
    }

    @Test
    fun `sha256 with non hex characters is rejected`() {
        val withG = "g" + UpdateTestFixtures.VALID_SHA256.drop(1)
        val withDash = UpdateTestFixtures.VALID_SHA256.replaceRange(8, 9, "-")
        val withSpace = UpdateTestFixtures.VALID_SHA256.replaceRange(8, 9, " ")

        assertNull(UpdateManifestParser.parse(UpdateTestFixtures.manifestJson(sha256 = withG)))
        assertNull(UpdateManifestParser.parse(UpdateTestFixtures.manifestJson(sha256 = withDash)))
        assertNull(UpdateManifestParser.parse(UpdateTestFixtures.manifestJson(sha256 = withSpace)))
    }

    @Test
    fun `empty sha256 is rejected`() {
        assertNull(UpdateManifestParser.parse(UpdateTestFixtures.manifestJson(sha256 = "")))
    }

    @Test
    fun `sha256 with surrounding whitespace is rejected`() {
        val json = UpdateTestFixtures.manifestJson(
            sha256 = " ${UpdateTestFixtures.VALID_SHA256} "
        )

        assertNull(UpdateManifestParser.parse(json))
    }

    @Test
    fun `prefixed sha256 is rejected`() {
        // The "sha256:" prefix belongs to the GitHub asset digest, not the
        // manifest field.
        val json = UpdateTestFixtures.manifestJson(
            sha256 = "sha256:" + UpdateTestFixtures.VALID_SHA256
        )

        assertNull(UpdateManifestParser.parse(json))
    }
}

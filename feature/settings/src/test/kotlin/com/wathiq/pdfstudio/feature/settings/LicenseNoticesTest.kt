package com.wathiq.pdfstudio.feature.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LicenseNoticesTest {

    private val tree = mapOf(
        "licenses" to arrayOf("roboto-ofl-1.1.txt", "pdfium", "NOTICE-fonts.txt"),
        "licenses/pdfium" to arrayOf("pdfium.txt", "rust-library.html", "zlib.txt"),
        "licenses/roboto-ofl-1.1.txt" to emptyArray(),
        "licenses/NOTICE-fonts.txt" to emptyArray(),
        "licenses/pdfium/pdfium.txt" to emptyArray(),
        "licenses/pdfium/rust-library.html" to emptyArray(),
        "licenses/pdfium/zlib.txt" to emptyArray()
    )

    @Test
    fun `collects top level and subdirectory licences, top level first`() {
        val entries = collectLicenseEntries { tree[it] }
        assertEquals(
            listOf(
                "licenses/NOTICE-fonts.txt",
                "licenses/roboto-ofl-1.1.txt",
                "licenses/pdfium/pdfium.txt",
                "licenses/pdfium/rust-library.html",
                "licenses/pdfium/zlib.txt"
            ),
            entries.map { it.assetPath }
        )
        assertEquals("", entries[0].group)
        assertEquals("pdfium", entries[2].group)
        assertEquals("Roboto — SIL OFL 1.1", entries[1].title)
        assertEquals("PDFium", licenseGroupTitle(entries[2].group))
    }

    @Test
    fun `missing or empty root yields no entries`() {
        assertTrue(collectLicenseEntries { null }.isEmpty())
        assertTrue(collectLicenseEntries { emptyArray() }.isEmpty())
    }

    @Test
    fun `titles prettify unknown names without inventing facts`() {
        assertEquals("Noto Sans Arabic — SIL OFL 1.1", licenseTitle("noto-sans-arabic-ofl-1.1.txt"))
        assertEquals("Libjpeg turbo", licenseTitle("libjpeg_turbo.md"))
        assertEquals("Zlib", licenseTitle("zlib.txt"))
    }

    @Test
    fun `html licence becomes readable plain text`() {
        val text = licensePlainText(
            "licenses/pdfium/rust-library.html",
            "<html><head><style>p{}</style></head><body>" +
                "<h1>Licences</h1><p>Apache &amp; MIT<br>second line</p>" +
                "</body></html>"
        )
        assertEquals("Licences\nApache & MIT\nsecond line", text)
    }

    @Test
    fun `plain text licence is unchanged apart from line endings`() {
        assertEquals(
            "line one\nline two",
            licensePlainText("licenses/zlib.txt", "line one\r\nline two")
        )
    }
}

package com.wathiq.pdfstudio.core.storage.bookmarks

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BookmarkCodecTest {

    @Test
    fun `round trip preserves arabic names spaces and timestamps`() {
        val bookmarks = listOf(
            PdfBookmark(pageIndex = 0, name = "المقدمة", createdAtEpochMs = 1_700_000_000_000L),
            PdfBookmark(pageIndex = 4, name = "الفصل الأول  —  مفاهيم أساسية", createdAtEpochMs = 1_700_000_100_000L),
            PdfBookmark(pageIndex = 12, name = "  اسم  بمسافات  داخلية وخارجية  ", createdAtEpochMs = 1_700_000_200_000L)
        )

        assertEquals(bookmarks, decodeBookmarks(encodeBookmarks(bookmarks)))
    }

    @Test
    fun `round trip preserves newlines tabs and separator characters in names`() {
        val trickyName = "سطر أول\nسطر ثانٍ\r\nبعد فاصل\tعلامة جدولة, فاصلة; فاصلة منقوطة | خط : نقطتان = يساوي \"اقتباس\" \\ شرطة مائلة"
        val bookmarks = listOf(
            PdfBookmark(pageIndex = 2, name = trickyName, createdAtEpochMs = 42L),
            PdfBookmark(pageIndex = 3, name = "اسم\n\nبأسطر فارغة\t\tومسافات   متعددة", createdAtEpochMs = 43L)
        )

        val encoded = encodeBookmarks(bookmarks)

        // Names must not inject extra stored lines or fields.
        assertEquals(bookmarks.size + 1, encoded.lines().size)
        assertEquals(bookmarks, decodeBookmarks(encoded))
    }

    @Test
    fun `encode sorts by page index regardless of input order`() {
        val pageTen = PdfBookmark(pageIndex = 10, name = "عشرة", createdAtEpochMs = 300L)
        val pageZero = PdfBookmark(pageIndex = 0, name = "البداية", createdAtEpochMs = 100L)
        val pageThree = PdfBookmark(pageIndex = 3, name = "ثلاثة", createdAtEpochMs = 200L)

        val encoded = encodeBookmarks(listOf(pageTen, pageZero, pageThree))

        assertEquals(listOf(pageZero, pageThree, pageTen), decodeBookmarks(encoded))
        assertEquals(
            encodeBookmarks(listOf(pageZero, pageThree, pageTen)),
            encoded
        )
    }

    @Test
    fun `encode keeps only first bookmark for a duplicated page`() {
        val first = PdfBookmark(pageIndex = 5, name = "الأولى", createdAtEpochMs = 100L)
        val duplicate = PdfBookmark(pageIndex = 5, name = "مكررة لا تُحفظ", createdAtEpochMs = 200L)
        val other = PdfBookmark(pageIndex = 6, name = "صفحة أخرى", createdAtEpochMs = 300L)

        assertEquals(
            listOf(first, other),
            decodeBookmarks(encodeBookmarks(listOf(first, duplicate, other)))
        )
    }

    @Test
    fun `decode keeps only first bookmark for a duplicated page and sorts`() {
        val laterPage = PdfBookmark(pageIndex = 8, name = "لاحقة", createdAtEpochMs = 300L)
        val firstForPage = PdfBookmark(pageIndex = 5, name = "الأولى", createdAtEpochMs = 100L)
        val duplicateForPage = PdfBookmark(pageIndex = 5, name = "مكررة", createdAtEpochMs = 200L)

        // Rebuild a stored value whose entry lines are deliberately
        // out of order and contain the same page twice.
        val storedLines = listOf(laterPage, firstForPage, duplicateForPage)
            .map { encodeBookmarks(listOf(it)).lines().last() }
        val versionLine = encodeBookmarks(emptyList())
        val raw = (listOf(versionLine) + storedLines).joinToString("\n")

        assertEquals(listOf(firstForPage, laterPage), decodeBookmarks(raw))
    }

    @Test
    fun `empty list round trips and empty stored values decode to empty`() {
        assertEquals(emptyList<PdfBookmark>(), decodeBookmarks(encodeBookmarks(emptyList())))
        assertEquals(emptyList<PdfBookmark>(), decodeBookmarks(null))
        assertEquals(emptyList<PdfBookmark>(), decodeBookmarks(""))
        assertEquals(emptyList<PdfBookmark>(), decodeBookmarks("   "))
        assertEquals(emptyList<PdfBookmark>(), decodeBookmarks("\n\n"))
        // A bare version header with no entries is a valid empty value.
        assertEquals(emptyList<PdfBookmark>(), decodeBookmarks(encodeBookmarks(emptyList()) + "\n\n"))
    }

    @Test
    fun `decode returns empty for unknown version`() {
        val encoded = encodeBookmarks(
            listOf(PdfBookmark(pageIndex = 1, name = "علامة", createdAtEpochMs = 100L))
        )
        val versionLine = encoded.lines().first()
        val entryLines = encoded.lines().drop(1)

        for (unknownVersion in listOf("v0", "v2", "v999", "version1", "")) {
            val raw = (listOf(unknownVersion) + entryLines).joinToString("\n")
            assertEquals(
                "version '$unknownVersion' (stored as '$versionLine') must not decode",
                emptyList<PdfBookmark>(),
                decodeBookmarks(raw)
            )
        }
    }

    @Test
    fun `decode returns empty for wholly corrupt data`() {
        for (raw in listOf(
            "ليست بيانات علامات",
            "garbage,not,a,bookmark",
            "1\t2\t3",
            "\u0000\u0001\u0002",
            "v1x\n0\t100\tZmlyc3Q"
        )) {
            assertEquals(emptyList<PdfBookmark>(), decodeBookmarks(raw))
        }
    }

    @Test
    fun `decode skips malformed lines and keeps valid entries`() {
        val valid = PdfBookmark(pageIndex = 7, name = "صالحة", createdAtEpochMs = 700L)
        val encoded = encodeBookmarks(listOf(valid))
        val malformedLines = listOf(
            "",
            "   ",
            "بدون فواصل",
            "9",                              // missing fields
            "9\t900",                         // missing name field
            "9\t900\tZmlyc3Q\textra",         // extra field
            "ليس-رقماً\t900\tZmlyc3Q",        // non-numeric page
            "9\tليس-رقماً\tZmlyc3Q",          // non-numeric timestamp
            "-1\t900\tZmlyc3Q",               // negative page
            "9\t900\t!!!ليس-base64!!!",       // invalid encoded name
            "9\t900\t",                       // empty name
            "9\t900\tICAg"                    // whitespace-only name
        )

        val raw = encoded + "\n" + malformedLines.joinToString("\n")

        assertEquals(listOf(valid), decodeBookmarks(raw))
    }

    @Test
    fun `encode drops invalid entries and coerces negative timestamp`() {
        val valid = PdfBookmark(pageIndex = 1, name = "صالحة", createdAtEpochMs = -50L)
        val bookmarks = listOf(
            PdfBookmark(pageIndex = -1, name = "صفحة سالبة", createdAtEpochMs = 100L),
            PdfBookmark(pageIndex = 2, name = "", createdAtEpochMs = 100L),
            PdfBookmark(pageIndex = 3, name = "   ", createdAtEpochMs = 100L),
            valid
        )

        assertEquals(
            listOf(valid.copy(createdAtEpochMs = 0L)),
            decodeBookmarks(encodeBookmarks(bookmarks))
        )
    }

    @Test
    fun `encoded form does not contain the raw bookmark name`() {
        val name = "اسم سري لا يظهر خاماً\nفي التخزين"
        val encoded = encodeBookmarks(
            listOf(PdfBookmark(pageIndex = 0, name = name, createdAtEpochMs = 1L))
        )

        assertTrue(!encoded.contains(name))
        assertTrue(!encoded.contains("اسم سري"))
        assertEquals(name, decodeBookmarks(encoded).single().name)
    }
}

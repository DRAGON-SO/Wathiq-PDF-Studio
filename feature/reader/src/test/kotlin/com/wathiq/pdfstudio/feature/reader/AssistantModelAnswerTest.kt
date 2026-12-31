package com.wathiq.pdfstudio.feature.reader

import android.speech.tts.TextToSpeech
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AssistantModelAnswerTest {

    private val passages = listOf(
        Passage(0, "نص الصفحة الأولى", 0),
        Passage(2, "نص الصفحة الثالثة", 1),
        Passage(2, "مقطع آخر من الثالثة", 2)
    )

    @Test
    fun `markdown stripped for display save and speech`() {
        val raw = """
            ## الخلاصة
            **التمثيل الضوئي** ينتج *الأكسجين* [صفحة 1].
            - نقطة أولى
            - نقطة `مهمة`
            1. خطوة
            > اقتباس
            | العامل | الأثر |
            |---|---|
            | الضوء | يزيد المعدل |
            [رابط](https://example.com) و![صورة](x.png)
            ```
            code
            ```
        """.trimIndent()
        val cleaned = cleanModelMarkdown(raw)
        assertFalse(cleaned.contains("##"))
        assertFalse(cleaned.contains("**"))
        assertFalse(cleaned.contains("`"))
        assertFalse(cleaned.contains("|"))
        assertFalse(cleaned.contains("https://"))
        assertTrue(cleaned.contains("التمثيل الضوئي ينتج الأكسجين [صفحة 1]"))
        assertTrue(cleaned.contains("• نقطة أولى"))
        assertTrue(cleaned.contains("العامل، الأثر"))
        assertTrue(cleaned.contains("رابط وصورة"))
        // Speech of the same text carries no markup or citations.
        val spoken = splitForSpeech(cleaned).joinToString(" ")
        assertFalse(spoken.contains("*"))
        assertFalse(spoken.contains("[صفحة"))
    }

    @Test
    fun `science notation survives markdown cleaning`() {
        assertEquals(
            "المساحة x^2 والضرب 2*3*4 والماء H_2O",
            cleanModelMarkdown("المساحة x^2 والضرب 2*3*4 والماء H_2O")
        )
    }

    @Test
    fun `citations only for referenced supported pages`() {
        val check = checkModelCitations(
            "معلومة [صفحة 3] وأخرى [صفحة ٣] وثالثة [p. 1].",
            passages
        )
        // Arabic-Indic ٣ understood, duplicate page one chip only.
        assertEquals(listOf(2, 0), check.citations.map { it.pageIndex })
        assertTrue(check.unsupportedPages.isEmpty())
        assertFalse(check.mentionedNone)
    }

    @Test
    fun `invented or missing citations yield no chips`() {
        val invented = checkModelCitations(
            "معلومة [صفحة ٩] وأخرى [صفحة 2].", passages
        )
        assertTrue(invented.citations.isEmpty())
        assertEquals(listOf(9, 2), invented.unsupportedPages)
        assertFalse(invented.mentionedNone)

        val none = checkModelCitations("إجابة بلا أي مرجع.", passages)
        assertTrue(none.citations.isEmpty())
        assertTrue(none.mentionedNone)
    }

    @Test
    fun `egyptian tts requires exact country voice`() {
        // LANG_AVAILABLE = language exists, other country variant:
        // never sold as ar-EG.
        assertFalse(isExactCountryVoice(TextToSpeech.LANG_AVAILABLE))
        assertFalse(isExactCountryVoice(TextToSpeech.LANG_MISSING_DATA))
        assertFalse(isExactCountryVoice(TextToSpeech.LANG_NOT_SUPPORTED))
        assertTrue(
            isExactCountryVoice(TextToSpeech.LANG_COUNTRY_AVAILABLE)
        )
        assertTrue(
            isExactCountryVoice(
                TextToSpeech.LANG_COUNTRY_VAR_AVAILABLE
            )
        )
    }

    @Test
    fun `local is the default engine until user chooses`() {
        assertEquals(AssistantMode.LOCAL, GeminiSettings().mode)
        assertFalse(GeminiSettings().enabled)
    }

    @Test
    fun `gemini default model current and legacy migrated`() {
        assertEquals("gemini-3.5-flash-lite", DEFAULT_GEMINI_MODEL)
        assertEquals(
            "gemini-3.5-flash-lite", migrateGeminiModel("gemini-2.5-flash")
        )
        assertEquals(
            "gemini-3.5-flash-lite", migrateGeminiModel(null)
        )
        assertEquals(
            "gemini-3.5-flash-lite", migrateGeminiModel("  ")
        )
        // A model the user typed themselves is untouched.
        assertEquals(
            "gemini-3.8-flash", migrateGeminiModel(" gemini-3.8-flash ")
        )
    }

    @Test
    fun `local answers labelled when chosen engine is not local`() {
        assertEquals("", localAnswerLabel(AssistantMode.LOCAL, true))
        assertTrue(
            localAnswerLabel(AssistantMode.NANO, true)
                .contains("ليست Gemini Nano")
        )
        assertTrue(
            localAnswerLabel(AssistantMode.GEMINI_API, false)
                .contains("not Gemini")
        )
    }

    @Test
    fun `voice transcript appends to draft never replaces it`() {
        assertEquals("ما الناتج", mergeVoiceDraft("", "ما الناتج"))
        assertEquals(
            "مسودة سابقة ما الناتج",
            mergeVoiceDraft("مسودة سابقة", "ما الناتج")
        )
        assertEquals(
            "مسودة ما الناتج", mergeVoiceDraft("مسودة ", "ما الناتج")
        )
        assertEquals("مسودة", mergeVoiceDraft("مسودة", "  "))
    }

    @Test
    fun `picker guard blocks rotation relaunch but not new process`() {
        val guard = AssistantPickerLaunchGuard()
        assertTrue(guard.tryMarkLaunched("entry-1"))
        // Rotation: same process, same token -> no relaunch.
        assertFalse(guard.tryMarkLaunched("entry-1"))
        // Process death: fresh guard, restored token -> relaunch.
        val afterDeath = AssistantPickerLaunchGuard()
        assertTrue(afterDeath.tryMarkLaunched("entry-1"))
        // Consumed/cancelled intent clears the mark.
        guard.clear("entry-1")
        assertTrue(guard.tryMarkLaunched("entry-1"))
    }
}

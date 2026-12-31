package com.wathiq.pdfstudio.feature.reader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AssistantEngineTest {

    private fun index(): DocumentIndex = DocumentIndex(
        listOf(
            AssistantPageText(
                0,
                "التمثيل الضوئي عملية تصنع فيها النباتات غذاءها باستخدام ضوء الشمس والماء وثاني أكسيد الكربون. " +
                    "ينتج عن التمثيل الضوئي الأكسجين والجلوكوز. " +
                    "قال الأستاذ سلمان سليم إن التجربة تبدأ في 12 مارس 2026 وتستمر 30 يوماً. " +
                    "بلغت نسبة النجاح 85% في الفصل الأول.",
                AssistantPageSource.TEXT_LAYER
            ),
            AssistantPageText(
                1,
                "التنفس الخلوي عملية تحرر الطاقة من الجلوكوز داخل الخلية. " +
                    "يحتاج التنفس الخلوي إلى الأكسجين وينتج ثاني أكسيد الكربون والماء. " +
                    "The mitochondria produce energy for the cell. " +
                    "Dr. Ahmed Saleem measured 2500 samples in January 5, 2025.",
                AssistantPageSource.TEXT_LAYER
            ),
            AssistantPageText(2, "", AssistantPageSource.EMPTY)
        )
    )

    @Test
    fun `answer quotes document with page citation`() {
        val answer = AssistantEngine.respond(
            index(), "ما نواتج التمثيل الضوئي؟", arabic = true
        )
        assertFalse(answer.noAnswer)
        assertTrue(answer.text.contains("الأكسجين"))
        assertTrue(answer.citations.any { it.pageIndex == 0 })
    }

    @Test
    fun `unknown topic says no answer instead of inventing`() {
        val answer = AssistantEngine.respond(
            index(), "ما عاصمة اليابان وعدد سكانها؟", arabic = true
        )
        assertTrue(answer.noAnswer)
        assertTrue(answer.text.contains("لا توجد إجابة"))
        assertTrue(answer.citations.isEmpty())
    }

    @Test
    fun `arabic normalisation matches hamza and diacritic variants`() {
        val answer = AssistantEngine.respond(
            index(), "اشرح التَّمثيل الضوئي", arabic = true
        )
        assertFalse(answer.noAnswer)
        assertTrue(answer.citations.isNotEmpty())
    }

    @Test
    fun `summary is extractive with citations and page scope`() {
        val whole = AssistantEngine.respond(index(), "لخص المستند", true)
        assertFalse(whole.noAnswer)
        assertTrue(whole.text.contains("اقتباسي") || whole.text.contains("استخلاصي"))
        assertTrue(whole.citations.isNotEmpty())

        val page = AssistantEngine.respond(index(), "لخص صفحة 2", true)
        assertFalse(page.noAnswer)
        assertTrue(page.citations.all { it.pageIndex == 1 })
    }

    @Test
    fun `extracts dates numbers and candidate names with pages`() {
        val dates = AssistantEngine.respond(index(), "استخرج التواريخ", true)
        assertFalse(dates.noAnswer)
        assertTrue(dates.text.contains("2026"))
        assertTrue(dates.citations.isNotEmpty())

        val numbers = AssistantEngine.respond(index(), "استخرج الأرقام", true)
        assertFalse(numbers.noAnswer)
        assertTrue(numbers.text.contains("85%") || numbers.text.contains("2500"))

        val names = AssistantEngine.respond(index(), "استخرج الأسماء", true)
        assertFalse(names.noAnswer)
        assertTrue(
            names.text.contains("سلمان") || names.text.contains("Ahmed Saleem")
        )
    }

    @Test
    fun `quiz generated from sentences with answer key and citations`() {
        val quiz = AssistantEngine.respond(index(), "أنشئ 3 أسئلة اختبار", true)
        assertFalse(quiz.noAnswer)
        assertTrue(quiz.text.contains("مفتاح الإجابات"))
        assertTrue(quiz.text.contains("＿＿＿＿"))
        assertTrue(quiz.citations.isNotEmpty())
    }

    @Test
    fun `compare finds both sides and refuses missing side`() {
        val ok = AssistantEngine.respond(
            index(), "قارن بين التمثيل الضوئي و التنفس الخلوي", true
        )
        assertFalse(ok.noAnswer)
        assertTrue(ok.citations.map { it.pageIndex }.containsAll(listOf(0, 1)))

        val missing = AssistantEngine.respond(
            index(), "قارن بين التمثيل الضوئي و البراكين", true
        )
        assertTrue(missing.noAnswer)
    }

    @Test
    fun `english question answered in english with citation`() {
        val answer = AssistantEngine.respond(
            index(), "What do mitochondria produce?", arabic = false
        )
        assertFalse(answer.noAnswer)
        assertTrue(answer.text.contains("energy"))
        assertTrue(answer.citations.any { it.pageIndex == 1 })
    }

    @Test
    fun `empty document reports no readable text`() {
        val empty = DocumentIndex(
            listOf(AssistantPageText(0, "", AssistantPageSource.EMPTY))
        )
        val answer = AssistantEngine.respond(empty, "لخص المستند", true)
        assertTrue(answer.noAnswer)
    }

    @Test
    fun `page range parsing arabic digits and ranges`() {
        assertEquals(1..1, AssistantEngine.parsePageRange("لخص صفحة ٢", 5))
        assertEquals(0..2, AssistantEngine.parsePageRange("لخص الصفحات 1-3", 5))
        assertEquals(null, AssistantEngine.parsePageRange("لخص المستند", 5))
    }

    @Test
    fun `index order starts at current page and covers all`() {
        assertEquals(listOf(2, 3, 1, 4, 0), pageIndexOrder(2, 5))
        assertEquals(listOf(0, 1, 2), pageIndexOrder(0, 3))
        assertEquals(emptyList<Int>(), pageIndexOrder(0, 0))
    }

    @Test
    fun `glyph reconstruction orders latin and arabic lines`() {
        fun glyphs(text: String, y: Float, rtl: Boolean): List<AssistantGlyph> {
            // Visual order: for RTL the first logical char is rightmost.
            return text.mapIndexed { i, ch ->
                val x = if (rtl) (text.length - i) * 10f else i * 10f
                AssistantGlyph(ch.code, x, y + 10f, x + 8f, y)
            }
        }
        val latin = glyphsToAssistantText(glyphs("Hello", 100f, rtl = false))
        assertEquals("Hello", latin)
        val arabic = glyphsToAssistantText(glyphs("سلام", 100f, rtl = true))
        assertEquals("سلام", arabic)
    }

    @Test
    fun `local provider never sends data off device`() {
        val provider = LocalRetrievalProvider()
        assertFalse(provider.sendsDataOffDevice)
        assertFalse(ExternalProviderConfig().enabled)
        assertTrue(ExternalProviderConfig().requiresExplicitConsentPerSend)
    }

    // ---- Regression tests for independent-review fixes ----

    @Test
    fun `quiz delivers requested count even on few pages`() {
        // All passages on one page: diversification must not starve count.
        val onePage = DocumentIndex(
            listOf(
                AssistantPageText(
                    0,
                    "الخلية وحدة بناء الكائن الحي الأساسية في جميع الكائنات. " +
                        "النواة تتحكم في أنشطة الخلية وتنظم انقسامها بدقة. " +
                        "الميتوكوندريا تنتج الطاقة اللازمة لعمليات الخلية الحيوية. " +
                        "الريبوسومات تصنع البروتينات داخل السيتوبلازم الخلوي النشط. " +
                        "الغشاء الخلوي ينظم دخول المواد وخروجها من الخلية.",
                    AssistantPageSource.TEXT_LAYER
                )
            )
        )
        val quiz = AssistantEngine.respond(onePage, "أنشئ 5 أسئلة اختبار", true)
        assertFalse(quiz.noAnswer)
        assertEquals(5, quiz.citations.size)
    }

    @Test
    fun `small document answer not rejected by score threshold`() {
        val tiny = DocumentIndex(
            listOf(
                AssistantPageText(
                    0, "عاصمة فرنسا هي باريس.",
                    AssistantPageSource.TEXT_LAYER
                )
            )
        )
        val answer = AssistantEngine.respond(tiny, "ما عاصمة فرنسا؟", true)
        assertFalse(answer.noAnswer)
        assertTrue(answer.text.contains("باريس"))
    }

    @Test
    fun `compare handles attached waw`() {
        assertEquals(
            listOf("التمثيل الضوئي", "التنفس الخلوي"),
            AssistantEngine.splitCompareParts("التمثيل الضوئي والتنفس الخلوي")
        )
        val answer = AssistantEngine.respond(
            index(), "قارن بين التمثيل الضوئي والتنفس الخلوي", true
        )
        assertFalse(answer.noAnswer)
    }

    @Test
    fun `arabic names not greedy past stop words`() {
        val names = AssistantEngine.respond(index(), "استخرج الأسماء", true)
        assertTrue(names.text.contains("سلمان سليم"))
        assertFalse(names.text.contains("سلمان سليم إن"))
        assertFalse(names.text.contains("التجربة تبدأ"))
    }

    @Test
    fun `quiz options use surface forms not normalised keys`() {
        val doc = DocumentIndex(
            listOf(
                AssistantPageText(
                    0,
                    "الإلكترونات تدور حول النواة في مدارات محددة الطاقة. " +
                        "البروتونات موجبة الشحنة وتوجد داخل النواة الذرية. " +
                        "النيوترونات متعادلة الشحنة وتوجد داخل النواة أيضاً.",
                    AssistantPageSource.TEXT_LAYER
                )
            )
        )
        assertEquals("الإلكترونات", doc.surfaceForm("الالكترونات"))
        val quiz = AssistantEngine.respond(doc, "أنشئ 2 أسئلة اختبار", true)
        assertFalse(quiz.noAnswer)
        // No distorted normalised option like الالكترونات without hamza
        // as a standalone option line.
        assertFalse(quiz.text.contains(") الالكترونات"))
    }

    @Test
    fun `short page text is indexed and answerable`() {
        val doc = DocumentIndex(
            listOf(
                AssistantPageText(0, "العنوان: الكيمياء", AssistantPageSource.TEXT_LAYER),
                AssistantPageText(
                    1, "الكيمياء علم يدرس المادة وتحولاتها المختلفة.",
                    AssistantPageSource.TEXT_LAYER
                )
            )
        )
        val answer = AssistantEngine.respond(doc, "لخص صفحة 1", true)
        assertFalse(answer.noAnswer)
        assertTrue(answer.citations.any { it.pageIndex == 0 })
    }

    @Test
    fun `year range is not a page range`() {
        assertEquals(null, AssistantEngine.parsePageRange("لخص 2020-2024", 10))
        assertEquals(0..2, AssistantEngine.parsePageRange("لخص صفحات 1-3", 10))
        assertEquals(1..3, AssistantEngine.parsePageRange("لخص 2-4", 10))
    }

    @Test
    fun `intent routing uses whole tokens not substrings`() {
        val doc = DocumentIndex(
            listOf(
                AssistantPageText(
                    0,
                    "اختبار الكيمياء يوم الأحد في القاعة الكبرى. " +
                        "المشرحة تقع بجانب مختبر الأحياء في المبنى الثاني.",
                    AssistantPageSource.TEXT_LAYER
                )
            )
        )
        // A question about an exam is answered, not turned into a quiz.
        val exam = AssistantEngine.respond(doc, "متى اختبار الكيمياء؟", true)
        assertFalse(exam.noAnswer)
        assertTrue(exam.text.contains("الأحد"))
        assertFalse(exam.text.contains("مفتاح الإجابات"))
        // "المشرحة" contains "شرح" as substring only: plain answer.
        val morgue = AssistantEngine.respond(doc, "أين تقع المشرحة؟", true)
        assertFalse(morgue.noAnswer)
        assertTrue(morgue.text.contains("مختبر"))
        // Bare quiz request still works; year is not a count.
        assertEquals(null, AssistantEngine.parseCount("أسئلة عن عام 2026"))
        assertEquals(7, AssistantEngine.parseCount("أنشئ 7 أسئلة"))
        assertEquals(7, AssistantEngine.parseCount("7 أسئلة اختبار"))
    }

    @Test
    fun `page range keyword does not turn years into pages`() {
        assertEquals(
            null,
            AssistantEngine.parsePageRange("لخص صفحة عن الفترة 2020-2024", 10)
        )
        assertEquals(
            null, AssistantEngine.parsePageRange("لخص الصفحات 2020-2024", 10)
        )
        assertEquals(1..3, AssistantEngine.parsePageRange("لخص صفحات 2-4", 10))
    }

    @Test
    fun `quiz reaches count from few passages and admits shortfall`() {
        val doc = DocumentIndex(
            listOf(
                AssistantPageText(
                    0,
                    "الخلية وحدة بناء الكائن الحي وتحتوي النواة والسيتوبلازم والغشاء.",
                    AssistantPageSource.TEXT_LAYER
                )
            )
        )
        val quiz = AssistantEngine.respond(doc, "أنشئ 4 أسئلة اختبار", true)
        assertFalse(quiz.noAnswer)
        assertEquals(4, quiz.citations.size)
        // Impossible count: honest note, not silent fewer.
        val short = AssistantEngine.respond(doc, "أنشئ 20 أسئلة اختبار", true)
        assertTrue(short.text.contains("طلبت 20"))
    }

    @Test
    fun `compare attached waw without definite article and multi waw`() {
        val doc = DocumentIndex(
            listOf(
                AssistantPageText(
                    0,
                    "محمد طالب مجتهد يدرس الكيمياء كل يوم. " +
                        "علي طالب نشيط يدرس الفيزياء كل يوم. " +
                        "القلب يضخ الدم إلى الجسم كاملاً. " +
                        "الأوعية الدموية تنقل الدم بين الأعضاء. " +
                        "الرئتين تمتصان الأكسجين من الهواء.",
                    AssistantPageSource.TEXT_LAYER
                )
            )
        )
        val names = AssistantEngine.respond(doc, "قارن بين محمد وعلي", true)
        assertFalse(names.noAnswer)
        assertTrue(names.text.contains("علي"))
        // Split must be القلب / الأوعية الدموية, scored by retrieval,
        // not swallowed into one side.
        val organs = AssistantEngine.respond(
            doc, "قارن بين القلب والأوعية الدموية", true
        )
        assertFalse(organs.noAnswer)
        assertTrue(organs.text.contains("يضخ"))
        assertTrue(organs.text.contains("تنقل"))
    }

    @Test
    fun `arabic names stop at verbs and keep connector chains`() {
        val doc = DocumentIndex(
            listOf(
                AssistantPageText(
                    0,
                    "حضر الأستاذ سلمان سليم الاجتماع صباحاً. " +
                        "قال الدكتور محمد بن عبد الله إن الدرس مهم.",
                    AssistantPageSource.TEXT_LAYER
                )
            )
        )
        val names = AssistantEngine.respond(doc, "استخرج الأسماء", true)
        assertTrue(names.text.contains("سلمان سليم"))
        assertFalse(names.text.contains("سلمان سليم الاجتماع"))
        assertTrue(names.text.contains("محمد بن عبد الله"))
        assertFalse(names.text.contains("عبد الله إن"))
    }

    @Test
    fun `one common word match is not grounded`() {
        val doc = DocumentIndex(
            listOf(
                AssistantPageText(
                    0,
                    "عملية البناء الضوئي تحدث في أوراق النباتات الخضراء.",
                    AssistantPageSource.TEXT_LAYER
                )
            )
        )
        val answer = AssistantEngine.respond(
            doc, "ما عملية استخراج النفط من أعماق البحار؟", true
        )
        assertTrue(answer.noAnswer)
    }

    @Test
    fun `short page classification and cache key stability`() {
        assertEquals(
            AssistantPageSource.TEXT_LAYER,
            classifyAssistantPage(0, "الكيمياء").source
        )
        assertEquals(
            AssistantPageSource.TEXT_LAYER,
            classifyAssistantPage(0, "نور").source
        )
        assertEquals(
            AssistantPageSource.EMPTY,
            classifyAssistantPage(0, "  \n ").source
        )
        // Fingerprint key is stable across sessions; without one (or
        // for a protected document) there is no shared cache at all.
        assertEquals("doc|abc123|10", assistantCacheKey("abc123", 10))
        assertEquals(null, assistantCacheKey(null, 10))
        assertEquals(null, assistantCacheKey("  ", 10))
        assertEquals(
            null,
            assistantCacheKey("abc123", 10, isPasswordProtected = true)
        )
        assertEquals(
            AssistantPageSource.FAILED,
            classifyAssistantPage(0, "", extractionFailed = true).source
        )
    }

    @Test
    fun `restore merge keeps live messages`() {
        val stored = listOf(
            com.wathiq.pdfstudio.core.storage.assistant.AssistantChatMessage(
                com.wathiq.pdfstudio.core.storage.assistant.AssistantRole.USER,
                "قديم", emptyList(), 1L
            )
        )
        val live = listOf(
            com.wathiq.pdfstudio.core.storage.assistant.AssistantChatMessage(
                com.wathiq.pdfstudio.core.storage.assistant.AssistantRole.USER,
                "جديد", emptyList(), 2L
            )
        )
        assertEquals(
            listOf("قديم", "جديد"),
            mergeAssistantMessages(stored, live).map { it.text }
        )
        assertEquals(stored, mergeAssistantMessages(stored, stored))
    }

    @Test
    fun `summary page scope checked against real document not partial index`() {
        // Partial index: only page 1 of 10 indexed so far.
        val partial = DocumentIndex(
            listOf(
                AssistantPageText(
                    0,
                    "الخلية وحدة بناء الكائن الحي وتحتوي النواة.",
                    AssistantPageSource.TEXT_LAYER
                )
            ),
            totalPageCount = 10
        )
        // Not yet indexed: explicit, never a whole-document summary.
        val notYet = AssistantEngine.respond(partial, "لخص صفحة 5", true)
        assertTrue(notYet.noAnswer)
        assertTrue(notYet.text.contains("لم تُفهرس"))
        assertTrue(notYet.text.contains("1 من 10"))
        // Nonexistent page: explicit error, never silent whole summary.
        val missing = AssistantEngine.respond(partial, "لخص صفحة 99", true)
        assertTrue(missing.noAnswer)
        assertTrue(missing.text.contains("لا توجد صفحة 99"))
        assertTrue(missing.text.contains("10"))
        // Indexed page still summarises that page only.
        val ok = AssistantEngine.respond(partial, "لخص صفحة 1", true)
        assertFalse(ok.noAnswer)
        assertTrue(ok.citations.all { it.pageIndex == 0 })
        // Range partly indexed: partial summary with explicit note.
        val range = AssistantEngine.respond(partial, "لخص صفحات 1-3", true)
        assertFalse(range.noAnswer)
        assertTrue(range.text.contains("لم تُفهرس بعد"))
        // Range clamped to document end with a note.
        val clamped = AssistantEngine.respond(
            index(), "لخص صفحات 2-99", true
        )
        assertFalse(clamped.noAnswer)
        assertTrue(clamped.text.contains("طلبت حتى صفحة 99"))
    }

    @Test
    fun `one of two query terms is not grounded`() {
        val doc = DocumentIndex(
            listOf(
                AssistantPageText(
                    0, "عاصمة فرنسا هي باريس وتقع على نهر السين.",
                    AssistantPageSource.TEXT_LAYER
                )
            )
        )
        val misleading = AssistantEngine.respond(
            doc, "ما عاصمة اليابان؟", true
        )
        assertTrue(misleading.noAnswer)
        assertFalse(misleading.text.contains("باريس"))
        val ok = AssistantEngine.respond(doc, "ما عاصمة فرنسا؟", true)
        assertFalse(ok.noAnswer)
        assertTrue(ok.text.contains("باريس"))
    }

    @Test
    fun `cache store generation guard rejects stale writes`() {
        val store = AssistantIndexCacheStore()
        val page = AssistantPageText(
            0, "نص الصفحة الأولى كاملاً هنا.", AssistantPageSource.TEXT_LAYER
        )
        val failed = AssistantPageText(
            1, "", AssistantPageSource.FAILED
        )
        val genA = store.begin("doc|a|2")
        val genB = store.begin("doc|b|2")
        // Stale job from document A cannot overwrite B's cache.
        assertFalse(
            store.put(genA, "doc|a|2", null, mapOf(0 to page), 0)
        )
        assertTrue(
            store.put(
                genB, "doc|b|2", null,
                mapOf(0 to page, 1 to failed), 0
            )
        )
        assertEquals(null, store.get("doc|a|2"))
        val entry = store.get("doc|b|2")
        assertTrue(entry != null)
        // Failed pages are not cached (retried on reopen).
        assertEquals(setOf(0), entry!!.collected.keys)
        store.clear("doc|b|2")
        assertEquals(null, store.get("doc|b|2"))
        // Null key never caches.
        val genNull = store.begin(null)
        assertFalse(store.put(genNull, null, null, mapOf(0 to page), 0))
    }

    @Test
    fun `waiting replies are not persisted and coverage note is exact`() {
        assertFalse(
            shouldPersistAssistantAnswer(
                hasReadableText = false, isPasswordProtected = false
            )
        )
        assertFalse(
            shouldPersistAssistantAnswer(
                hasReadableText = true, isPasswordProtected = true
            )
        )
        assertTrue(
            shouldPersistAssistantAnswer(
                hasReadableText = true, isPasswordProtected = false
            )
        )
        assertEquals("", assistantCoverageNote(10, 10, true))
        val note = assistantCoverageNote(3, 10, true)
        assertTrue(note.contains("3 من 10"))
    }

    @Test
    fun `parse count normalised question word`() {
        assertEquals(7, AssistantEngine.parseCount("أنشئ ٧ سؤال"))
        assertEquals(3, AssistantEngine.parseCount("اصنع 3 سؤال"))
        assertEquals(2, AssistantEngine.parseCount("اصنع سؤالين"))
        assertEquals(null, AssistantEngine.parseCount("أسئلة عن عام 2026"))
    }

    @Test
    fun `invalid calendar dates are not extracted`() {
        val doc = DocumentIndex(
            listOf(
                AssistantPageText(
                    0,
                    "مواعيد: 31/02/2026 و 29/02/2025 و 29/02/2024 " +
                        "و31 أبريل 2026 و30 أبريل 2026 و32 يناير 2026 " +
                        "و15 مارس 2026 وFebruary 30, 2026 " +
                        "وMarch 15, 2026 و31 رمضان 1447هـ و29 رمضان 1447هـ.",
                    AssistantPageSource.TEXT_LAYER
                )
            )
        )
        val dates = AssistantEngine.respond(doc, "استخرج التواريخ", true)
        assertFalse(dates.noAnswer)
        assertFalse(dates.text.contains("31/02/2026"))
        assertFalse(dates.text.contains("29/02/2025"))
        assertTrue(dates.text.contains("29/02/2024"))
        assertFalse(dates.text.contains("31 أبريل"))
        assertTrue(dates.text.contains("30 أبريل"))
        assertFalse(dates.text.contains("32 يناير"))
        assertTrue(dates.text.contains("15 مارس"))
        assertFalse(dates.text.contains("February 30"))
        assertTrue(dates.text.contains("March 15"))
        assertFalse(dates.text.contains("31 رمضان"))
        assertTrue(dates.text.contains("29 رمضان"))
        assertFalse(
            AssistantEngine.isValidCalendarDate(31, 4, 2026)
        )
        assertTrue(AssistantEngine.isValidCalendarDate(29, 2, 2024))
    }

    @Test
    fun `cleaning removes symbols joins wrapped lines and folios`() {
        val doc = DocumentIndex(
            listOf(
                AssistantPageText(
                    0,
                    "وثيق PDF\n" +
                        "◆◆ التمثيل الضوئي عملية تصنع فيها النباتات\n" +
                        "غذاءها باستخدام ضوء الشمس والماء .\n" +
                        "12\n" +
                        "ينتج عنها الأكسجين والجلوكوز بنسبة 85 % .",
                    AssistantPageSource.TEXT_LAYER
                )
            )
        )
        val answer = AssistantEngine.respond(
            doc, "كيف تصنع النباتات غذاءها؟", true
        )
        assertFalse(answer.noAnswer)
        assertTrue(answer.text.contains("النباتات غذاءها"))
        assertFalse(answer.text.contains("◆"))
        assertFalse(answer.text.contains("85 %"))
    }

    @Test
    fun `visual order arabic line is restored`() {
        // Visual-order storage: word sequence and letters reversed.
        val logical = "التمثيل الضوئي عملية مهمة في حياة النبات"
        val visual = logical.split(" ").reversed()
            .joinToString(" ") { it.reversed() }
        assertEquals(logical, fixVisualOrderLine(visual))
        assertEquals(logical, fixVisualOrderLine(logical))
    }

    @Test
    fun `stemming matches inflected arabic forms`() {
        assertEquals(stemToken("النباتات"), stemToken("نبات"))
        val doc = DocumentIndex(
            listOf(
                AssistantPageText(
                    0,
                    "تحتاج النباتات إلى ضوء الشمس لتصنع غذاءها وتنمو.",
                    AssistantPageSource.TEXT_LAYER
                )
            )
        )
        val answer = AssistantEngine.respond(
            doc, "ما علاقة ضوء الشمس بالنبات؟", true
        )
        assertFalse(answer.noAnswer)
    }

    @Test
    fun `lam alef and shadda fragmentation repaired`() {
        assertEquals(
            "لا يحرر الضوء إلكترونات إلى الخارج",
            fixLamAlefFragments("ال يحرر الضوء إلكترونات إىل الخارج")
        )
        assertEquals("الأول", fixLamAlefFragments("األول"))
        assertEquals("كمّات", fixLamAlefFragments("كّم ات"))
    }

    @Test
    fun `real arabic pdf bidi garbage cleaned and answered`() {
        // Shape of extraction from a real Arabic lesson PDF: bidi
        // controls around every run, lam-alef fragmentation.
        val raw = "\u202Bالفكرة الرئيسة : الضوء إشعاع كهرومغناطيسي\u202C\n" +
            "\u202Bله طبيعة ثنائية : موجية وجسيمية معاً .\u202C\n" +
            "\u202Bال يحرر الضوء الأحمر إلكترونات إىل الخارج .\u202C"
        val doc = DocumentIndex(
            listOf(AssistantPageText(0, raw, AssistantPageSource.TEXT_LAYER))
        )
        val answer = AssistantEngine.respond(
            doc, "ما طبيعة الضوء؟", true
        )
        assertFalse(answer.noAnswer)
        assertTrue(answer.text.contains("موجية وجسيمية"))
        assertFalse(answer.text.contains("\u202B"))
        assertTrue(
            doc.passages.any { it.text.contains("لا يحرر") }
        )
    }

    @Test
    fun `lam alef repair never merges complete words`() {
        // Negative cases: correct Arabic that a broad shadda-join
        // would corrupt.
        assertEquals("كلّ ما فعلته", fixLamAlefFragments("كلّ ما فعلته"))
        assertEquals("إنّ ما حدث", fixLamAlefFragments("إنّ ما حدث"))
        assertEquals("أنَّ ما قاله", fixLamAlefFragments("أنَّ ما قاله"))
        assertEquals("أيّ شيء تريد", fixLamAlefFragments("أيّ شيء تريد"))
        assertEquals("كلّ من حضر", fixLamAlefFragments("كلّ من حضر"))
        assertEquals("مرّ بنا أمس", fixLamAlefFragments("مرّ بنا أمس"))
        assertEquals("حبّ الوطن", fixLamAlefFragments("حبّ الوطن"))
        // ىل repair only in known prepositions, never names.
        assertEquals("إسماعىل", fixLamAlefFragments("إسماعىل"))
        assertEquals("ذهب إلى على", fixLamAlefFragments("ذهب إىل عىل"))
        // Grammar-lesson standalone article stays.
        assertEquals("ال تنوين", fixLamAlefFragments("ال تنوين"))
        assertEquals("ال نفي", fixLamAlefFragments("ال نفي"))
        // Genuine fragmentation still repaired.
        assertEquals("كمّات", fixLamAlefFragments("كّم ات"))
        assertEquals("الشدّة", fixLamAlefFragments("الشدّ ة"))
        assertEquals(
            "لا يحرر الضوء",
            fixLamAlefFragments("ال يحرر الضوء")
        )
    }

    @Test
    fun `vocalized arabic and signs and symbols preserved`() {
        assertEquals("فِي بيت", fixLamAlefFragments("فِي بيت"))
        assertEquals("كَانَ فِي", fixLamAlefFragments("كَانَ فِي"))
        assertEquals("ال التعريف", fixLamAlefFragments("ال التعريف"))
        val doc = DocumentIndex(
            listOf(
                AssistantPageText(
                    0,
                    "درجة الحرارة -5 درجات مئوية في الشتاء القارس.\n" +
                        "الإجابة الصحيحة ✓ والخاطئة ✗ في مفتاح التصحيح.\n" +
                        "مساحة المربع x² وحجمه x³ في الهندسة.",
                    AssistantPageSource.TEXT_LAYER
                )
            )
        )
        assertTrue(doc.passages.any { it.text.contains("-5") })
        assertTrue(doc.passages.any { it.text.contains("✓") })
        assertTrue(doc.passages.any { it.text.contains("x^2") })
    }

    @Test
    fun `stopwords match after normalisation`() {
        // على/حتى/متى fold to علي/حتي/متي; the stop list must use
        // the folded forms or these words pollute retrieval.
        val tokens = contentTokens("على النبات حتى متى ينمو")
        assertFalse(tokens.contains("علي"))
        assertFalse(tokens.contains("حتي"))
        assertFalse(tokens.contains("متي"))
        assertTrue(tokens.isNotEmpty())
        // But علي the name survives: only على the preposition goes.
        assertTrue(contentTokens("علي طالب نشيط").contains("علي"))
        assertFalse(contentTokens("على الطاولة كتاب").contains("علي"))
    }

    @Test
    fun `bidi isolates stripped and extraction reads cleaned text`() {
        val raw = "قال الأستاذ سل\u2066مان سليم\u2069 في " +
            "12\u2067 مارس 2026 وبلغت نسبة النجاح 85\u2069% " +
            "في الفصل الأول من العام الدراسي الحالي."
        val cleaned = cleanAssistantText(raw)
        assertFalse(cleaned.contains("\u2066"))
        assertFalse(cleaned.contains("\u2069"))
        assertTrue(cleaned.contains("سلمان سليم"))
        val doc = DocumentIndex(
            listOf(
                AssistantPageText(0, raw, AssistantPageSource.TEXT_LAYER)
            )
        )
        val names = AssistantEngine.extractNames(doc, true)
        assertTrue(names.text.contains("سلمان سليم"))
        val dates = AssistantEngine.extractDates(doc, true)
        assertTrue(dates.text.contains("12 مارس 2026"))
        val numbers = AssistantEngine.extractNumbers(doc, true)
        assertTrue(numbers.text.contains("85%"))
        // No format character leaks into any extracted result.
        for (answer in listOf(names, dates, numbers)) {
            assertFalse(answer.text.any { isBidiOrInvisibleFormat(it.code) })
        }
    }

    @Test
    fun `repeated headers are not quoted as content`() {
        val pages = (0..3).map { i ->
            AssistantPageText(
                i,
                "مدرسة التطوير الأهلية\n" +
                    "محتوى الصفحة رقم ${i + 1} عن الكيمياء والذرات " +
                    "والإلكترونات في المستويات المختلفة للطاقة.",
                AssistantPageSource.TEXT_LAYER
            )
        }
        val doc = DocumentIndex(pages)
        assertTrue(
            doc.passages.none { it.text.contains("مدرسة التطوير") }
        )
    }

    @Test
    fun `garbled arabic page is rejected not summarised`() {
        // Shape of Salman's screenshot: spaced single letters,
        // replacement glyphs and reversed fragments.
        val garbled = "قـررت وزارة التعليـم تدريـ� س ه ذ ا ال ك ت " +
            "ا ب وطب ع ه ع ل ى نفقتها العلوم أ ال�ف الثاني " +
            "المتو�سط - الجزء الأول من المقرر ص أ قام بالت ليف " +
            "والمراجعة فريق من المتخ �� ين طبعة 2026 - 1448 ص"
        assertTrue(assessAssistantTextQuality(garbled).garbled)
        val doc = DocumentIndex(
            listOf(
                AssistantPageText(0, garbled, AssistantPageSource.TEXT_LAYER),
                AssistantPageText(1, "", AssistantPageSource.EMPTY)
            ),
            totalPageCount = 152
        )
        assertEquals(1, doc.garbledPageCount)
        assertFalse(doc.hasText)
        val answer = AssistantEngine.respond(doc, "لخص صفحة 1", true)
        assertTrue(answer.noAnswer)
        assertTrue(answer.text.contains("OCR"))
        assertFalse(answer.text.contains("س ه ذ ا"))
        assertTrue(answer.citations.isEmpty())
    }

    @Test
    fun `valid arabic and short title pass quality gate`() {
        val valid = "قررت وزارة التعليم تدريس هذا الكتاب على نفقتها " +
            "في مادة العلوم للصف الثاني المتوسط، الجزء الأول من " +
            "المقرر، وقام بالتأليف والمراجعة فريق من المتخصصين."
        assertFalse(assessAssistantTextQuality(valid).garbled)
        assertFalse(assessAssistantTextQuality("الكيمياء").garbled)
        val doc = DocumentIndex(
            listOf(AssistantPageText(0, valid, AssistantPageSource.TEXT_LAYER))
        )
        val answer = AssistantEngine.respond(doc, "لخص صفحة 1", true)
        assertFalse(answer.noAnswer)
        assertTrue(answer.citations.isNotEmpty())
    }

    @Test
    fun `ocr page replaces garbled page in index`() {
        val garbled = "س ه ذ ا ال ك ت ا ب � � ع ل ى ن ف ق ت ه ا " +
            "ا ل ع ل و م � � ا ل ث ا ن ي ا ل م ت و س ط"
        val ocr = "هذا الكتاب على نفقة وزارة التعليم في مادة " +
            "العلوم للصف الثاني المتوسط الجزء الأول."
        val doc = DocumentIndex(
            listOf(
                AssistantPageText(0, ocr, AssistantPageSource.OCR),
                AssistantPageText(1, garbled, AssistantPageSource.TEXT_LAYER)
            )
        )
        assertTrue(doc.hasText)
        assertTrue(doc.passages.all { it.pageIndex == 0 })
        val answer = AssistantEngine.respond(doc, "لخص صفحة 1", true)
        assertFalse(answer.noAnswer)
        assertTrue(answer.text.contains("وزارة التعليم"))
    }

    @Test
    fun `ocr index codec round trips arabic pages`() {
        val pages = mapOf(
            0 to "هذا الكتاب على نفقة وزارة التعليم.",
            151 to "الصفحة الأخيرة عن العلوم والطاقة."
        )
        assertEquals(pages, decodeAssistantOcrIndex(
            encodeAssistantOcrIndex(pages)
        ))
        assertEquals(
            emptyMap<Int, String>(),
            decodeAssistantOcrIndex("corrupt")
        )
        val (w, h) = assistantOcrRenderSize(595f, 842f)
        assertTrue(w in 2000..2600)
        assertTrue(h in 3000..3700)
    }

    @Test
    fun `pure spaced letters never become one giant word`() {
        val spaced = "ه ذ ا ا ل ك ت ا ب ع ل ى ن ف ق ة و ز ا ر ة " +
            "ا ل ت ع ل ي م ف ي م ا د ة ا ل ع ل و م ل ل ص ف " +
            "ا ل ث ا ن ي ا ل م ت و س ط ا ل ج ز ء ا ل أ و ل"
        assertTrue(assessAssistantTextQuality(spaced).garbled)
        val repaired = repairAssistantArabicText(spaced)
        assertTrue(
            assessAssistantTextQuality(repaired).garbled ||
                repaired.split(" ").size > 5
        )
        val doc = DocumentIndex(
            listOf(
                AssistantPageText(0, spaced, AssistantPageSource.TEXT_LAYER)
            )
        )
        assertFalse(doc.hasText)
    }
}

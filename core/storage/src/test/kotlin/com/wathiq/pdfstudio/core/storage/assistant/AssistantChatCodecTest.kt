package com.wathiq.pdfstudio.core.storage.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class AssistantChatCodecTest {

    @Test
    fun `round trip preserves arabic text citations and roles`() {
        val messages = listOf(
            AssistantChatMessage(
                AssistantRole.USER, "لخّص صفحة ٢؟\nمن فضلك", emptyList(), 100L
            ),
            AssistantChatMessage(
                AssistantRole.ASSISTANT,
                "ملخص… [صفحة 2]\tمع تبويب",
                listOf(1, 0, 1),
                200L
            )
        )
        val decoded = decodeAssistantMessages(encodeAssistantMessages(messages))
        assertEquals(2, decoded.size)
        assertEquals(messages[0].text, decoded[0].text)
        assertEquals(AssistantRole.USER, decoded[0].role)
        assertEquals(messages[1].text, decoded[1].text)
        // Citations de-duplicated, order preserved.
        assertEquals(listOf(1, 0), decoded[1].citationPages)
        assertEquals(200L, decoded[1].createdAtEpochMs)
    }

    @Test
    fun `corrupt and unknown data decode to empty or partial`() {
        assertTrue(decodeAssistantMessages(null).isEmpty())
        assertTrue(decodeAssistantMessages("").isEmpty())
        assertTrue(decodeAssistantMessages("v9\nU\t1\t\tAAAA").isEmpty())
        val partial = decodeAssistantMessages(
            "v1\ngarbage\nX\t1\t\tAAAA\n" +
                encodeAssistantMessages(
                    listOf(
                        AssistantChatMessage(
                            AssistantRole.USER, "مرحبا", emptyList(), 1L
                        )
                    )
                ).removePrefix("v1\n")
        )
        assertEquals(1, partial.size)
        assertEquals("مرحبا", partial[0].text)
    }

    @Test
    fun `caps messages and text length`() {
        val many = (1..250).map {
            AssistantChatMessage(AssistantRole.USER, "رسالة $it", emptyList(), it.toLong())
        }
        val decoded = decodeAssistantMessages(encodeAssistantMessages(many))
        assertEquals(MAX_ASSISTANT_MESSAGES_PER_DOCUMENT, decoded.size)
        assertEquals("رسالة 250", decoded.last().text)

        val long = AssistantChatMessage(
            AssistantRole.ASSISTANT, "ا".repeat(20_000), emptyList(), 1L
        )
        val decodedLong = decodeAssistantMessages(
            encodeAssistantMessages(listOf(long))
        )
        assertEquals(
            MAX_ASSISTANT_MESSAGE_CHARS, decodedLong[0].text.length
        )
    }

    @Test
    fun `preference key hashes non hex identifiers`() {
        assertEquals(
            "doc_abcdef0123456789",
            assistantPreferenceKeyName("ABCDEF0123456789")
        )
        val hashed = assistantPreferenceKeyName("content://some/uri?x=1")
        assertTrue(hashed.startsWith("doc_h_"))
        assertTrue(!hashed.contains("content"))
        assertEquals(hashed, assistantPreferenceKeyName("content://some/uri?x=1"))
    }

    @Test
    fun `blank document key fails loudly not silently`() {
        try {
            requireAssistantDocumentKey("  ")
            fail("blank key must throw")
        } catch (expected: IllegalArgumentException) {
            // expected
        }
        assertEquals("abc", requireAssistantDocumentKey("abc"))
    }

    @Test
    fun `prune plan caps documents and total size keeping newest`() {
        val entries = (1..60).map {
            Triple("doc_$it", it.toLong(), 100)
        }
        val drop = assistantPrunePlan(entries, keepKey = "doc_60")
        assertEquals(10, drop.size)
        assertTrue("doc_1" in drop)
        assertFalse("doc_60" in drop)
        // Size cap alone also prunes, oldest first.
        val big = listOf(
            Triple("doc_a", 1L, 4_000_000),
            Triple("doc_b", 2L, 4_000_000),
            Triple("doc_c", 3L, 100)
        )
        assertEquals(
            listOf("doc_a"),
            assistantPrunePlan(big, keepKey = "doc_c")
        )
        assertTrue(
            assistantPrunePlan(entries.take(3), keepKey = "doc_3").isEmpty()
        )
    }
}

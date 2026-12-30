package com.wathiq.pdfstudio.core.common.preferences

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EffectiveLanguageAndThemeTest {

    @Test
    fun `manual arabic and english are preserved regardless of device language`() {
        assertEquals(AppLanguage.ARABIC, resolveEffectiveLanguage(AppLanguage.ARABIC, "en"))
        assertEquals(AppLanguage.ARABIC, resolveEffectiveLanguage(AppLanguage.ARABIC, null))
        assertEquals(AppLanguage.ENGLISH, resolveEffectiveLanguage(AppLanguage.ENGLISH, "ar"))
        assertEquals(AppLanguage.ENGLISH, resolveEffectiveLanguage(AppLanguage.ENGLISH, null))
    }

    @Test
    fun `system follows actual device language`() {
        assertEquals(AppLanguage.ARABIC, resolveEffectiveLanguage(AppLanguage.SYSTEM, "ar"))
        assertEquals(AppLanguage.ARABIC, resolveEffectiveLanguage(AppLanguage.SYSTEM, "ar-SA"))
        assertEquals(AppLanguage.ARABIC, resolveEffectiveLanguage(AppLanguage.SYSTEM, "AR_eg"))
        assertEquals(AppLanguage.ENGLISH, resolveEffectiveLanguage(AppLanguage.SYSTEM, "en"))
        assertEquals(AppLanguage.ENGLISH, resolveEffectiveLanguage(AppLanguage.SYSTEM, "en-US"))
    }

    @Test
    fun `system with unsupported or missing device language falls back to english`() {
        assertEquals(AppLanguage.ENGLISH, resolveEffectiveLanguage(AppLanguage.SYSTEM, "fr"))
        assertEquals(AppLanguage.ENGLISH, resolveEffectiveLanguage(AppLanguage.SYSTEM, ""))
        assertEquals(AppLanguage.ENGLISH, resolveEffectiveLanguage(AppLanguage.SYSTEM, null))
    }

    @Test
    fun `resolved language is never system and isArabic reflects it`() {
        AppLanguage.entries.forEach { selected ->
            listOf("ar", "en", "fr", null).forEach { systemTag ->
                val resolved = resolveEffectiveLanguage(selected, systemTag)
                assertTrue(resolved == AppLanguage.ARABIC || resolved == AppLanguage.ENGLISH)
                assertEquals(resolved == AppLanguage.ARABIC, resolved.isArabic)
            }
        }
    }

    @Test
    fun `theme mode decision preserves system light and dark`() {
        assertTrue(ThemeMode.SYSTEM.isDark(systemInDarkTheme = true))
        assertFalse(ThemeMode.SYSTEM.isDark(systemInDarkTheme = false))
        assertFalse(ThemeMode.LIGHT.isDark(systemInDarkTheme = true))
        assertFalse(ThemeMode.LIGHT.isDark(systemInDarkTheme = false))
        assertTrue(ThemeMode.DARK.isDark(systemInDarkTheme = true))
        assertTrue(ThemeMode.DARK.isDark(systemInDarkTheme = false))
    }
}

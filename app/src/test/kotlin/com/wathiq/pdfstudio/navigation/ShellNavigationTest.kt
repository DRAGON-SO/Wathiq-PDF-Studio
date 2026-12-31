package com.wathiq.pdfstudio.navigation

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShellNavigationTest {
    @Test
    fun `selected state matches each shell destination`() {
        assertTrue(isShellDestinationSelected(WathiqRoutes.HOME, WathiqRoutes.HOME))
        assertTrue(isShellDestinationSelected(WathiqRoutes.HISTORY, WathiqRoutes.HISTORY))
        assertTrue(isShellDestinationSelected(WathiqRoutes.SETTINGS, WathiqRoutes.SETTINGS))
        assertTrue(
            isShellDestinationSelected(WathiqRoutes.READER, WathiqRoutes.READER_BASE)
        )
        assertFalse(
            isShellDestinationSelected(WathiqRoutes.SETTINGS, WathiqRoutes.HOME)
        )
        assertFalse(isShellDestinationSelected(null, WathiqRoutes.HOME))
    }
}

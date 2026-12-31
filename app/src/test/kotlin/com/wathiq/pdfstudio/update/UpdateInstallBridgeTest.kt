package com.wathiq.pdfstudio.update

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Terminal-status delivery from [UpdateInstallReceiver] to the update
 * engine: exactly one delivery per registration, and a handler that
 * registers a fresh handler while handling a status (the retry path)
 * must not have that fresh registration wiped by the delivery.
 */
class UpdateInstallBridgeTest {

    @After
    fun clearBridge() {
        UpdateInstallBridge.clear()
    }

    @Test
    fun `terminal status is delivered once and then cleared`() {
        val received = mutableListOf<Int>()
        UpdateInstallBridge.register { received += it }

        UpdateInstallBridge.dispatchAndClear(0)
        UpdateInstallBridge.dispatchAndClear(-1)

        assertEquals(listOf(0), received)
    }

    @Test
    fun `handler registering during delivery is not wiped`() {
        val received = mutableListOf<Int>()
        UpdateInstallBridge.register { status ->
            received += status
            // Retry: a new install registers its handler synchronously
            // while the terminal status is being handled.
            UpdateInstallBridge.register { received += it }
        }

        UpdateInstallBridge.dispatchAndClear(1)
        UpdateInstallBridge.dispatchAndClear(2)

        assertEquals(listOf(1, 2), received)
    }
}

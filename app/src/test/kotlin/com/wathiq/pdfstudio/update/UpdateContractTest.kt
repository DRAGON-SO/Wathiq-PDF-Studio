package com.wathiq.pdfstudio.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Type-level contract of the update engine as it exists in
 * `UpdateModels.kt`: [AvailableUpdate] fields, the nine [UpdateState]
 * states with their payloads, and the [UpdateFailure] entries.
 */
class UpdateContractTest {

    @Test
    fun `available update retains every field exactly`() {
        val update = AvailableUpdate(
            versionCode = 42L,
            versionName = "3.2.1",
            notesAr = "ملاحظات",
            notesEn = "Notes",
            apkUrl = UpdateTestFixtures.VALID_APK_URL,
            apkSizeBytes = 61_234_567L,
            sha256 = UpdateTestFixtures.VALID_SHA256
        )

        assertEquals(42L, update.versionCode)
        assertEquals("3.2.1", update.versionName)
        assertEquals("ملاحظات", update.notesAr)
        assertEquals("Notes", update.notesEn)
        assertEquals(UpdateTestFixtures.VALID_APK_URL, update.apkUrl)
        assertEquals(61_234_567L, update.apkSizeBytes)
        assertEquals(UpdateTestFixtures.VALID_SHA256, update.sha256)
    }

    @Test
    fun `available updates with equal fields are equal`() {
        assertEquals(UpdateTestFixtures.update(), UpdateTestFixtures.update())
        assertEquals(
            UpdateTestFixtures.update().hashCode(),
            UpdateTestFixtures.update().hashCode()
        )
    }

    @Test
    fun `available updates differing in any field are not equal`() {
        val base = UpdateTestFixtures.update()

        assertNotEquals(base, UpdateTestFixtures.update(versionCode = 11L))
        assertNotEquals(base, UpdateTestFixtures.update(versionName = "2.0.1"))
        assertNotEquals(base, UpdateTestFixtures.update(notesAr = "أخرى"))
        assertNotEquals(base, UpdateTestFixtures.update(notesEn = "Other"))
        assertNotEquals(
            base,
            UpdateTestFixtures.update(
                apkUrl = "https://github.com/DRAGON-SO/Wathiq-PDF-Studio/" +
                    "releases/download/v2.0.1/wathiq-2.0.1.apk"
            )
        )
        assertNotEquals(base, UpdateTestFixtures.update(apkSizeBytes = 1L))
        assertNotEquals(base, UpdateTestFixtures.update(sha256 = "f".repeat(64)))
    }

    @Test
    fun `update state has exactly the nine documented states`() {
        val update = UpdateTestFixtures.update()
        val states: List<UpdateState> = listOf(
            UpdateState.Idle,
            UpdateState.Checking,
            UpdateState.UpToDate,
            UpdateState.Available(update),
            UpdateState.Downloading(update, 0L, update.apkSizeBytes),
            UpdateState.Verifying(update),
            UpdateState.ReadyToInstall(update),
            UpdateState.Installing(update),
            UpdateState.Failed(UpdateFailure.NETWORK, null)
        )

        // The exhaustive when is the compile-time guard: adding or removing
        // a state breaks this test's compilation until it is updated.
        // (No reflection: kotlin-reflect is not on the unit-test classpath.)
        val stateNames = states.map { state ->
            when (state) {
                UpdateState.Idle -> "Idle"
                UpdateState.Checking -> "Checking"
                UpdateState.UpToDate -> "UpToDate"
                is UpdateState.Available -> "Available"
                is UpdateState.Downloading -> "Downloading"
                is UpdateState.Verifying -> "Verifying"
                is UpdateState.ReadyToInstall -> "ReadyToInstall"
                is UpdateState.Installing -> "Installing"
                is UpdateState.Failed -> "Failed"
            }
        }

        assertEquals(9, states.size)
        assertEquals(
            setOf(
                "Idle",
                "Checking",
                "UpToDate",
                "Available",
                "Downloading",
                "Verifying",
                "ReadyToInstall",
                "Installing",
                "Failed"
            ),
            stateNames.toSet()
        )
        assertEquals(9, states.map { it.javaClass }.toSet().size)
    }

    @Test
    fun `idle checking and up to date are distinct singleton states`() {
        assertSame(UpdateState.Idle, UpdateState.Idle)
        assertSame(UpdateState.Checking, UpdateState.Checking)
        assertSame(UpdateState.UpToDate, UpdateState.UpToDate)

        assertNotEquals(UpdateState.Idle, UpdateState.Checking)
        assertNotEquals(UpdateState.Idle, UpdateState.UpToDate)
        assertNotEquals(UpdateState.Checking, UpdateState.UpToDate)
    }

    @Test
    fun `available state carries the offered update`() {
        val update = UpdateTestFixtures.update()

        val state: UpdateState = UpdateState.Available(update)

        assertTrue(state is UpdateState.Available)
        assertEquals(update, (state as UpdateState.Available).update)
        assertEquals(UpdateState.Available(update), state)
        assertNotEquals(UpdateState.Available(update), UpdateState.UpToDate)
    }

    @Test
    fun `downloading state carries update and byte progress`() {
        val update = UpdateTestFixtures.update()

        val state = UpdateState.Downloading(
            update = update,
            downloadedBytes = 1_048_576L,
            totalBytes = update.apkSizeBytes
        )

        assertEquals(update, state.update)
        assertEquals(1_048_576L, state.downloadedBytes)
        assertEquals(update.apkSizeBytes, state.totalBytes)
        assertNotEquals(
            state,
            UpdateState.Downloading(update, 2_048_576L, update.apkSizeBytes)
        )
    }

    @Test
    fun `verifying ready and installing states carry the update`() {
        val update = UpdateTestFixtures.update()

        assertEquals(update, UpdateState.Verifying(update).update)
        assertEquals(update, UpdateState.ReadyToInstall(update).update)
        assertEquals(update, UpdateState.Installing(update).update)

        // Same payload, different phase: states must not compare equal.
        assertNotEquals(UpdateState.Verifying(update), UpdateState.ReadyToInstall(update))
        assertNotEquals(UpdateState.ReadyToInstall(update), UpdateState.Installing(update))
        assertNotEquals(UpdateState.Available(update), UpdateState.Verifying(update))
    }

    @Test
    fun `failed state carries reason and optionally the known update`() {
        val update = UpdateTestFixtures.update()

        val withUpdate = UpdateState.Failed(UpdateFailure.HASH_MISMATCH, update)
        assertEquals(UpdateFailure.HASH_MISMATCH, withUpdate.reason)
        assertEquals(update, withUpdate.update)

        val withoutUpdate = UpdateState.Failed(UpdateFailure.NETWORK, null)
        assertEquals(UpdateFailure.NETWORK, withoutUpdate.reason)
        assertNull(withoutUpdate.update)

        assertNotEquals(withUpdate, withoutUpdate)
    }

    @Test
    fun `update failure has exactly the documented entries`() {
        assertEquals(
            listOf(
                "NETWORK",
                "RATE_LIMITED",
                "NO_RELEASE",
                "BAD_METADATA",
                "DOWNLOAD_FAILED",
                "HASH_MISMATCH",
                "SIGNATURE_MISMATCH",
                "PACKAGE_MISMATCH",
                "DOWNGRADE",
                "INSTALL_PERMISSION_DENIED",
                "INSTALL_FAILED",
                "CANCELLED"
            ),
            UpdateFailure.entries.map { it.name }
        )
    }
}

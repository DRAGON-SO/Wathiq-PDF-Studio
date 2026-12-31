package com.wathiq.pdfstudio.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Decision contract for [UpdatePolicy.decide] (see [UpdateTestFixtures] for
 * the required pure extraction): an update is offered only when the
 * candidate's versionCode is strictly greater than the installed one.
 * Equal or lower must resolve to [UpdateState.UpToDate] — this is what
 * prevents the phantom-update loop where an already-installed build keeps
 * being offered as an update. Also covers [UpdatePolicy.isAllowedHttpsUrl]:
 * HTTPS only, GitHub hosts only.
 */
class UpdatePolicyTest {

    @Test
    fun `equal versionCode does not offer an update`() {
        val candidate = UpdateTestFixtures.update(versionCode = 10L)

        val state = UpdatePolicy.decide(currentVersionCode = 10L, candidate = candidate)

        assertEquals(UpdateState.UpToDate, state)
    }

    @Test
    fun `lower versionCode does not offer an update`() {
        val candidate = UpdateTestFixtures.update(versionCode = 9L)

        val state = UpdatePolicy.decide(currentVersionCode = 10L, candidate = candidate)

        assertEquals(UpdateState.UpToDate, state)
    }

    @Test
    fun `much lower versionCode does not offer an update`() {
        val candidate = UpdateTestFixtures.update(versionCode = 1L)

        val state = UpdatePolicy.decide(currentVersionCode = 10_000L, candidate = candidate)

        assertEquals(UpdateState.UpToDate, state)
    }

    @Test
    fun `higher versionName with equal versionCode does not offer an update`() {
        // versionCode is the authority; a renamed/republished build with the
        // same code must not trigger an offer (phantom-update loop).
        val candidate = UpdateTestFixtures.update(
            versionCode = 10L,
            versionName = "9.9.9"
        )

        val state = UpdatePolicy.decide(currentVersionCode = 10L, candidate = candidate)

        assertEquals(UpdateState.UpToDate, state)
    }

    @Test
    fun `higher versionName with lower versionCode does not offer an update`() {
        val candidate = UpdateTestFixtures.update(
            versionCode = 9L,
            versionName = "9.9.9"
        )

        val state = UpdatePolicy.decide(currentVersionCode = 10L, candidate = candidate)

        assertEquals(UpdateState.UpToDate, state)
    }

    @Test
    fun `versionCode greater by one offers the update`() {
        val candidate = UpdateTestFixtures.update(versionCode = 11L)

        val state = UpdatePolicy.decide(currentVersionCode = 10L, candidate = candidate)

        assertTrue(state is UpdateState.Available)
        assertEquals(candidate, (state as UpdateState.Available).update)
    }

    @Test
    fun `much greater versionCode offers the update`() {
        val candidate = UpdateTestFixtures.update(versionCode = 10_000L)

        val state = UpdatePolicy.decide(currentVersionCode = 10L, candidate = candidate)

        assertEquals(UpdateState.Available(candidate), state)
    }

    @Test
    fun `first published build is offered to a zero current versionCode`() {
        val candidate = UpdateTestFixtures.update(versionCode = 1L)

        val state = UpdatePolicy.decide(currentVersionCode = 0L, candidate = candidate)

        assertEquals(UpdateState.Available(candidate), state)
    }

    @Test
    fun `max versionCode is offered over max minus one without overflow`() {
        val candidate = UpdateTestFixtures.update(versionCode = Long.MAX_VALUE)

        val state = UpdatePolicy.decide(
            currentVersionCode = Long.MAX_VALUE - 1L,
            candidate = candidate
        )

        assertEquals(UpdateState.Available(candidate), state)
    }

    @Test
    fun `equal max versionCode does not offer an update`() {
        val candidate = UpdateTestFixtures.update(versionCode = Long.MAX_VALUE)

        val state = UpdatePolicy.decide(
            currentVersionCode = Long.MAX_VALUE,
            candidate = candidate
        )

        assertEquals(UpdateState.UpToDate, state)
    }

    @Test
    fun `decide is pure and repeatable for the same inputs`() {
        val candidate = UpdateTestFixtures.update(versionCode = 11L)

        val first = UpdatePolicy.decide(currentVersionCode = 10L, candidate = candidate)
        val second = UpdatePolicy.decide(currentVersionCode = 10L, candidate = candidate)

        assertEquals(first, second)
        assertEquals(UpdateState.Available(candidate), first)
    }

    @Test
    fun `offered update is carried through unchanged`() {
        val candidate = UpdateTestFixtures.update(
            versionCode = 11L,
            versionName = "2.1.0",
            notesAr = "ملاحظات الإصدار",
            notesEn = "Release notes",
            apkUrl = "https://github.com/DRAGON-SO/Wathiq-PDF-Studio/releases/download/v2.1.0/wathiq-2.1.0.apk",
            apkSizeBytes = 60_000_000L,
            sha256 = UpdateTestFixtures.VALID_SHA256
        )

        val state = UpdatePolicy.decide(currentVersionCode = 10L, candidate = candidate)

        val offered = (state as UpdateState.Available).update
        assertEquals(11L, offered.versionCode)
        assertEquals("2.1.0", offered.versionName)
        assertEquals("ملاحظات الإصدار", offered.notesAr)
        assertEquals("Release notes", offered.notesEn)
        assertEquals(
            "https://github.com/DRAGON-SO/Wathiq-PDF-Studio/releases/download/v2.1.0/wathiq-2.1.0.apk",
            offered.apkUrl
        )
        assertEquals(60_000_000L, offered.apkSizeBytes)
        assertEquals(UpdateTestFixtures.VALID_SHA256, offered.sha256)
    }

    // ---- Automatic-check throttle -----------------------------------------

    @Test
    fun `auto check is due when none has run yet`() {
        assertTrue(UpdatePolicy.isAutoCheckDue(0L, 1_000L, 12_000L))
        assertTrue(UpdatePolicy.isAutoCheckDue(-1L, 1_000L, 12_000L))
    }

    @Test
    fun `auto check is throttled inside the interval and due after it`() {
        val last = 100_000L
        val interval = 12_000L
        assertFalse(UpdatePolicy.isAutoCheckDue(last, last, interval))
        assertFalse(
            UpdatePolicy.isAutoCheckDue(last, last + interval - 1L, interval)
        )
        assertTrue(UpdatePolicy.isAutoCheckDue(last, last + interval, interval))
        assertTrue(
            UpdatePolicy.isAutoCheckDue(last, last + interval + 1L, interval)
        )
    }

    @Test
    fun `auto check is due when the stored timestamp is in the future`() {
        // Device clock moved backwards: a future last-check must not
        // suppress automatic checks until the clock catches up.
        assertTrue(UpdatePolicy.isAutoCheckDue(200_000L, 100_000L, 12_000L))
    }

    // ---- APK / metadata URL allow-list ------------------------------------

    @Test
    fun `https github urls are allowed`() {
        assertTrue(UpdatePolicy.isAllowedHttpsUrl(UpdateTestFixtures.VALID_APK_URL))
        assertTrue(
            UpdatePolicy.isAllowedHttpsUrl(
                "https://api.github.com/repos/DRAGON-SO/Wathiq-PDF-Studio/releases/latest"
            )
        )
        assertTrue(
            UpdatePolicy.isAllowedHttpsUrl(
                "https://objects.githubusercontent.com/github-production-release-asset/1/abc"
            )
        )
        assertTrue(
            UpdatePolicy.isAllowedHttpsUrl(
                "https://release-assets.githubusercontent.com/github-production-release-asset/1/abc?sig=x"
            )
        )
    }

    @Test
    fun `plain http urls are rejected even on github hosts`() {
        assertFalse(
            UpdatePolicy.isAllowedHttpsUrl(
                "http://github.com/DRAGON-SO/Wathiq-PDF-Studio/releases/download/v2.0.0/wathiq-2.0.0.apk"
            )
        )
        assertFalse(UpdatePolicy.isAllowedHttpsUrl("http://api.github.com/repos/x/y"))
        assertFalse(
            UpdatePolicy.isAllowedHttpsUrl("http://objects.githubusercontent.com/asset")
        )
    }

    @Test
    fun `non https schemes are rejected`() {
        assertFalse(UpdatePolicy.isAllowedHttpsUrl("ftp://github.com/wathiq.apk"))
        assertFalse(UpdatePolicy.isAllowedHttpsUrl("file:///sdcard/wathiq.apk"))
        assertFalse(UpdatePolicy.isAllowedHttpsUrl("content://com.example/wathiq.apk"))
    }

    @Test
    fun `https urls on non github hosts are rejected`() {
        assertFalse(UpdatePolicy.isAllowedHttpsUrl("https://example.com/wathiq.apk"))
        assertFalse(UpdatePolicy.isAllowedHttpsUrl("https://github.com.evil.com/wathiq.apk"))
        assertFalse(UpdatePolicy.isAllowedHttpsUrl("https://evilgithub.com/wathiq.apk"))
        assertFalse(
            UpdatePolicy.isAllowedHttpsUrl("https://githubusercontent.com.evil.com/asset")
        )
        assertFalse(
            UpdatePolicy.isAllowedHttpsUrl("https://notgithubusercontent.com/asset")
        )
    }

    @Test
    fun `relative schemeless and blank urls are rejected`() {
        assertFalse(UpdatePolicy.isAllowedHttpsUrl("/releases/download/v2.0.0/wathiq.apk"))
        assertFalse(UpdatePolicy.isAllowedHttpsUrl("github.com/DRAGON-SO/Wathiq-PDF-Studio"))
        assertFalse(UpdatePolicy.isAllowedHttpsUrl("//github.com/DRAGON-SO/Wathiq-PDF-Studio"))
        assertFalse(UpdatePolicy.isAllowedHttpsUrl(""))
        assertFalse(UpdatePolicy.isAllowedHttpsUrl("   "))
        assertFalse(UpdatePolicy.isAllowedHttpsUrl("not a url"))
    }
}

package com.wathiq.pdfstudio.update

import java.net.URL

/**
 * Pure update decisions, extracted verbatim from [UpdateManager] so they
 * run in JVM unit tests: no Android types, no I/O.
 */
internal object UpdatePolicy {

    /**
     * An update is offered only when [candidate]'s versionCode is strictly
     * greater than [currentVersionCode]. Equal or lower resolves to
     * [UpdateState.UpToDate] — this is what prevents the phantom-update
     * loop where an already-installed build keeps being offered.
     * versionName never influences the decision.
     */
    fun decide(currentVersionCode: Long, candidate: AvailableUpdate): UpdateState =
        if (candidate.versionCode > currentVersionCode) {
            UpdateState.Available(candidate)
        } else {
            UpdateState.UpToDate
        }

    /**
     * An automatic check is due when none has run yet ([lastCheckMs] <= 0),
     * when the interval has elapsed, or when the stored timestamp lies in
     * the future (device clock moved backwards) — a future timestamp must
     * not suppress automatic checks until the clock catches up.
     */
    fun isAutoCheckDue(lastCheckMs: Long, nowMs: Long, intervalMs: Long): Boolean =
        lastCheckMs <= 0L || nowMs - lastCheckMs !in 0 until intervalMs

    /** HTTPS only, GitHub hosts only (every redirect hop is re-checked). */
    fun isAllowedHttpsUrl(url: String): Boolean {
        val parsed = try {
            URL(url)
        } catch (e: Exception) {
            return false
        }
        if (parsed.protocol != "https") return false
        val host = parsed.host.lowercase()
        return host == "github.com" ||
            host == "api.github.com" ||
            host.endsWith(".githubusercontent.com")
    }
}

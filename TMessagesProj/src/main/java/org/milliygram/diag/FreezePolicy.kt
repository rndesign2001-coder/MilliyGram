package org.milliygram.diag

/**
 * MilliyGram: what [FreezeWatchdog] counts as a freeze and which freezes it writes down. No Android here.
 * All times are SystemClock.uptimeMillis() values. Only the watchdog thread calls it.
 */
class FreezePolicy(
    /** The main thread silent this long while the app is in front = a freeze the user feels. */
    val freezeMs: Long = 2_000L,
    /** Records per process at most, so one stuck screen cannot fill the log. */
    private val maxReports: Int = 5,
    /** Minimum time between two records of one process. */
    private val gapMs: Long = 2 * 60_000L,
    /** Freezes this soon after start are the cold start, not something the user does. */
    private val startupGraceMs: Long = 15_000L,
) {
    private var reports = 0
    private var lastReportAt = 0L

    fun isFreeze(postedAt: Long, now: Long): Boolean = now - postedAt >= freezeMs

    /** Whether a freeze that began at [freezeStartedAt] may be recorded now; when true it is counted. */
    fun tryReport(now: Long, freezeStartedAt: Long, processStart: Long, debuggerAttached: Boolean): Boolean {
        if (debuggerAttached) return false
        if (freezeStartedAt - processStart < startupGraceMs) return false
        if (reports >= maxReports) return false
        if (reports > 0 && now - lastReportAt < gapMs) return false
        reports++
        lastReportAt = now
        return true
    }
}

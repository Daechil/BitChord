package com.music.bitchord.playback

/** KO: what read-ahead does for the tracks after the playing one: how many, and whether their bytes are read too. */
data class ReadAheadPlan(val depth: Int = 1, val bytes: Boolean = true)

/** KO: the listener's read-ahead settings (설정 › 소스 › 무손실 재생), turned into a [ReadAheadPlan]. */
object ReadAhead {
    const val MAX = 3

    /** The 무손실 기다리기 choices, in seconds; a tap steps to the next. */
    val WAIT_STEPS = listOf(0, 3, 5, 10)

    /**
     * [count] tracks ahead (0 = off), at most one on a metered network when [meteredOne],
     * and one looked up but not downloaded while the listener is [skipping] through —
     * whatever is read ahead then is mostly thrown away.
     */
    fun plan(count: Int, metered: Boolean, meteredOne: Boolean, skipping: Boolean): ReadAheadPlan {
        val depth = count.coerceIn(0, MAX).let { if (metered && meteredOne) minOf(it, 1) else it }
        return if (skipping) ReadAheadPlan(minOf(depth, 1), bytes = false) else ReadAheadPlan(depth)
    }
}

/**
 * KO: notices the listener skipping through: two tracks in a row left within [quickMs] by a
 * skip make it [skipping] until the playing one has had [settleMs].
 */
class SkipThrottle(private val quickMs: Long = 15_000L, private val settleMs: Long = 30_000L) {
    private var quickSkips = 0
    private var startedAt: Long? = null

    /** A new track started at [now]; [skipped] when the listener moved on rather than the last one ending. */
    fun onTrackStarted(now: Long, skipped: Boolean) {
        val played = startedAt?.let { now - it }
        quickSkips = if (skipped && played != null && played < quickMs) quickSkips + 1 else 0
        startedAt = now
    }

    fun skipping(now: Long): Boolean = settlesInMs(now) > 0

    /** How long until [skipping] ends by itself; 0 when it isn't on. */
    fun settlesInMs(now: Long): Long {
        val start = startedAt ?: return 0
        return if (quickSkips >= 2) (settleMs - (now - start)).coerceAtLeast(0) else 0
    }
}

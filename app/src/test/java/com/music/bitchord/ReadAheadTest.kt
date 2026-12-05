package com.music.bitchord

import com.music.bitchord.playback.ReadAhead
import com.music.bitchord.playback.ReadAheadPlan
import com.music.bitchord.playback.SkipThrottle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadAheadTest {
    @Test
    fun `the listener's count, capped on mobile data and while skipping`() {
        assertEquals(ReadAheadPlan(3), ReadAhead.plan(3, metered = false, meteredOne = true, skipping = false))
        assertEquals(ReadAheadPlan(1), ReadAhead.plan(3, metered = true, meteredOne = true, skipping = false))
        assertEquals(ReadAheadPlan(3), ReadAhead.plan(3, metered = true, meteredOne = false, skipping = false))
        assertEquals(ReadAheadPlan(0), ReadAhead.plan(0, metered = false, meteredOne = true, skipping = false))
        assertEquals(ReadAheadPlan(1, bytes = false), ReadAhead.plan(2, metered = false, meteredOne = true, skipping = true))
        assertEquals(ReadAheadPlan(0, bytes = false), ReadAhead.plan(0, metered = false, meteredOne = true, skipping = true))
        assertEquals(ReadAheadPlan(3), ReadAhead.plan(9, metered = false, meteredOne = true, skipping = false))
    }

    @Test
    fun `two quick skips in a row slow read-ahead until a track has played a while`() {
        val throttle = SkipThrottle(quickMs = 15_000, settleMs = 30_000)
        throttle.onTrackStarted(0, skipped = false)
        throttle.onTrackStarted(5_000, skipped = true) // first quick skip
        assertFalse(throttle.skipping(5_000))
        throttle.onTrackStarted(9_000, skipped = true) // second in a row
        assertTrue(throttle.skipping(9_000))
        assertEquals(10_000, throttle.settlesInMs(29_000))
        assertFalse("played 30 s", throttle.skipping(39_000))

        // A track that ended by itself, or a skip after a long listen, starts the count over.
        throttle.onTrackStarted(200_000, skipped = false)
        throttle.onTrackStarted(205_000, skipped = true)
        assertFalse(throttle.skipping(205_000))
        throttle.onTrackStarted(300_000, skipped = true) // 95 s played: not quick
        throttle.onTrackStarted(305_000, skipped = true)
        assertFalse(throttle.skipping(305_000))
    }
}

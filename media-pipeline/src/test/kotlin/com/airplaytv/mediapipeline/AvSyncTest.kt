package com.airplaytv.mediapipeline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AvSyncTest {
    private val sync = AvSync()
    private val second = 1_000_000_000L
    private val now = 500 * second

    @Test fun `video waits exactly as long as the sound does`() {
        // The sound for sender time 10 s is heard 300 ms from now.
        sync.audioHeard(10_000_000, now + 300_000_000, now)
        assertEquals(now + 300_000_000, sync.showAtNs(10_000_000, now))
        assertEquals(now + 340_000_000, sync.showAtNs(10_040_000, now))
    }

    @Test fun `without recent sound, or when late, frames show at once`() {
        assertNull(sync.showAtNs(10_000_000, now))
        sync.audioHeard(10_000_000, now + 300_000_000, now)
        assertNull(sync.showAtNs(9_000_000, now))
        assertNull(sync.showAtNs(12_000_000, now + 2 * second))
    }

    @Test fun `unrelated clocks never freeze the picture`() {
        sync.audioHeard(10_000_000, now, now)
        assertNull(sync.showAtNs(3_000_000_000_000, now))
    }

    @Test fun `small drift is smoothed and a stall is followed at once`() {
        sync.audioHeard(10_000_000, now + 300_000_000, now)
        sync.audioHeard(10_000_000, now + 308_000_000, now)
        assertEquals(now + 301_000_000, sync.showAtNs(10_000_000, now))
        sync.audioHeard(10_000_000, now + 500_000_000, now)
        assertEquals(now + 500_000_000, sync.showAtNs(10_000_000, now))
    }

    @Test fun `NTP fractions convert to microseconds`() {
        assertEquals(5_500_000, ntpToMicros((5L shl 32) or 0x80000000L))
    }
}

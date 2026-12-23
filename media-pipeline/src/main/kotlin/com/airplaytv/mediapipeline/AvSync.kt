package com.airplaytv.mediapipeline

import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs

/**
 * Keeps the picture in step with the sound. Both carry times from the sender's
 * clock; the audio side reports how far behind that clock it is being heard,
 * and video frames are shown the same distance behind. With no sound playing
 * there is nothing to match, so frames are shown at once for the least delay.
 */
@Singleton
class AvSync @Inject constructor() {
    private var offsetUs = 0L // local time minus sender time, at the speaker
    private var reportedAtNs: Long? = null

    /** The sound due at [senderUs] on the sender's clock is heard at [heardAtNs] on ours. */
    @Synchronized
    fun audioHeard(senderUs: Long, heardAtNs: Long, nowNs: Long) {
        val measured = heardAtNs / 1000 - senderUs
        val stale = reportedAtNs?.let { nowNs - it > STALE_NS } ?: true
        // Follow drift gently, but a real change (a stall, a seek) at once.
        offsetUs = if (stale || abs(measured - offsetUs) > SNAP_US) measured else offsetUs + (measured - offsetUs) / 8
        reportedAtNs = nowNs
    }

    /** When to show the frame stamped [senderUs], or null for right away. */
    @Synchronized
    fun showAtNs(senderUs: Long, nowNs: Long): Long? {
        val reported = reportedAtNs ?: return null
        if (nowNs - reported > STALE_NS) return null
        val due = (senderUs + offsetUs) * 1000
        return due.takeIf { it - nowNs in 1..MAX_HOLD_NS }
    }

    @Synchronized
    fun reset() { reportedAtNs = null }

    private companion object {
        const val STALE_NS = 1_500_000_000L
        const val MAX_HOLD_NS = 1_500_000_000L
        const val SNAP_US = 60_000L
    }
}

/** NTP 32.32 fixed point to microseconds. */
internal fun ntpToMicros(ntp: Long): Long =
    (ntp ushr 32) * 1_000_000 + (((ntp and 0xFFFFFFFFL) * 1_000_000) ushr 32)

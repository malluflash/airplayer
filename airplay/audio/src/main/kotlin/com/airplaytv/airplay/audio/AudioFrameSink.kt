package com.airplaytv.airplay.audio

/** Plays one audio stream at a time: the negotiated codec once, then each encoded frame in playing order. */
interface AudioFrameSink {
    fun onFormat(format: AudioFormat)
    fun onFrame(payload: ByteArray, timestamp: Long)

    /** On the sender's clock, the sample with RTP time [rtpTime] is due at [senderUs]. May be called from another thread. */
    fun onClock(rtpTime: Long, senderUs: Long) = Unit

    /** A frame never arrived; play [samples] of silence so that timing holds. */
    fun onFrameLost(samples: Int) = Unit

    /** Drop anything not yet heard (pause or seek). May be called from another thread. */
    fun onFlush() = Unit

    /** Sender volume in dB: 0 is full, -30 is quietest, -144 is mute. May be called from another thread. */
    fun onVolume(decibels: Float) = Unit

    fun onEnd() = Unit
}

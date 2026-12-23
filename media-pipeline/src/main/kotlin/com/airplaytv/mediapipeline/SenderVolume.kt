package com.airplaytv.mediapipeline

import kotlin.math.pow

/** Turns the sender's volume in dB (0 full, -30 quietest, -144 mute) into a 0..1 gain. */
internal fun gainOf(decibels: Float): Float =
    if (decibels <= -144f) 0f else 10f.pow(decibels.coerceAtMost(0f) / 20f)

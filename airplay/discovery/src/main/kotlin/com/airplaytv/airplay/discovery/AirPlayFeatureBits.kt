package com.airplaytv.airplay.discovery

/**
 * Bit positions for the `features` mDNS TXT field, as documented at
 * https://openairplay.github.io/airplay-spec/features.html. Apple has never
 * published this table; only the bits this receiver actually advertises are
 * named here, and the profile is expected to need tuning against real
 * senders during Phase 3/4 pairing and mirroring work.
 */
object AirPlayFeatureBits {
    /** Videos handed over by address, implemented by VideoHandover. */
    const val VIDEO = 0

    /** The same for HTTP Live Streaming. */
    const val VIDEO_HLS = 4

    /** Screen mirroring supported. */
    const val SCREEN_MIRRORING = 7

    /** Audio supported. */
    const val AUDIO = 9

    /** Audio format 2. Must be set for an AirPlay 2 connection to work. */
    const val AUDIO_FORMAT_2 = 19

    /** Audio format 3. Must be set for an AirPlay 2 connection to work. */
    const val AUDIO_FORMAT_3 = 20

    /** Ed25519/X25519 `pair-setup` + `pair-verify`, implemented by LegacyPairingSession. */
    const val SUPPORTS_LEGACY_PAIRING = 27

    /**
     * Implied by [SUPPORTS_SYSTEM_PAIRING], [SUPPORTS_HK_PAIRING_AND_ACCESS_CONTROL]
     * and [SUPPORTS_TRANSIENT_PAIRING], but set explicitly for compatibility.
     */
    const val SUPPORTS_CORE_UTILS_PAIRING_AND_ENCRYPTION = 38

    const val SUPPORTS_SYSTEM_PAIRING = 43

    const val SUPPORTS_HK_PAIRING_AND_ACCESS_CONTROL = 46

    /** Implied by [SUPPORTS_SYSTEM_PAIRING], set explicitly for compatibility. */
    const val SUPPORTS_TRANSIENT_PAIRING = 48

    /**
     * The profile senders expect of a legacy-pairing mirroring receiver
     * (0x5A7FFEF7). iOS does not list a receiver that advertises only
     * mirroring, audio and pairing. Bits 0 and 4 are what make apps hand over
     * a video itself instead of just its sound.
     */
    val DEFAULT_PROFILE: Set<Int> =
        setOf(VIDEO, 1, 2, VIDEO_HLS, 5, 6, SCREEN_MIRRORING) + (AUDIO..22) + setOf(25, SUPPORTS_LEGACY_PAIRING, 28, 30)
}

/**
 * Encodes [bits] as the mDNS `features` value: two 32-bit hex words
 * separated by a comma (low word, then high word), per the format described
 * at https://openairplay.github.io/airplay-spec/service_discovery.html.
 */
internal fun encodeFeatureBits(bits: Set<Int>): String {
    val value = featureBitsAsLong(bits)
    return "0x%X,0x%X".format(value and 0xFFFFFFFFL, (value ushr 32) and 0xFFFFFFFFL)
}

/** The same feature profile as a raw 64-bit value, for bodies (like `GET /info`'s plist) that want it as a number rather than mDNS's hex-pair string. */
fun featureBitsAsLong(bits: Set<Int> = AirPlayFeatureBits.DEFAULT_PROFILE): Long {
    var value = 0L
    for (bit in bits) {
        require(bit in 0..63) { "feature bit $bit out of range" }
        value = value or (1L shl bit)
    }
    return value
}

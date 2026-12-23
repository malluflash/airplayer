package com.airplaytv.airplay.mirror

import java.io.ByteArrayOutputStream

data class AvcConfig(
    val nalLengthSize: Int,
    val spsList: List<ByteArray>,
    val ppsList: List<ByteArray>,
)

private val ANNEX_B_START_CODE = byteArrayOf(0, 0, 0, 1)

/**
 * Parses the ISO/IEC 14496-15 AVCDecoderConfigurationRecord ("avcC") this
 * receiver's `CodecConfig` mirror packets carry, and converts between its
 * length-prefixed NAL framing and the Annex-B framing Android's MediaCodec
 * expects for `video/avc`. See
 * https://openairplay.github.io/airplay-spec/screen_mirroring/stream_packets.html#codec-data
 * for the exact byte layout (version, profile, compatibility, level, NAL
 * length size, SPS/PPS count+length+data).
 */
object AvcCsdExtractor {

    fun parse(avcC: ByteArray): AvcConfig {
        require(avcC.size >= 6) { "avcC too short: ${avcC.size} bytes" }
        val nalLengthSize = (avcC[4].toInt() and 0x03) + 1
        var offset = 5

        val spsCount = avcC[offset].toInt() and 0x1F
        offset += 1
        val spsList = mutableListOf<ByteArray>()
        repeat(spsCount) {
            val length = readUInt16BE(avcC, offset)
            offset += 2
            spsList += avcC.copyOfRange(offset, offset + length)
            offset += length
        }

        val ppsCount = avcC[offset].toInt() and 0xFF
        offset += 1
        val ppsList = mutableListOf<ByteArray>()
        repeat(ppsCount) {
            val length = readUInt16BE(avcC, offset)
            offset += 2
            ppsList += avcC.copyOfRange(offset, offset + length)
            offset += length
        }

        return AvcConfig(nalLengthSize, spsList, ppsList)
    }

    /** SPS followed by PPS, each Annex-B start-code prefixed -- suitable as MediaFormat's csd-0. */
    fun toAnnexB(config: AvcConfig): ByteArray {
        val out = ByteArrayOutputStream()
        for (sps in config.spsList) {
            out.write(ANNEX_B_START_CODE)
            out.write(sps)
        }
        for (pps in config.ppsList) {
            out.write(ANNEX_B_START_CODE)
            out.write(pps)
        }
        return out.toByteArray()
    }

    /**
     * Replaces each NAL unit's [nalLengthSize]-byte big-endian length prefix with an Annex-B start code.
     * Four-byte prefixes are overwritten inside [payload] itself: at 60 frames a second, copies add up.
     */
    fun lengthPrefixedToAnnexB(payload: ByteArray, nalLengthSize: Int): ByteArray {
        if (nalLengthSize == 4) {
            var at = 0
            while (at + 4 <= payload.size) {
                val length = (readUInt16BE(payload, at) shl 16) or readUInt16BE(payload, at + 2)
                if (length <= 0 || length > payload.size - at - 4) break
                ANNEX_B_START_CODE.copyInto(payload, at)
                at += 4 + length
            }
            return if (at == payload.size) payload else payload.copyOf(at)
        }
        val out = ByteArrayOutputStream(payload.size + 16)
        var offset = 0
        while (offset + nalLengthSize <= payload.size) {
            var length = 0
            for (i in 0 until nalLengthSize) {
                length = (length shl 8) or (payload[offset + i].toInt() and 0xFF)
            }
            offset += nalLengthSize
            if (length <= 0 || offset + length > payload.size) break
            out.write(ANNEX_B_START_CODE)
            out.write(payload, offset, length)
            offset += length
        }
        return out.toByteArray()
    }

    private fun readUInt16BE(b: ByteArray, offset: Int): Int =
        ((b[offset].toInt() and 0xFF) shl 8) or (b[offset + 1].toInt() and 0xFF)
}

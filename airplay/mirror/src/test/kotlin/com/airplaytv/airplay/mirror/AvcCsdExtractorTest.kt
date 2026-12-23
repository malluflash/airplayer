package com.airplaytv.airplay.mirror

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class AvcCsdExtractorTest {

    /** The exact "H.264 codec data from iPad" example bytes from the AirPlay screen-mirroring spec. */
    private val realWorldAvcC = hex("0164c028ffe100106764c028ac56200d814fe59b81010101010004 28ee3cb0".replace(" ", ""))

    @Test
    fun `parses the real-world iPad avcC example`() {
        val config = AvcCsdExtractor.parse(realWorldAvcC)

        assertEquals(4, config.nalLengthSize)
        assertEquals(1, config.spsList.size)
        assertEquals(1, config.ppsList.size)
        assertArrayEquals(hex("6764c028ac56200d814fe59b81010101"), config.spsList[0])
        assertArrayEquals(hex("28ee3cb0"), config.ppsList[0])
    }

    @Test
    fun `converts SPS and PPS to Annex-B start-code-prefixed csd`() {
        val config = AvcCsdExtractor.parse(realWorldAvcC)

        val annexB = AvcCsdExtractor.toAnnexB(config)

        val expected = hex("00000001") + hex("6764c028ac56200d814fe59b81010101") +
            hex("00000001") + hex("28ee3cb0")
        assertArrayEquals(expected, annexB)
    }

    @Test
    fun `converts a length-prefixed video payload to Annex-B`() {
        val nal1 = hex("6588840012")
        val nal2 = hex("41e0")
        val lengthPrefixed = uint32be(nal1.size) + nal1 + uint32be(nal2.size) + nal2

        val annexB = AvcCsdExtractor.lengthPrefixedToAnnexB(lengthPrefixed, nalLengthSize = 4)

        val expected = hex("00000001") + nal1 + hex("00000001") + nal2
        assertArrayEquals(expected, annexB)
    }

    private fun uint32be(value: Int): ByteArray =
        byteArrayOf((value ushr 24).toByte(), (value ushr 16).toByte(), (value ushr 8).toByte(), value.toByte())

    private fun hex(s: String): ByteArray =
        ByteArray(s.length / 2) { ((Character.digit(s[it * 2], 16) shl 4) + Character.digit(s[it * 2 + 1], 16)).toByte() }
}

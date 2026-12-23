package com.airplaytv.airplay.audio

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class AlacSpecificConfigTest {

    @Test
    fun `parses a real-world RAOP fmtp line`() {
        val config = AlacSpecificConfig.parse("4096 0 16 40 10 14 2 255 0 0 44100")

        assertEquals(4096, config.frameLength)
        assertEquals(0, config.compatibleVersion)
        assertEquals(16, config.bitDepth)
        assertEquals(40, config.pb)
        assertEquals(10, config.mb)
        assertEquals(14, config.kb)
        assertEquals(2, config.numChannels)
        assertEquals(255, config.maxRun)
        assertEquals(0, config.maxFrameBytes)
        assertEquals(0, config.avgBitRate)
        assertEquals(44100, config.sampleRate)
    }

    @Test
    fun `packs fields into a 24-byte big-endian magic cookie`() {
        val config = AlacSpecificConfig(
            frameLength = 4096,
            compatibleVersion = 0,
            bitDepth = 16,
            pb = 40,
            mb = 10,
            kb = 14,
            numChannels = 2,
            maxRun = 255,
            maxFrameBytes = 0,
            avgBitRate = 256000,
            sampleRate = 44100,
        )

        val cookie = config.toMagicCookie()

        assertEquals(24, cookie.size)
        assertArrayEquals(byteArrayOf(0, 0, 0x10, 0), cookie.copyOfRange(0, 4)) // frameLength = 4096
        assertEquals(0, cookie[4].toInt()) // compatibleVersion
        assertEquals(16, cookie[5].toInt()) // bitDepth
        assertEquals(2, cookie[9].toInt()) // numChannels
        assertArrayEquals(byteArrayOf(0, 0xFF.toByte()), cookie.copyOfRange(10, 12)) // maxRun = 255
        assertArrayEquals(byteArrayOf(0, 3, 0xE8.toByte(), 0), cookie.copyOfRange(16, 20)) // avgBitRate = 256000
        assertArrayEquals(byteArrayOf(0, 0, 0xAC.toByte(), 0x44), cookie.copyOfRange(20, 24)) // sampleRate = 44100
    }

    @Test(expected = IllegalArgumentException::class)
    fun `rejects fmtp lines with the wrong field count`() {
        AlacSpecificConfig.parse("4096 0 16")
    }
}

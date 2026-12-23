package com.airplaytv.airplay.audio

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RtpPacketParserTest {

    @Test
    fun `parses header fields and payload of a well-formed packet`() {
        val payload = byteArrayOf(0x10, 0x20, 0x30)
        val packetBytes = byteArrayOf(
            0x80.toByte(), // version=2, no padding/extension/csrc
            (0x80 or 96).toByte(), // marker=1, payloadType=96
            0x00, 0x2A, // sequence number = 42
            0x00, 0x00, 0x03, 0xE8.toByte(), // timestamp = 1000
            0x00, 0x00, 0x00, 0x01, // ssrc = 1
        ) + payload

        val packet = RtpPacketParser.parse(packetBytes, packetBytes.size)

        assertEquals(96, packet.payloadType)
        assertTrue(packet.marker)
        assertEquals(42, packet.sequenceNumber)
        assertEquals(1000L, packet.timestamp)
        assertEquals(1L, packet.ssrc)
        assertArrayEquals(payload, packet.payload)
    }

    @Test
    fun `clears marker bit from payload type`() {
        val packetBytes = ByteArray(12)
        packetBytes[1] = 96 // marker=0, payloadType=96

        val packet = RtpPacketParser.parse(packetBytes, packetBytes.size)

        assertFalse(packet.marker)
        assertEquals(96, packet.payloadType)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `rejects packets shorter than the fixed header`() {
        RtpPacketParser.parse(ByteArray(8), 8)
    }
}

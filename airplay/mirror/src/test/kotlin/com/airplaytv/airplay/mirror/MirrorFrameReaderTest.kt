package com.airplaytv.airplay.mirror

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream

class MirrorFrameReaderTest {

    @Test
    fun `reads a heartbeat packet with no payload`() {
        val header = ByteArray(128)
        header[4] = 2 // payload type = heartbeat
        header[6] = 0x1e // marker byte the spec shows for heartbeats

        val packet = MirrorFrameReader.readPacket(ByteArrayInputStream(header))

        assertTrue(packet is MirrorPacket.Heartbeat)
    }

    @Test
    fun `reads a codec-config packet and its payload`() {
        val payload = byteArrayOf(0x01, 0x64, 0xc0.toByte(), 0x28)
        val header = ByteArray(128)
        writeUInt32LE(header, 0, payload.size)
        header[4] = 1 // payload type = codec config

        val stream = ByteArrayInputStream(header + payload)
        val packet = MirrorFrameReader.readPacket(stream)

        assertTrue(packet is MirrorPacket.CodecConfig)
        assertEquals(4, (packet as MirrorPacket.CodecConfig).avcC.size)
    }

    @Test
    fun `reads a video NAL packet with its NTP timestamp`() {
        val payload = ByteArray(10) { it.toByte() }
        val header = ByteArray(128)
        writeUInt32LE(header, 0, payload.size)
        header[4] = 0 // payload type = video
        writeUInt64LE(header, 8, 123456789L)

        val packet = MirrorFrameReader.readPacket(ByteArrayInputStream(header + payload))

        assertTrue(packet is MirrorPacket.VideoNal)
        packet as MirrorPacket.VideoNal
        assertEquals(123456789L, packet.presentationTimestamp)
        assertEquals(10, packet.payload.size)
    }

    @Test
    fun `reads consecutive packets from the same stream`() {
        val heartbeatHeader = ByteArray(128).also { it[4] = 2 }
        val stream = ByteArrayInputStream(heartbeatHeader + heartbeatHeader)

        assertTrue(MirrorFrameReader.readPacket(stream) is MirrorPacket.Heartbeat)
        assertTrue(MirrorFrameReader.readPacket(stream) is MirrorPacket.Heartbeat)
        assertNull(MirrorFrameReader.readPacket(stream))
    }

    private fun writeUInt32LE(b: ByteArray, offset: Int, value: Int) {
        b[offset] = (value and 0xFF).toByte()
        b[offset + 1] = ((value ushr 8) and 0xFF).toByte()
        b[offset + 2] = ((value ushr 16) and 0xFF).toByte()
        b[offset + 3] = ((value ushr 24) and 0xFF).toByte()
    }

    private fun writeUInt64LE(b: ByteArray, offset: Int, value: Long) {
        for (i in 0 until 8) {
            b[offset + i] = ((value ushr (8 * i)) and 0xFF).toByte()
        }
    }
}

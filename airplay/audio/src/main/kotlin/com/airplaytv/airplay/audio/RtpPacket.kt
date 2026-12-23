package com.airplaytv.airplay.audio

/** A parsed RTP packet (RFC 3550): 12-byte fixed header plus an optional CSRC list, then payload. */
data class RtpPacket(
    val payloadType: Int,
    val sequenceNumber: Int,
    val timestamp: Long,
    val ssrc: Long,
    val marker: Boolean,
    val payload: ByteArray,
)

object RtpPacketParser {

    fun parse(buffer: ByteArray, length: Int): RtpPacket {
        require(length >= 12) { "RTP packet too short: $length bytes" }
        val versionAndFlags = buffer[0].toInt() and 0xFF
        val csrcCount = versionAndFlags and 0x0F
        val markerAndPayloadType = buffer[1].toInt() and 0xFF
        val marker = (markerAndPayloadType and 0x80) != 0
        val payloadType = markerAndPayloadType and 0x7F
        val sequenceNumber = ((buffer[2].toInt() and 0xFF) shl 8) or (buffer[3].toInt() and 0xFF)
        val timestamp = readUInt32(buffer, 4)
        val ssrc = readUInt32(buffer, 8)
        val headerLength = 12 + csrcCount * 4
        require(length >= headerLength) { "RTP packet shorter than its header: $length < $headerLength" }
        val payload = buffer.copyOfRange(headerLength, length)
        return RtpPacket(payloadType, sequenceNumber, timestamp, ssrc, marker, payload)
    }

    private fun readUInt32(buffer: ByteArray, offset: Int): Long =
        ((buffer[offset].toLong() and 0xFF) shl 24) or
            ((buffer[offset + 1].toLong() and 0xFF) shl 16) or
            ((buffer[offset + 2].toLong() and 0xFF) shl 8) or
            (buffer[offset + 3].toLong() and 0xFF)
}

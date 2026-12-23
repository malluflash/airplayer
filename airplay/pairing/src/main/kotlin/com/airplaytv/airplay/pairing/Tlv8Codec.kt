package com.airplaytv.airplay.pairing

import java.io.ByteArrayOutputStream

/**
 * HAP's Type-Length-Value8 encoding: each entry is `type(1 byte) |
 * length(1 byte, 0-255) | value`. A logical value longer than 255 bytes is
 * split into consecutive same-type entries of 255 bytes each (the last one
 * possibly shorter, including a trailing zero-length entry if the value's
 * length is an exact multiple of 255) -- this matters for HAP's 384-byte SRP
 * public keys, which always need fragmentation.
 */
object Tlv8Codec {

    fun encode(entries: List<Pair<Int, ByteArray>>): ByteArray {
        val out = ByteArrayOutputStream()
        for ((type, value) in entries) {
            if (value.isEmpty()) {
                out.write(type)
                out.write(0)
                continue
            }
            var offset = 0
            while (offset < value.size) {
                val chunkSize = minOf(255, value.size - offset)
                out.write(type)
                out.write(chunkSize)
                out.write(value, offset, chunkSize)
                offset += chunkSize
            }
            // A value that's an exact multiple of 255 needs a trailing zero-length
            // entry so the decoder can tell the fragmented run is complete.
            if (value.size % 255 == 0) {
                out.write(type)
                out.write(0)
            }
        }
        return out.toByteArray()
    }

    /** Decodes a flat TLV8 byte string, re-joining fragmented same-type runs into a single value per type. */
    fun decode(bytes: ByteArray): Map<Int, ByteArray> {
        val chunks = mutableListOf<Pair<Int, ByteArray>>()
        var offset = 0
        while (offset < bytes.size) {
            val type = bytes[offset].toInt() and 0xFF
            val length = bytes[offset + 1].toInt() and 0xFF
            offset += 2
            val value = bytes.copyOfRange(offset, offset + length)
            offset += length
            chunks.add(type to value)
        }

        val result = linkedMapOf<Int, ByteArrayOutputStream>()
        for ((index, chunk) in chunks.withIndex()) {
            val (type, value) = chunk
            val isContinuation = index > 0 && chunks[index - 1].first == type && chunks[index - 1].second.size == 255
            val stream = if (isContinuation) result.getValue(type) else result.getOrPut(type) { ByteArrayOutputStream() }
            stream.write(value)
        }
        return result.mapValues { it.value.toByteArray() }
    }
}

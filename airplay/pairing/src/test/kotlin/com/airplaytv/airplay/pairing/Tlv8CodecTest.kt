package com.airplaytv.airplay.pairing

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.security.SecureRandom

class Tlv8CodecTest {

    @Test
    fun `round trips small unrelated entries`() {
        val encoded = Tlv8Codec.encode(listOf(6 to byteArrayOf(1), 0 to byteArrayOf(0)))
        val decoded = Tlv8Codec.decode(encoded)

        assertEquals(2, decoded.size)
        assertArrayEquals(byteArrayOf(1), decoded.getValue(6))
        assertArrayEquals(byteArrayOf(0), decoded.getValue(0))
    }

    @Test
    fun `fragments and reassembles a value larger than 255 bytes`() {
        val publicKey = ByteArray(384).also(SecureRandom()::nextBytes) // SRP-3072 public key size

        val encoded = Tlv8Codec.encode(listOf(3 to publicKey))
        val decoded = Tlv8Codec.decode(encoded)

        // 384 = 255 + 129, so exactly two chunks and no trailing empty marker needed.
        assertEquals(384 + 4, encoded.size)
        assertArrayEquals(publicKey, decoded.getValue(3))
    }

    @Test
    fun `a value exactly a multiple of 255 gets a trailing zero-length marker`() {
        val value = ByteArray(255) { it.toByte() }

        val encoded = Tlv8Codec.encode(listOf(3 to value))

        // 255-byte chunk (2 + 255) followed by a zero-length marker (2 bytes).
        assertEquals(2 + 255 + 2, encoded.size)
        assertArrayEquals(value, Tlv8Codec.decode(encoded).getValue(3))
    }

    @Test
    fun `entries appear in encoded order`() {
        val encoded = Tlv8Codec.encode(listOf(6 to byteArrayOf(3), 2 to byteArrayOf(0x11, 0x22)))
        assertArrayEquals(byteArrayOf(6, 1, 3, 2, 2, 0x11, 0x22), encoded)
    }
}

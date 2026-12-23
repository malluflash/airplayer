package com.airplaytv.core.crypto

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class HkdfTest {

    @Test
    fun `matches RFC 5869 test case 1 (SHA-256)`() {
        val ikm = hex("0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b")
        val salt = hex("000102030405060708090a0b0c")
        val info = hex("f0f1f2f3f4f5f6f7f8f9")

        val okm = Hkdf.derive("HmacSHA256", hashLen = 32, ikm = ikm, salt = salt, info = info, length = 42)

        assertArrayEquals(
            hex(
                "3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf34007208d5b887185865",
            ),
            okm,
        )
    }

    @Test
    fun `HAP control keys are 32 bytes and differ by direction`() {
        val encryptionKey = ByteArray(64) { it.toByte() }

        val writeKey = HapControlKeys.writeKey(encryptionKey)
        val readKey = HapControlKeys.readKey(encryptionKey)

        assertEquals(32, writeKey.size)
        assertEquals(32, readKey.size)
        assertFalse(writeKey.contentEquals(readKey))
    }

    private fun hex(s: String): ByteArray =
        ByteArray(s.length / 2) { ((Character.digit(s[it * 2], 16) shl 4) + Character.digit(s[it * 2 + 1], 16)).toByte() }
}

package com.airplaytv.core.crypto

import org.bouncycastle.crypto.modes.ChaCha20Poly1305
import org.bouncycastle.crypto.params.AEADParameters
import org.bouncycastle.crypto.params.KeyParameter
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ChaCha20Poly1305Test {

    /**
     * Validates this project's exact usage pattern of Bouncy Castle's
     * ChaCha20Poly1305 (key / tag-size-in-bits / nonce / AAD argument order,
     * and that ciphertext+tag land where expected) against RFC 8439 section
     * 2.8.2's official AEAD_CHACHA20_POLY1305 vector, independent of this
     * project's HAP-specific frame format (which fixes AAD to the 2-byte
     * length prefix -- see [ChaCha20Poly1305FrameTest] for that).
     */
    @Test
    fun `matches the RFC 8439 AEAD_CHACHA20_POLY1305 test vector`() {
        val plaintext = "Ladies and Gentlemen of the class of '99: If I could offer you only one tip for the future, sunscreen would be it."
            .toByteArray(Charsets.US_ASCII)
        val aad = hex("50515253c0c1c2c3c4c5c6c7")
        val key = hex("808182838485868788898a8b8c8d8e8f909192939495969798999a9b9c9d9e9f")
        val nonce = hex("070000004041424344454647")
        val expectedCiphertext = hex(
            "d31a8d34648e60db7b86afbc53ef7ec2a4aded51296e08fea9e2b5a736ee62d" +
                "63dbea45e8ca9671282fafb69da92728b1a71de0a9e060b2905d6a5b67ecd3b36" +
                "92ddbd7f2d778b8c9803aee328091b58fab324e4fad675945585808b4831d7bc" +
                "3ff4def08e4b7a9de576d26586cec64b6116",
        )
        val expectedTag = hex("1ae10b594f09e26a7e902ecbd0600691")

        val cipher = ChaCha20Poly1305()
        cipher.init(true, AEADParameters(KeyParameter(key), 128, nonce, aad))
        val output = ByteArray(cipher.getOutputSize(plaintext.size))
        var written = cipher.processBytes(plaintext, 0, plaintext.size, output, 0)
        written += cipher.doFinal(output, written)

        assertArrayEquals(expectedCiphertext, output.copyOf(expectedCiphertext.size))
        assertArrayEquals(expectedTag, output.copyOfRange(expectedCiphertext.size, written))
    }

    private fun hex(s: String): ByteArray =
        ByteArray(s.length / 2) { ((Character.digit(s[it * 2], 16) shl 4) + Character.digit(s[it * 2 + 1], 16)).toByte() }
}

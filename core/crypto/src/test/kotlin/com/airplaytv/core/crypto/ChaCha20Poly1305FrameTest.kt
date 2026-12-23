package com.airplaytv.core.crypto

import org.bouncycastle.crypto.InvalidCipherTextException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.security.SecureRandom

class ChaCha20Poly1305FrameTest {

    private val key = ByteArray(32).also(SecureRandom()::nextBytes)

    @Test
    fun `round trips a frame through encrypt and decrypt`() {
        val sender = ChaCha20Poly1305Frame(key)
        val receiver = ChaCha20Poly1305Frame(key)
        val plaintext = "OPTIONS * RTSP/1.0\r\nCSeq: 1\r\n\r\n".toByteArray(Charsets.US_ASCII)

        val framed = sender.encrypt(plaintext)
        val length = (framed[0].toInt() and 0xFF) or ((framed[1].toInt() and 0xFF) shl 8)
        val decrypted = receiver.decrypt(length, framed.copyOfRange(2, framed.size))

        assertArrayEquals(plaintext, decrypted)
    }

    @Test
    fun `nonce counter advances so replaying a frame fails`() {
        val sender = ChaCha20Poly1305Frame(key)
        val receiver = ChaCha20Poly1305Frame(key)
        val first = sender.encrypt("first".toByteArray())
        val second = sender.encrypt("second".toByteArray())

        // Correct order succeeds...
        receiver.decrypt(5, first.copyOfRange(2, first.size))
        // ...but replaying an already-consumed frame (nonce reused) must fail.
        assertThrows(InvalidCipherTextException::class.java) {
            receiver.decrypt(5, first.copyOfRange(2, first.size))
        }
        // sanity: forward progress with a fresh receiver still works for "second".
        val freshReceiver = ChaCha20Poly1305Frame(key).also {
            it.decrypt(5, first.copyOfRange(2, first.size))
        }
        assertArrayEquals("second".toByteArray(), freshReceiver.decrypt(6, second.copyOfRange(2, second.size)))
    }

    @Test
    fun `tampered ciphertext fails authentication`() {
        val sender = ChaCha20Poly1305Frame(key)
        val receiver = ChaCha20Poly1305Frame(key)
        val framed = sender.encrypt("hello world".toByteArray())
        val length = (framed[0].toInt() and 0xFF) or ((framed[1].toInt() and 0xFF) shl 8)
        val tampered = framed.copyOfRange(2, framed.size)
        tampered[0] = (tampered[0] + 1).toByte()

        assertThrows(InvalidCipherTextException::class.java) {
            receiver.decrypt(length, tampered)
        }
    }
}

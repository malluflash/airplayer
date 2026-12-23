package com.airplaytv.core.crypto

import org.bouncycastle.crypto.modes.ChaCha20Poly1305
import org.bouncycastle.crypto.params.AEADParameters
import org.bouncycastle.crypto.params.KeyParameter

/**
 * The HAP control-channel encrypted framing: `2-byte little-endian length |
 * ciphertext | 16-byte Poly1305 tag`, ChaCha20-Poly1305 with the length
 * field itself as associated data (matching common independent HAP
 * implementations' framing, since the length field is otherwise
 * unauthenticated). Each direction uses its own key and its own monotonic
 * 64-bit little-endian nonce counter starting at 0, per
 * https://openairplay.github.io/airplay-spec/pairing/hkp.html.
 */
class ChaCha20Poly1305Frame(private val key: ByteArray) {

    private var nonceCounter: Long = 0

    fun encrypt(plaintext: ByteArray): ByteArray {
        require(plaintext.size <= MAX_FRAME_PAYLOAD) { "frame payload too large: ${plaintext.size}" }
        val length = plaintext.size
        val lengthBytes = byteArrayOf((length and 0xFF).toByte(), ((length ushr 8) and 0xFF).toByte())

        val cipher = ChaCha20Poly1305()
        cipher.init(true, AEADParameters(KeyParameter(key), TAG_BITS, nonceFor(nonceCounter), lengthBytes))
        val output = ByteArray(cipher.getOutputSize(plaintext.size))
        var written = cipher.processBytes(plaintext, 0, plaintext.size, output, 0)
        written += cipher.doFinal(output, written)
        nonceCounter++

        return lengthBytes + output.copyOf(written)
    }

    /** Decrypts one frame's `ciphertext | tag` bytes, given the [length] already read from the 2-byte prefix. */
    fun decrypt(length: Int, ciphertextAndTag: ByteArray): ByteArray {
        require(ciphertextAndTag.size == length + TAG_BYTES) { "expected ${length + TAG_BYTES} bytes, got ${ciphertextAndTag.size}" }
        val lengthBytes = byteArrayOf((length and 0xFF).toByte(), ((length ushr 8) and 0xFF).toByte())

        val cipher = ChaCha20Poly1305()
        cipher.init(false, AEADParameters(KeyParameter(key), TAG_BITS, nonceFor(nonceCounter), lengthBytes))
        val output = ByteArray(cipher.getOutputSize(ciphertextAndTag.size))
        var written = cipher.processBytes(ciphertextAndTag, 0, ciphertextAndTag.size, output, 0)
        written += cipher.doFinal(output, written)
        nonceCounter++

        return output.copyOf(written)
    }

    private fun nonceFor(counter: Long): ByteArray {
        val nonce = ByteArray(12)
        for (i in 0 until 8) {
            nonce[4 + i] = ((counter ushr (8 * i)) and 0xFF).toByte()
        }
        return nonce
    }

    companion object {
        private const val TAG_BITS = 128
        private const val TAG_BYTES = 16
        const val MAX_FRAME_PAYLOAD = 0xFFFF
    }
}

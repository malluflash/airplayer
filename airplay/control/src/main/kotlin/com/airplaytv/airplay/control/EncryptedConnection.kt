package com.airplaytv.airplay.control

import com.airplaytv.core.crypto.ChaCha20Poly1305Frame
import com.airplaytv.core.crypto.HapControlKeys
import java.io.InputStream
import java.io.OutputStream

/**
 * Wraps a socket's raw streams with HAP's control-channel encryption once
 * pairing completes. Per the spec's own field names, the client encrypts
 * with "Control-Write-Encryption-Key" (so we decrypt with it) and decrypts
 * with "Control-Read-Encryption-Key" (so we encrypt outgoing responses with
 * it) -- see https://openairplay.github.io/airplay-spec/pairing/hkp.html.
 * Assumes one RTSP message per encrypted frame, true for the small
 * plist/TLV8 control bodies this receiver exchanges.
 */
class EncryptedConnection(
    sharedSecret: ByteArray,
    private val rawInput: InputStream,
    private val rawOutput: OutputStream,
) {
    private val decryptor = ChaCha20Poly1305Frame(HapControlKeys.writeKey(sharedSecret))
    private val encryptor = ChaCha20Poly1305Frame(HapControlKeys.readKey(sharedSecret))

    fun readMessage(): ByteArray? {
        val lengthBytes = rawInput.readExactlyOrNull(2) ?: return null
        val length = (lengthBytes[0].toInt() and 0xFF) or ((lengthBytes[1].toInt() and 0xFF) shl 8)
        val ciphertextAndTag = rawInput.readExactlyOrNull(length + TAG_BYTES) ?: return null
        return decryptor.decrypt(length, ciphertextAndTag)
    }

    fun writeMessage(plaintext: ByteArray) {
        rawOutput.write(encryptor.encrypt(plaintext))
        rawOutput.flush()
    }

    private fun InputStream.readExactlyOrNull(n: Int): ByteArray? {
        val buffer = ByteArray(n)
        var read = 0
        while (read < n) {
            val count = read(buffer, read, n - read)
            if (count == -1) return null
            read += count
        }
        return buffer
    }

    private companion object {
        const val TAG_BYTES = 16
    }
}

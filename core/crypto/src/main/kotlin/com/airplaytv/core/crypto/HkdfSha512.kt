package com.airplaytv.core.crypto

import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** RFC 5869 HKDF (extract-then-expand), parameterized to keep the expand loop testable against RFC 5869's SHA-256 vectors. */
object Hkdf {

    fun deriveSha512(ikm: ByteArray, salt: ByteArray, info: ByteArray, length: Int): ByteArray =
        derive("HmacSHA512", 64, ikm, salt, info, length)

    internal fun derive(macAlgorithm: String, hashLen: Int, ikm: ByteArray, salt: ByteArray, info: ByteArray, length: Int): ByteArray {
        val prk = hmac(macAlgorithm, key = salt, data = ikm)
        val blocksNeeded = (length + hashLen - 1) / hashLen
        val output = ByteArray(blocksNeeded * hashLen)
        var previousBlock = ByteArray(0)
        for (i in 1..blocksNeeded) {
            val block = hmac(macAlgorithm, key = prk, data = previousBlock + info + byteArrayOf(i.toByte()))
            block.copyInto(output, destinationOffset = (i - 1) * hashLen)
            previousBlock = block
        }
        return output.copyOf(length)
    }

    private fun hmac(algorithm: String, key: ByteArray, data: ByteArray): ByteArray {
        val mac = Mac.getInstance(algorithm)
        val effectiveKey = if (key.isEmpty()) ByteArray(mac.macLength) else key
        mac.init(SecretKeySpec(effectiveKey, algorithm))
        return mac.doFinal(data)
    }
}

/** The salt/info string pairs HAP uses to derive the control-channel encryption keys from the pairing's shared secret. */
object HapControlKeys {
    private const val OUTPUT_SIZE = 32

    fun writeKey(encryptionKey: ByteArray): ByteArray = Hkdf.deriveSha512(
        ikm = encryptionKey,
        salt = "Control-Salt".toByteArray(Charsets.UTF_8),
        info = "Control-Write-Encryption-Key".toByteArray(Charsets.UTF_8),
        length = OUTPUT_SIZE,
    )

    fun readKey(encryptionKey: ByteArray): ByteArray = Hkdf.deriveSha512(
        ikm = encryptionKey,
        salt = "Control-Salt".toByteArray(Charsets.UTF_8),
        info = "Control-Read-Encryption-Key".toByteArray(Charsets.UTF_8),
        length = OUTPUT_SIZE,
    )
}

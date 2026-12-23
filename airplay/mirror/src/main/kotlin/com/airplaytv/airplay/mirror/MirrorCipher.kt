package com.airplaytv.airplay.mirror

import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

private fun sha512Prefix(vararg parts: ByteArray): ByteArray =
    MessageDigest.getInstance("SHA-512").run { parts.forEach(::update); digest().copyOf(16) }

/** Binds the unwrapped session key to the secret agreed in pair-verify. */
fun deriveSessionKey(unwrappedKey: ByteArray, pairingSecret: ByteArray): ByteArray =
    sha512Prefix(unwrappedKey, pairingSecret)

/**
 * AES-128-CTR for one video stream. The keystream runs on across packets,
 * including mid-block, so every encrypted payload must pass through in order.
 */
class MirrorCipher(sessionKey: ByteArray, streamConnectionId: Long) {
    private val cipher = Cipher.getInstance("AES/CTR/NoPadding").apply {
        val id = java.lang.Long.toUnsignedString(streamConnectionId)
        init(
            Cipher.DECRYPT_MODE,
            SecretKeySpec(sha512Prefix("AirPlayStreamKey$id".toByteArray(), sessionKey), "AES"),
            IvParameterSpec(sha512Prefix("AirPlayStreamIV$id".toByteArray(), sessionKey)),
        )
    }

    fun decrypt(payload: ByteArray): ByteArray =
        if (payload.isEmpty()) payload else cipher.update(payload) ?: ByteArray(0)
}

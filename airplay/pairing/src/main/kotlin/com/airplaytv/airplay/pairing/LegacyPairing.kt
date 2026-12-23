package com.airplaytv.airplay.pairing

import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters
import org.bouncycastle.crypto.params.X25519PrivateKeyParameters
import org.bouncycastle.crypto.params.X25519PublicKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/** The receiver's long-term Ed25519 identity. Persist [seed]; senders remember the public key. */
class ReceiverKeyPair(val seed: ByteArray) {
    private val privateKey = Ed25519PrivateKeyParameters(seed, 0)
    val publicKey: ByteArray = privateKey.generatePublicKey().encoded

    fun sign(message: ByteArray): ByteArray = Ed25519Signer().run {
        init(true, privateKey)
        update(message, 0, message.size)
        generateSignature()
    }

    companion object {
        fun generate(random: SecureRandom = SecureRandom()) =
            ReceiverKeyPair(ByteArray(32).also(random::nextBytes))
    }
}

class PairingException(message: String) : Exception(message)

/**
 * Per-connection state for PIN-less legacy pairing (feature bit 27):
 * `pair-setup` swaps Ed25519 keys, then the two `pair-verify` steps agree an
 * X25519 secret and prove each side holds its Ed25519 key.
 */
class LegacyPairingSession(
    private val identity: ReceiverKeyPair,
    private val random: SecureRandom = SecureRandom(),
) {
    private class Pending(
        val secret: ByteArray,
        val senderEphemeral: ByteArray,
        val ownEphemeral: ByteArray,
        val senderIdentity: ByteArray,
        val cipher: Cipher,
    )

    private var setupKey: ByteArray? = null
    private var pending: Pending? = null

    /** The X25519 secret, available only after the sender's signature has been verified. */
    var sharedSecret: ByteArray? = null
        private set

    /** Whose signature that was. */
    var verifiedIdentity: ByteArray? = null
        private set

    fun pairSetup(body: ByteArray): ByteArray {
        if (body.size != KEY) throw PairingException("pair-setup body must be $KEY bytes, got ${body.size}")
        setupKey = body.copyOf()
        return identity.publicKey
    }

    fun pairVerify(body: ByteArray): ByteArray {
        if (body.size != 4 + 2 * KEY) throw PairingException("pair-verify body has ${body.size} bytes")
        return if (body[0].toInt() == 1) begin(body) else finish(body)
    }

    private fun begin(body: ByteArray): ByteArray {
        sharedSecret = null
        verifiedIdentity = null
        pending = null
        val senderEphemeral = body.copyOfRange(4, 4 + KEY)
        val senderIdentity = body.copyOfRange(4 + KEY, 4 + 2 * KEY)
        if (setupKey?.contentEquals(senderIdentity) == false) throw PairingException("sender identity changed")

        val own = X25519PrivateKeyParameters(random)
        val ownEphemeral = own.generatePublicKey().encoded
        val secret = ByteArray(KEY)
        try {
            own.generateSecret(X25519PublicKeyParameters(senderEphemeral, 0), secret, 0)
        } catch (e: IllegalStateException) {
            throw PairingException("invalid sender key")
        }
        val cipher = Cipher.getInstance("AES/CTR/NoPadding").apply {
            init(
                Cipher.ENCRYPT_MODE,
                SecretKeySpec(derive("Pair-Verify-AES-Key", secret), "AES"),
                IvParameterSpec(derive("Pair-Verify-AES-IV", secret)),
            )
        }
        val signature = cipher.update(identity.sign(ownEphemeral + senderEphemeral))
        pending = Pending(secret, senderEphemeral, ownEphemeral, senderIdentity, cipher)
        return ownEphemeral + signature
    }

    private fun finish(body: ByteArray): ByteArray {
        val state = pending ?: throw PairingException("pair-verify finished before it began")
        pending = null // one attempt per exchange
        // Same cipher as our reply: the keystream carries on, it does not restart.
        val signature = state.cipher.update(body, 4, 2 * KEY)
        val message = state.senderEphemeral + state.ownEphemeral
        val valid = Ed25519Signer().run {
            init(false, Ed25519PublicKeyParameters(state.senderIdentity, 0))
            update(message, 0, message.size)
            verifySignature(signature)
        }
        if (!valid) throw PairingException("sender signature mismatch")
        verifiedIdentity = state.senderIdentity
        sharedSecret = state.secret
        return ByteArray(0)
    }

    private fun derive(label: String, secret: ByteArray): ByteArray =
        MessageDigest.getInstance("SHA-512").run {
            update(label.toByteArray(Charsets.US_ASCII))
            digest(secret).copyOf(16)
        }

    private companion object { const val KEY = 32 }
}

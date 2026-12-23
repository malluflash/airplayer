package com.airplaytv.airplay.pairing

import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters
import org.bouncycastle.crypto.params.X25519PrivateKeyParameters
import org.bouncycastle.crypto.params.X25519PublicKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

class LegacyPairingTest {
    private val receiver = ReceiverKeyPair.generate()
    private val sender = ReceiverKeyPair.generate()
    private val session = LegacyPairingSession(receiver)

    private fun hash(label: String, s: ByteArray) =
        MessageDigest.getInstance("SHA-512").digest(label.toByteArray() + s).copyOf(16)

    /** Plays the sender up to its final message; returns that message and the sender's secret. */
    private fun senderFinal(): Pair<ByteArray, ByteArray> {
        assertArrayEquals(receiver.publicKey, session.pairSetup(sender.publicKey))
        val eph = X25519PrivateKeyParameters(SecureRandom())
        val pub = eph.generatePublicKey().encoded
        val reply = session.pairVerify(byteArrayOf(1, 0, 0, 0) + pub + sender.publicKey)
        val peer = reply.copyOf(32)
        val secret = ByteArray(32).also { eph.generateSecret(X25519PublicKeyParameters(peer, 0), it, 0) }
        val c = Cipher.getInstance("AES/CTR/NoPadding")
        c.init(1, SecretKeySpec(hash("Pair-Verify-AES-Key", secret), "AES"), IvParameterSpec(hash("Pair-Verify-AES-IV", secret)))
        val sig = c.update(reply, 32, 64)
        val msg = peer + pub
        assertTrue(Ed25519Signer().run {
            init(false, Ed25519PublicKeyParameters(receiver.publicKey, 0)); update(msg, 0, 64); verifySignature(sig)
        })
        return (ByteArray(4) + c.update(sender.sign(pub + peer))) to secret
    }

    @Test fun `both sides agree on the secret`() {
        val (last, secret) = senderFinal()
        assertNull(session.sharedSecret)
        session.pairVerify(last)
        assertArrayEquals(secret, session.sharedSecret)
    }

    @Test fun `tampered signature is rejected and cannot be retried`() {
        val (last, _) = senderFinal()
        val bad = last.copyOf().also { it[20] = (it[20].toInt() xor 1).toByte() }
        assertThrows(PairingException::class.java) { session.pairVerify(bad) }
        assertThrows(PairingException::class.java) { session.pairVerify(last) }
        assertNull(session.sharedSecret)
    }

    @Test fun `out of order and malformed messages are rejected`() {
        assertThrows(PairingException::class.java) { session.pairVerify(ByteArray(68)) }
        assertThrows(PairingException::class.java) { session.pairSetup(ByteArray(31)) }
        assertThrows(PairingException::class.java) { session.pairVerify(ByteArray(0)) }
    }
}

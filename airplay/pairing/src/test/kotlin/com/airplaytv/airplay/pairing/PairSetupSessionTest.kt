package com.airplaytv.airplay.pairing

import com.airplaytv.core.crypto.Srp6aServer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigInteger
import java.security.MessageDigest
import java.security.SecureRandom

class PairSetupSessionTest {

    @Test
    fun `a client with the correct PIN completes M1 through M4 with a matching session key`() {
        val session = PairSetupSession(pin = "3939")

        val m1 = Tlv8Codec.encode(listOf(0x06 to byteArrayOf(1), 0x00 to byteArrayOf(0)))
        val m2 = session.handle(m1) as PairSetupResult.Continue
        val m2Tlv = Tlv8Codec.decode(m2.responseTlv)
        assertArrayEquals(byteArrayOf(2), m2Tlv.getValue(0x06))

        val client = FakeIosClient(
            password = "3939",
            salt = m2Tlv.getValue(0x02),
            serverPublicB = BigInteger(1, m2Tlv.getValue(0x03)),
        )
        val m3 = Tlv8Codec.encode(
            listOf(
                0x06 to byteArrayOf(3),
                0x03 to Srp6aServer.unsignedBytes(client.publicA, Srp6aServer.N_BYTE_LENGTH),
                0x04 to client.proof(),
            ),
        )

        val result = session.handle(m3)
        assertTrue(result is PairSetupResult.Complete)
        result as PairSetupResult.Complete

        val m4Tlv = Tlv8Codec.decode(result.responseTlv)
        assertArrayEquals(byteArrayOf(4), m4Tlv.getValue(0x06))
        assertArrayEquals(client.expectedServerProof(), m4Tlv.getValue(0x04))
        assertArrayEquals(client.sessionKey(), result.sharedSecret)
    }

    @Test
    fun `a client with the wrong PIN is rejected with an authentication error`() {
        val session = PairSetupSession(pin = "3939")

        val m2 = session.handle(Tlv8Codec.encode(listOf(0x06 to byteArrayOf(1)))) as PairSetupResult.Continue
        val m2Tlv = Tlv8Codec.decode(m2.responseTlv)

        val client = FakeIosClient(
            password = "0000",
            salt = m2Tlv.getValue(0x02),
            serverPublicB = BigInteger(1, m2Tlv.getValue(0x03)),
        )
        val m3 = Tlv8Codec.encode(
            listOf(
                0x06 to byteArrayOf(3),
                0x03 to Srp6aServer.unsignedBytes(client.publicA, Srp6aServer.N_BYTE_LENGTH),
                0x04 to client.proof(),
            ),
        )

        val result = session.handle(m3)
        assertTrue(result is PairSetupResult.Failed)
        val errorTlv = Tlv8Codec.decode((result as PairSetupResult.Failed).responseTlv)
        assertArrayEquals(byteArrayOf(2), errorTlv.getValue(0x07)) // kTLVError_Authentication
    }
}

/** Independently mirrors the client side of SRP-6a to exercise [PairSetupSession] as a real iOS sender would. */
private class FakeIosClient(password: String, private val salt: ByteArray, private val serverPublicB: BigInteger) {
    private val username = "Pair-Setup"
    private val n = Srp6aServer.N
    private val g = Srp6aServer.G
    private val privateA = BigInteger(256, SecureRandom())
    val publicA: BigInteger = g.modPow(privateA, n)

    private val x: BigInteger by lazy {
        val inner = sha512(username.toByteArray(Charsets.UTF_8) + ":".toByteArray() + password.toByteArray(Charsets.UTF_8))
        BigInteger(1, sha512(salt + inner))
    }

    private val k: BigInteger by lazy {
        BigInteger(1, sha512(Srp6aServer.unsignedBytes(n, 384) + Srp6aServer.unsignedBytes(g, 384)))
    }

    private val u: BigInteger by lazy {
        BigInteger(1, sha512(Srp6aServer.unsignedBytes(publicA, 384) + Srp6aServer.unsignedBytes(serverPublicB, 384)))
    }

    private val sharedSecret: BigInteger by lazy {
        val base = serverPublicB.subtract(k.multiply(g.modPow(x, n))).mod(n)
        base.modPow(privateA.add(u.multiply(x)), n)
    }

    fun sessionKey(): ByteArray = sha512(Srp6aServer.unsignedBytes(sharedSecret))

    fun proof(): ByteArray {
        val hn = sha512(Srp6aServer.unsignedBytes(n, 384))
        val hg = sha512(Srp6aServer.unsignedBytes(g, 384))
        val xored = ByteArray(hn.size) { ((hn[it].toInt() xor hg[it].toInt()) and 0xFF).toByte() }
        val hi = sha512(username.toByteArray(Charsets.UTF_8))
        return sha512(
            xored + hi + salt + Srp6aServer.unsignedBytes(publicA, 384) +
                Srp6aServer.unsignedBytes(serverPublicB, 384) + sessionKey(),
        )
    }

    fun expectedServerProof(): ByteArray = sha512(Srp6aServer.unsignedBytes(publicA, 384) + proof() + sessionKey())

    private fun sha512(vararg parts: ByteArray): ByteArray {
        val digest = MessageDigest.getInstance("SHA-512")
        for (part in parts) digest.update(part)
        return digest.digest()
    }
}

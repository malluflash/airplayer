package com.airplaytv.core.crypto

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.math.BigInteger
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * There's no official SRP-6a/SHA-512/3072-bit test vector to check against
 * (RFC 5054's Appendix B vector uses SHA-1/1024-bit for TLS). The algorithm
 * structure was instead validated externally against that official vector
 * before being parameterized here (see Srp6aServer's kdoc); these tests
 * simulate a correct SRP client in Kotlin to prove the server's math is
 * self-consistent and actually rejects a wrong password.
 */
class Srp6aServerTest {

    private val username = "Pair-Setup"

    @Test
    fun `client with the correct password completes the handshake`() {
        val server = Srp6aServer(username, "3939")
        val client = FakeSrpClient(username, "3939", server.salt, server.publicB)

        val result = server.verify(client.publicA, client.proof())

        assertArrayEquals(client.expectedServerProof(result.sessionKey), result.serverProof)
        assertArrayEquals(client.sessionKey(), result.sessionKey)
    }

    @Test
    fun `client with the wrong password is rejected`() {
        val server = Srp6aServer(username, "3939")
        val client = FakeSrpClient(username, "0000", server.salt, server.publicB)

        assertThrows(SrpAuthenticationException::class.java) {
            server.verify(client.publicA, client.proof())
        }
    }

    @Test
    fun `each server instance uses a fresh random salt`() {
        val a = Srp6aServer(username, "3939")
        val b = Srp6aServer(username, "3939")
        assert(!a.salt.contentEquals(b.salt))
    }
}

/** Mirrors the client side of SRP-6a using the same 3072-bit/SHA-512 parameters, to exercise [Srp6aServer] end to end. */
private class FakeSrpClient(
    private val username: String,
    password: String,
    private val salt: ByteArray,
    private val serverPublicB: BigInteger,
) {
    private val N = Srp6aServer.N
    private val G = Srp6aServer.G
    private val random = SecureRandom()
    private val x = Srp6aServer.computeX(salt, username, password)
    private val privateA = BigInteger(256, random)
    val publicA: BigInteger = G.modPow(privateA, N)

    private val k: BigInteger by lazy {
        BigInteger(1, sha512(Srp6aServer.unsignedBytes(N, 384) + Srp6aServer.unsignedBytes(G, 384)))
    }

    private val u: BigInteger by lazy {
        BigInteger(1, sha512(Srp6aServer.unsignedBytes(publicA, 384) + Srp6aServer.unsignedBytes(serverPublicB, 384)))
    }

    private val sharedSecret: BigInteger by lazy {
        val base = serverPublicB.subtract(k.multiply(G.modPow(x, N))).mod(N)
        base.modPow(privateA.add(u.multiply(x)), N)
    }

    fun sessionKey(): ByteArray = sha512(Srp6aServer.unsignedBytes(sharedSecret))

    fun proof(): ByteArray = Srp6aServer.clientEvidence(username, salt, publicA, serverPublicB, sessionKey())

    fun expectedServerProof(sessionKey: ByteArray): ByteArray =
        Srp6aServer.serverEvidence(publicA, proof(), sessionKey)

    private fun sha512(vararg parts: ByteArray): ByteArray {
        val digest = MessageDigest.getInstance("SHA-512")
        for (part in parts) digest.update(part)
        return digest.digest()
    }
}

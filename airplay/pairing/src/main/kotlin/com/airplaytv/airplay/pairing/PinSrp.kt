package com.airplaytv.airplay.pairing

import org.bouncycastle.crypto.agreement.srp.SRP6StandardGroups
import java.math.BigInteger
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * The receiver's side of SRP-6a as senders use it for on-screen PINs: SHA-1,
 * the 2048-bit group of RFC 5054, and Apple's own session key made of two
 * hashes. Checked against an independent implementation, see PinPairingTest.
 */
internal class PinSrp(
    private val user: String,
    pin: String,
    val salt: ByteArray,
    private val secret: BigInteger,
) {
    private val verifier = G.modPow(number(sha1(salt, sha1("$user:$pin".toByteArray()))), N)
    private val b = number(sha1(padded(N), padded(G))).multiply(verifier).add(G.modPow(secret, N)).mod(N)
    val publicKey: ByteArray = bytes(b)

    class Agreed(val proof: ByteArray, val key: ByteArray)

    /** Null if the sender does not know the PIN. */
    fun verify(senderPublic: ByteArray, senderProof: ByteArray): Agreed? {
        val a = number(senderPublic)
        if (senderPublic.size > SIZE || a.mod(N).signum() == 0 || senderProof.size < HASH) return null
        val u = number(sha1(padded(a), padded(b)))
        val shared = bytes(a.multiply(verifier.modPow(u, N)).modPow(secret, N))
        val key = sha1(shared, byteArrayOf(0, 0, 0, 0)) + sha1(shared, byteArrayOf(0, 0, 0, 1))
        val group = sha1(bytes(N)).zip(sha1(bytes(G))) { x, y -> (x.toInt() xor y.toInt()).toByte() }.toByteArray()
        val expected = sha1(group, sha1(user.toByteArray()), salt, bytes(a), publicKey, key)
        if (!MessageDigest.isEqual(expected, senderProof.copyOf(HASH))) return null
        return Agreed(sha1(bytes(a), expected, key), key)
    }

    companion object {
        private val N = SRP6StandardGroups.rfc5054_2048.n
        private val G = SRP6StandardGroups.rfc5054_2048.g
        private const val SIZE = 256
        private const val HASH = 20

        fun create(user: String, pin: String, random: SecureRandom): PinSrp {
            // As a number the salt would lose a leading zero, which the two sides may treat differently.
            val salt = ByteArray(16).also(random::nextBytes).also { if (it[0].toInt() == 0) it[0] = 1 }
            return PinSrp(user, pin, salt, BigInteger(256, random))
        }

        private fun number(bytes: ByteArray) = BigInteger(1, bytes)
        private fun bytes(n: BigInteger): ByteArray = n.toByteArray().let { if (it.size > 1 && it[0].toInt() == 0) it.copyOfRange(1, it.size) else it }
        private fun padded(n: BigInteger): ByteArray = bytes(n).let { ByteArray(SIZE - it.size) + it }
        private fun sha1(vararg parts: ByteArray): ByteArray =
            MessageDigest.getInstance("SHA-1").run { parts.forEach(::update); digest() }
    }
}

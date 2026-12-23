package com.airplaytv.core.crypto

import java.math.BigInteger
import java.security.MessageDigest
import java.security.SecureRandom

/** Thrown when a client's SRP proof doesn't match what this server computed. */
class SrpAuthenticationException(message: String) : Exception(message)

data class SrpVerifyResult(val serverProof: ByteArray, val sessionKey: ByteArray)

/**
 * SRP-6a acting as the server side of the exchange, using the RFC 5054
 * 3072-bit group and SHA-512 -- the parameters HAP transient pair-setup uses
 * with the fixed PIN "3939" (see
 * https://openairplay.github.io/airplay-spec/pairing/hkp.html). The
 * algorithm structure (x, v, k, u, B, S derivations) was validated against
 * RFC 5054 Appendix B's official 1024-bit/SHA-1 test vector before being
 * parameterized here with SHA-512/3072-bit; client/server evidence (proof)
 * follows the standard SRP-6a scheme from Tom Wu's SRP papers, not RFC
 * 5054's TLS-specific interleaved-hash variant.
 */
class Srp6aServer(
    private val username: String,
    password: String,
    random: SecureRandom = SecureRandom(),
) {
    val salt: ByteArray = ByteArray(16).also(random::nextBytes)

    private val verifier: BigInteger = G.modPow(computeX(salt, username, password), N)
    private val privateB: BigInteger = BigInteger(256, random)

    /** B = (k*v + g^b) mod N -- sent to the client alongside [salt]. */
    val publicB: BigInteger = K_MULTIPLIER.multiply(verifier).add(G.modPow(privateB, N)).mod(N)

    /** Validates the client's public key and proof, returning this server's proof and the session key K = H(S). */
    fun verify(clientPublicA: BigInteger, clientProof: ByteArray): SrpVerifyResult {
        require(clientPublicA.mod(N) != BigInteger.ZERO) { "invalid client public key A" }
        val u = hashToBigInteger(unsignedBytes(clientPublicA, N_BYTE_LENGTH) + unsignedBytes(publicB, N_BYTE_LENGTH))
        require(u != BigInteger.ZERO) { "invalid u derived from A and B" }

        // S = (A * v^u) ^ b mod N
        val sharedSecret = clientPublicA.multiply(verifier.modPow(u, N)).modPow(privateB, N)
        val sessionKey = sha512(unsignedBytes(sharedSecret))

        val expectedProof = clientEvidence(username, salt, clientPublicA, publicB, sessionKey)
        if (!expectedProof.contentEquals(clientProof)) {
            throw SrpAuthenticationException("SRP client proof mismatch")
        }

        val serverProof = serverEvidence(clientPublicA, clientProof, sessionKey)
        return SrpVerifyResult(serverProof, sessionKey)
    }

    companion object {
        // RFC 5054 3072-bit group.
        val N: BigInteger = BigInteger(
            "FFFFFFFFFFFFFFFFC90FDAA22168C234C4C6628B80DC1CD129024E088A67CC74020BBEA63B139B2" +
                "2514A08798E3404DDEF9519B3CD3A431B302B0A6DF25F14374FE1356D6D51C245E485B576625E7E" +
                "C6F44C42E9A637ED6B0BFF5CB6F406B7EDEE386BFB5A899FA5AE9F24117C4B1FE649286651ECE45B" +
                "3DC2007CB8A163BF0598DA48361C55D39A69163FA8FD24CF5F83655D23DCA3AD961C62F356208552" +
                "BB9ED529077096966D670C354E4ABC9804F1746C08CA18217C32905E462E36CE3BE39E772C180E86" +
                "039B2783A2EC07A28FB5C55DF06F4C52C9DE2BCBF6955817183995497CEA956AE515D2261898FA05" +
                "1015728E5A8AAAC42DAD33170D04507A33A85521ABDF1CBA64ECFB850458DBEF0A8AEA71575D060C" +
                "7DB3970F85A6E1E4C7ABF5AE8CDB0933D71E8C94E04A25619DCEE3D2261AD2EE6BF12FFA06D98A08" +
                "64D87602733EC86A64521F2B18177B200CBBE117577A615D6C770988C0BAD946E208E24FA074E5A" +
                "B3143DB5BFCE0FD108E4B82D120A93AD2CAFFFFFFFFFFFFFFFF",
            16,
        )
        val G: BigInteger = BigInteger.valueOf(5)
        const val N_BYTE_LENGTH = 384 // 3072 bits

        private val K_MULTIPLIER: BigInteger by lazy {
            hashToBigInteger(unsignedBytes(N, N_BYTE_LENGTH) + unsignedBytes(G, N_BYTE_LENGTH))
        }

        internal fun computeX(salt: ByteArray, username: String, password: String): BigInteger {
            val innerHash = sha512("$username:$password".toByteArray(Charsets.UTF_8))
            return hashToBigInteger(salt + innerHash)
        }

        /** M1 = H(H(N) xor H(g) | H(I) | s | A | B | K). */
        internal fun clientEvidence(
            username: String,
            salt: ByteArray,
            clientPublicA: BigInteger,
            serverPublicB: BigInteger,
            sessionKey: ByteArray,
        ): ByteArray {
            val hn = sha512(unsignedBytes(N, N_BYTE_LENGTH))
            val hg = sha512(unsignedBytes(G, N_BYTE_LENGTH))
            val xored = ByteArray(hn.size) { ((hn[it].toInt() xor hg[it].toInt()) and 0xFF).toByte() }
            val hi = sha512(username.toByteArray(Charsets.UTF_8))
            return sha512(
                xored + hi + salt + unsignedBytes(clientPublicA, N_BYTE_LENGTH) +
                    unsignedBytes(serverPublicB, N_BYTE_LENGTH) + sessionKey,
            )
        }

        /** M2 = H(A | M1 | K). */
        internal fun serverEvidence(clientPublicA: BigInteger, clientProof: ByteArray, sessionKey: ByteArray): ByteArray =
            sha512(unsignedBytes(clientPublicA, N_BYTE_LENGTH) + clientProof + sessionKey)

        private fun hashToBigInteger(bytes: ByteArray): BigInteger = BigInteger(1, sha512(bytes))

        internal fun sha512(vararg parts: ByteArray): ByteArray {
            val digest = MessageDigest.getInstance("SHA-512")
            for (part in parts) digest.update(part)
            return digest.digest()
        }

        /** Big-endian unsigned bytes of [value], stripped of BigInteger's sign byte and left-padded to [length] (if given). */
        fun unsignedBytes(value: BigInteger, length: Int = 0): ByteArray {
            var bytes = value.toByteArray()
            if (bytes.size > 1 && bytes[0] == 0.toByte()) {
                bytes = bytes.copyOfRange(1, bytes.size)
            }
            if (length > 0 && bytes.size < length) {
                val padded = ByteArray(length)
                System.arraycopy(bytes, 0, padded, length - bytes.size, bytes.size)
                bytes = padded
            }
            return bytes
        }
    }
}

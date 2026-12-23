package com.airplaytv.airplay.pairing

import com.airplaytv.core.plist.PlistCodec
import java.math.BigInteger
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import javax.crypto.spec.IvParameterSpec
import org.bouncycastle.crypto.agreement.srp.SRP6StandardGroups
import org.bouncycastle.crypto.params.X25519PrivateKeyParameters
import org.bouncycastle.crypto.params.X25519PublicKeyParameters

/** The phone's side of pairing, written separately from the code it tests. */
class PinSender(private val user: String) {
    private val n = SRP6StandardGroups.rfc5054_2048.n
    private val g = BigInteger.TWO
    private fun num(b: ByteArray) = BigInteger(1, b)
    private fun raw(v: BigInteger) = v.toByteArray().dropWhile { it.toInt() == 0 }.toByteArray()
    private fun pad(v: BigInteger) = raw(v).let { ByteArray(256 - it.size) + it }
    private fun hash(alg: String, vararg p: ByteArray) = MessageDigest.getInstance(alg).run { p.forEach(::update); digest() }
    private fun h(vararg p: ByteArray) = hash("SHA-1", *p)

    /** `pair-verify`; false if the receiver does not know this sender. */
    fun verify(exchange: (ByteArray) -> ByteArray, own: ReceiverKeyPair): Boolean {
        val ephemeral = X25519PrivateKeyParameters(SecureRandom())
        val public = ephemeral.generatePublicKey().encoded
        val reply = exchange(byteArrayOf(1, 0, 0, 0) + public + own.publicKey)
        if (reply.isEmpty()) return false
        val peer = reply.copyOf(32)
        val secret = ByteArray(32).also { ephemeral.generateSecret(X25519PublicKeyParameters(peer, 0), it, 0) }
        fun derived(label: String) = hash("SHA-512", label.toByteArray(), secret).copyOf(16)
        val cipher = Cipher.getInstance("AES/CTR/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(derived("Pair-Verify-AES-Key"), "AES"), IvParameterSpec(derived("Pair-Verify-AES-IV")))
        cipher.update(reply, 32, 64)
        exchange(ByteArray(4) + cipher.update(own.sign(public + peer)))
        return true
    }

    /** Returns the receiver's key. [exchange] throws if refused. */
    fun pair(exchange: (ByteArray) -> ByteArray, pin: String, ownKey: ByteArray): ByteArray {
        fun ask(vararg f: Pair<String, Any>) = PlistCodec.decode(exchange(PlistCodec.encodeBinary(mapOf(*f))))
        val first = ask("method" to "pin", "user" to user)
        val salt = first["salt"] as ByteArray
        val b = num(first["pk"] as ByteArray)
        val a = BigInteger(256, SecureRandom())
        val pub = g.modPow(a, n)
        val x = num(h(salt, h("$user:$pin".toByteArray())))
        val k = num(h(pad(n), pad(g)))
        val u = num(h(pad(pub), pad(b)))
        val s = raw(b.subtract(k.multiply(g.modPow(x, n))).mod(n).modPow(a.add(u.multiply(x)), n))
        val key = h(s, ByteArray(4)) + h(s, byteArrayOf(0, 0, 0, 1))
        val hn = h(raw(n)); val hg = h(raw(g))
        val proof = h(ByteArray(20) { (hn[it].toInt() xor hg[it].toInt()).toByte() }, h(user.toByteArray()), salt, raw(pub), raw(b), key)
        val second = ask("pk" to raw(pub), "proof" to proof)
        check((second["proof"] as ByteArray).contentEquals(h(raw(pub), proof, key))) { "receiver does not know the PIN" }

        val aes = SecretKeySpec(hash("SHA-512", "Pair-Setup-AES-Key".toByteArray(), key).copyOf(16), "AES")
        val iv = hash("SHA-512", "Pair-Setup-AES-IV".toByteArray(), key).copyOf(16)
        fun gcm(mode: Int, input: ByteArray): ByteArray {
            iv[15]++
            return Cipher.getInstance("AES/GCM/NoPadding").run { init(mode, aes, GCMParameterSpec(128, iv)); doFinal(input) }
        }
        val sealed = gcm(Cipher.ENCRYPT_MODE, ownKey)
        val third = ask("epk" to sealed.copyOf(32), "authTag" to sealed.copyOfRange(32, 48))
        return gcm(Cipher.DECRYPT_MODE, (third["epk"] as ByteArray) + (third["authTag"] as ByteArray))
    }
}

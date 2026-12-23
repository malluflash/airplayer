package com.airplaytv.airplay.pairing

import com.airplaytv.core.plist.PlistCodec
import org.bouncycastle.crypto.InvalidCipherTextException
import org.bouncycastle.crypto.engines.AESEngine
import org.bouncycastle.crypto.modes.GCMBlockCipher
import org.bouncycastle.crypto.params.AEADParameters
import org.bouncycastle.crypto.params.KeyParameter
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * One connection's `pair-setup-pin`, three requests long: the sender names
 * itself, proves it knows the PIN, then swaps long-term keys under the secret
 * that the proof produced. From then on it is trusted and uses `pair-verify`.
 */
class PinSetupSession(
    private val identity: ReceiverKeyPair,
    private val gate: PinGate,
    private val random: SecureRandom = SecureRandom(),
) {
    private var pin: String? = null
    private var srp: PinSrp? = null
    private var key: ByteArray? = null

    fun handle(body: ByteArray): ByteArray {
        val request = runCatching { PlistCodec.decode(body) }.getOrNull() ?: refuse("not a property list")
        val reply = when {
            request["method"] == "pin" -> begin(request["user"] as? String ?: refuse("no user"))
            "proof" in request -> prove(request.data("pk"), request.data("proof"))
            "epk" in request -> swapKeys(request.data("epk"), request.data("authTag"))
            else -> refuse("unknown step")
        }
        return PlistCodec.encodeBinary(reply)
    }

    private fun begin(user: String): Map<String, Any> {
        key = null
        if (user.length > MAX_USER) refuse("user name too long")
        val pin = gate.current() ?: refuse("no PIN is being shown")
        val srp = PinSrp.create(user, pin, random)
        this.pin = pin
        this.srp = srp
        return mapOf("pk" to srp.publicKey, "salt" to srp.salt)
    }

    private fun prove(senderPublic: ByteArray, proof: ByteArray): Map<String, Any> {
        val srp = srp ?: refuse("proof before start")
        this.srp = null // one guess per start
        if (!gate.use(pin!!)) refuse("the PIN is no longer valid")
        val agreed = srp.verify(senderPublic, proof)
        if (agreed == null) {
            gate.wrong()
            refuse("wrong PIN")
        }
        key = agreed.key
        return mapOf("proof" to agreed.proof)
    }

    private fun swapKeys(sealedKey: ByteArray, tag: ByteArray): Map<String, Any> {
        val secret = key ?: refuse("keys before proof")
        key = null
        val aesKey = derive("Pair-Setup-AES-Key", secret)
        val iv = derive("Pair-Setup-AES-IV", secret).also { it[15]++ }
        if (sealedKey.size != KEY || tag.size != TAG) refuse("bad key size")
        val senderKey = try {
            gcm(false, aesKey, iv, sealedKey + tag)
        } catch (_: InvalidCipherTextException) {
            refuse("key does not match the proof")
        }
        gate.accept(senderKey)
        iv[15]++
        val sealed = gcm(true, aesKey, iv, identity.publicKey)
        return mapOf("epk" to sealed.copyOf(KEY), "authTag" to sealed.copyOfRange(KEY, KEY + TAG))
    }

    private fun derive(label: String, secret: ByteArray): ByteArray =
        MessageDigest.getInstance("SHA-512").run { update(label.toByteArray()); digest(secret).copyOf(16) }

    /** BouncyCastle rather than javax.crypto: Android's own GCM may insist on 12-byte IVs, and this one has 16. */
    private fun gcm(seal: Boolean, key: ByteArray, iv: ByteArray, input: ByteArray): ByteArray {
        val cipher = GCMBlockCipher.newInstance(AESEngine.newInstance())
        cipher.init(seal, AEADParameters(KeyParameter(key), TAG * 8, iv))
        val output = ByteArray(cipher.getOutputSize(input.size))
        val done = cipher.processBytes(input, 0, input.size, output, 0)
        cipher.doFinal(output, done)
        return output
    }

    private fun Map<String, Any>.data(name: String): ByteArray = this[name] as? ByteArray ?: refuse("$name missing")
    private fun refuse(why: String): Nothing = throw PairingException(why)

    private companion object {
        const val KEY = 32
        const val TAG = 16
        const val MAX_USER = 64
    }
}

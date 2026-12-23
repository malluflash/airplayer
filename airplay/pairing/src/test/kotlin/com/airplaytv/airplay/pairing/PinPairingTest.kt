package com.airplaytv.airplay.pairing

import com.airplaytv.core.plist.PlistCodec
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigInteger
import java.util.Properties

class PinPairingTest {
    private class Memory : TrustedSenders {
        val keys = mutableSetOf<List<Byte>>()
        override fun isTrusted(key: ByteArray) = key.toList() in keys
        override fun trust(key: ByteArray) { keys += key.toList() }
    }

    private val memory = Memory()
    private var shown: String? = null
    private var now = 0L
    private val gate = PinGate(memory, { shown = it }, nowMs = { now })
    private val receiver = ReceiverKeyPair.generate()
    private val senderKey = ReceiverKeyPair.generate().publicKey
    private fun session() = PinSetupSession(receiver, gate)

    @Test fun `the arithmetic matches an independent implementation`() {
        val v = Properties().apply { load(PinPairingTest::class.java.getResourceAsStream("/pin-srp-vector.properties")) }
        fun hex(name: String) = v.getProperty(name).chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val salt = ByteArray(16) { (it + 1).toByte() }
        val secret = BigInteger(1, ByteArray(32) { (it + 33).toByte() })
        val srp = PinSrp("AA:BB:CC:DD:EE:FF", "0427", salt, secret)
        assertArrayEquals(hex("B"), srp.publicKey)
        val agreed = srp.verify(hex("A"), hex("M"))!!
        assertArrayEquals(hex("K"), agreed.key)
        assertArrayEquals(hex("M2"), agreed.proof)
        assertNotNull(srp.verify(hex("A"), hex("M") + ByteArray(44))) // some senders pad the proof
        assertNull(PinSrp("AA:BB:CC:DD:EE:FF", "0428", salt, secret).verify(hex("A"), hex("M")))
        assertNull(srp.verify(ByteArray(256), hex("M")))
    }

    @Test fun `the right code makes the sender trusted and swaps keys`() {
        gate.open()
        val received = PinSender("phone").pair(session()::handle, shown!!, senderKey)
        assertArrayEquals(receiver.publicKey, received)
        assertTrue(memory.isTrusted(senderKey))
        assertNull(shown)
    }

    private fun tryPin(pin: String) = PinSender("phone").pair(session()::handle, pin, senderKey)
    private fun otherThan(pin: String) = if (pin == "0000") "1111" else "0000"

    @Test fun `a code allows three wrong tries, even across connections`() {
        gate.open()
        val code = shown!!
        repeat(3) { assertThrows(PairingException::class.java) { tryPin(otherThan(code)) } }
        assertNull(shown)
        assertThrows(PairingException::class.java) { tryPin(code) }
        assertTrue(memory.keys.isEmpty())
    }

    @Test fun `ten wrong tries close the gate for a while`() {
        repeat(10) { assertTrue(gate.open()); assertThrows(PairingException::class.java) { tryPin(otherThan(shown!!)) } }
        assertFalse(gate.open())
        now += PinGate.CLOSED_MS
        assertTrue(gate.open())
        tryPin(shown!!)
        assertTrue(memory.isTrusted(senderKey))
    }

    @Test fun `asking again keeps the code, and codes expire`() {
        gate.open()
        val code = shown!!
        gate.open()
        assertEquals(code, shown)
        now += PinGate.LIFETIME_MS
        assertThrows(PairingException::class.java) { tryPin(code) }
        assertNull(shown)
    }

    @Test fun `steps cannot be skipped`() {
        gate.open()
        val zeros = ByteArray(32)
        val proof = PlistCodec.encodeBinary(mapOf("pk" to zeros, "proof" to zeros))
        val keys = PlistCodec.encodeBinary(mapOf("epk" to zeros, "authTag" to ByteArray(16)))
        for (body in listOf(proof, keys, ByteArray(0), ByteArray(40))) {
            assertThrows(PairingException::class.java) { session().handle(body) }
        }
        val started = session().also { it.handle(PlistCodec.encodeBinary(mapOf("method" to "pin", "user" to "x"))) }
        assertThrows(PairingException::class.java) { started.handle(keys) }
        assertTrue(memory.keys.isEmpty())
    }
}

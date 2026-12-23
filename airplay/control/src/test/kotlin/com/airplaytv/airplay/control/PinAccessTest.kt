package com.airplaytv.airplay.control

import com.airplaytv.airplay.pairing.PinGate
import com.airplaytv.airplay.pairing.PinSender
import com.airplaytv.airplay.pairing.ReceiverKeyPair
import com.airplaytv.airplay.pairing.TrustedSenders
import com.airplaytv.core.plist.PlistCodec
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.DataInputStream
import java.net.Socket
import java.util.concurrent.atomic.AtomicInteger

/** A receiver with a PIN, seen from the network. */
class PinAccessTest {
    private val trusted = mutableSetOf<List<Byte>>()
    private val senders = object : TrustedSenders {
        override fun isTrusted(key: ByteArray) = synchronized(trusted) { key.toList() in trusted }
        override fun trust(key: ByteArray) { synchronized(trusted) { trusted += key.toList() } }
    }
    @Volatile private var shown: String? = null
    @Volatile private var pinOn = true
    private val plays = AtomicInteger()
    private val player = object : VideoPlayer {
        override fun play(video: HandedOverVideo) { plays.incrementAndGet() }
        override fun seekTo(seconds: Double) = Unit
        override fun setRate(rate: Double) = Unit
        override fun stop() = Unit
        override fun status(): VideoStatus? = null
    }
    private val receiver = ReceiverKeyPair.generate()
    private val server = AirPlayControlServer(
        0, { "info".toByteArray() }, receiver, { FakeKeyExchange() }, RecordingListener(), RecordingSink(),
        VideoHandover(player, "AA:BB:CC:DD:EE:FF"), pinRequired = { pinOn }, pinGate = PinGate(senders, { shown = it }),
    ).apply { start() }
    private val open = mutableListOf<Socket>()
    private val phone = PinSender("11:22:33:44:55:66")
    private val phoneKey = ReceiverKeyPair.generate()

    @After fun close() { open.forEach { it.close() }; server.stop() }

    private inner class Connection {
        private val socket = Socket("127.0.0.1", server.boundPort!!).apply { soTimeout = 5000 }.also { open += it }
        private val input = DataInputStream(socket.getInputStream())

        fun ask(line: String, body: ByteArray = ByteArray(0)): Pair<Int, ByteArray> {
            socket.getOutputStream().write("$line\r\nCSeq: 1\r\nX-Apple-Session-ID: S\r\nContent-Length: ${body.size}\r\n\r\n".toByteArray() + body)
            val lines = generateSequence { @Suppress("DEPRECATION") input.readLine() }.takeWhile { it.isNotEmpty() }.toList()
            val size = lines.firstOrNull { it.startsWith("Content-Length") }?.substringAfter(": ")?.toInt() ?: 0
            return lines[0].split(" ")[1].toInt() to ByteArray(size).also(input::readFully)
        }

        private fun must(uri: String) = { body: ByteArray ->
            val (status, reply) = ask("POST $uri RTSP/1.0", body)
            check(status == 200) { "refused with $status" }
            reply
        }

        fun verify(key: ReceiverKeyPair) = phone.verify(must("/pair-verify"), key)
        fun enter(pin: String) = phone.pair(must("/pair-setup-pin"), pin, phoneKey.publicKey)
        fun play() = ask("POST /play HTTP/1.1", PlistCodec.encodeBinary(mapOf("Content-Location" to "https://example.com/a.mp4"))).first
        fun mirror() = ask("POST /fp-setup RTSP/1.0", ByteArray(16)).first
        fun reverse() = ask("POST /reverse HTTP/1.1").first
    }

    @Test fun `a new phone enters the code once and is then remembered`() {
        val first = Connection()
        assertEquals(200, first.ask("GET /info RTSP/1.0").first)
        assertFalse(first.verify(phoneKey))
        assertEquals(listOf(470, 470, 470), listOf(first.mirror(), first.play(), first.reverse()))
        assertEquals(200, first.ask("POST /pair-pin-start RTSP/1.0").first)
        assertArrayEquals(receiver.publicKey, first.enter(shown!!))
        assertEquals(null, shown)
        assertEquals("a code alone is not yet proof of identity", 470, first.play())
        assertTrue(first.verify(phoneKey))
        assertNotEquals(470, first.mirror())

        val later = Connection()
        assertTrue(later.verify(phoneKey))
        assertEquals(200, later.play())
        assertEquals(1, plays.get())
        val reversed = Connection().apply { verify(phoneKey) }
        assertEquals(101, reversed.reverse())
    }

    @Test fun `strangers stay out, whatever they try`() {
        senders.trust(phoneKey.publicKey)
        val stranger = Connection()
        assertFalse(stranger.verify(ReceiverKeyPair.generate()))
        assertEquals(470, stranger.ask("POST /pair-setup RTSP/1.0", ReceiverKeyPair.generate().publicKey).first)
        assertEquals("the PIN-less encrypted way in", 470, stranger.ask("POST /pair-setup RTSP/1.0", byteArrayOf(6, 1, 1, 0, 1, 0)).first)
        // Naming a remembered phone's key without being able to sign for it.
        val claimed = byteArrayOf(1, 0, 0, 0) + ByteArray(32) { 9 } + phoneKey.publicKey
        assertEquals(200, stranger.ask("POST /pair-verify RTSP/1.0", claimed).first)
        assertEquals(470, stranger.play())
        assertEquals(470, stranger.ask("POST /pair-verify RTSP/1.0", ByteArray(68)).first)
        assertEquals(listOf(470, 470, 470), listOf(stranger.mirror(), stranger.play(), stranger.reverse()))
        stranger.ask("POST /pair-pin-start RTSP/1.0")
        assertThrows(IllegalStateException::class.java) { stranger.enter(if (shown == "0000") "1111" else "0000") }
        assertEquals(470, stranger.play())
        assertEquals(0, plays.get())
    }

    @Test fun `turning the PIN on or forgetting a phone counts at once`() {
        pinOn = false
        val connection = Connection()
        assertTrue(connection.verify(phoneKey))
        assertEquals(200, connection.play())
        pinOn = true
        assertEquals(470, connection.play())
        senders.trust(phoneKey.publicKey)
        assertEquals(200, connection.play())
        synchronized(trusted) { trusted.clear() }
        assertEquals(470, connection.play())
    }
}

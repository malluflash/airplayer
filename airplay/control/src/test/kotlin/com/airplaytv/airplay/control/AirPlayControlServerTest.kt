package com.airplaytv.airplay.control

import com.airplaytv.airplay.pairing.ReceiverKeyPair
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import java.io.DataInputStream
import java.net.Socket

class AirPlayControlServerTest {
    private val receiver = ReceiverKeyPair.generate()
    private val server = AirPlayControlServer(0, { "info".toByteArray() }, receiver, { FakeKeyExchange() }, RecordingListener(), RecordingSink(), pinRequired = { pinOn })
    @Volatile private var pinOn = false
    private lateinit var socket: Socket

    @Before fun open() { server.start(); socket = Socket("127.0.0.1", server.boundPort!!).apply { soTimeout = 5000 } }
    @After fun close() { socket.close(); server.stop() }

    private fun send(method: String, uri: String, body: ByteArray = ByteArray(0)): Pair<Int, ByteArray> {
        socket.getOutputStream().write("$method $uri RTSP/1.0\r\nCSeq: 7\r\nContent-Length: ${body.size}\r\n\r\n".toByteArray() + body)
        val input = DataInputStream(socket.getInputStream())
        val lines = generateSequence { @Suppress("DEPRECATION") input.readLine() }.takeWhile { it.isNotEmpty() }.toList()
        assertEquals("CSeq: 7", lines[1])
        val size = lines.first { it.startsWith("Content-Length") }.substringAfter(": ").toInt()
        return lines[0].split(" ")[1].toInt() to ByteArray(size).also(input::readFully)
    }

    @Test fun `info then legacy pairing start on one connection`() {
        assertEquals(200, send("GET", "/info").first)
        val (status, key) = send("POST", "/pair-setup", ReceiverKeyPair.generate().publicKey)
        assertEquals(200, status)
        assertArrayEquals(receiver.publicKey, key)
    }

    @Test fun `PIN-less pairing is refused when a PIN is required`() {
        pinOn = true
        val key = ReceiverKeyPair.generate().publicKey
        assertEquals(470, send("POST", "/pair-setup", key).first)
        val (status, reply) = send("POST", "/pair-verify", byteArrayOf(1, 0, 0, 0) + key + key)
        assertEquals(200 to 0, status to reply.size) // asks for a PIN, agrees nothing
        assertEquals(470, send("SETUP", "rtsp://x/1").first)
    }

    @Test fun `bad verify gets 470 and leaves the server usable`() {
        assertEquals(470, send("POST", "/pair-verify", ByteArray(68)).first)
        assertEquals(200, send("GET", "/info").first)
    }
}

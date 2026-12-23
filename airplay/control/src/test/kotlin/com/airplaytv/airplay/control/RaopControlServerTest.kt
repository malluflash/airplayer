package com.airplaytv.airplay.control

import com.airplaytv.airplay.audio.AudioFormat
import com.airplaytv.airplay.audio.AudioFrameSink
import com.airplaytv.airplay.audio.RaopAudioServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Drives [RaopControlServer] over a real TCP loopback socket the way a
 * sender would -- OPTIONS, ANNOUNCE, SETUP, RECORD, then a UDP RTP packet --
 * to prove the RTSP/RTP plumbing actually works end to end without needing a
 * real iPhone on the network.
 */
class RaopControlServerTest {

    private lateinit var server: RaopControlServer

    @After
    fun tearDown() {
        server.stop()
    }

    @Test
    fun `full session negotiates transport and delivers a decoded frame`() {
        val receivedFormat = CountDownLatch(1)
        val receivedFrame = CountDownLatch(1)
        var capturedFormat: AudioFormat? = null
        var capturedPayload: ByteArray? = null

        val sink = object : AudioFrameSink {
            override fun onFormat(format: AudioFormat) {
                capturedFormat = format
                receivedFormat.countDown()
            }

            override fun onFrame(payload: ByteArray, timestamp: Long) {
                capturedPayload = payload
                receivedFrame.countDown()
            }
        }

        server = RaopControlServer(port = 0, audioServer = RaopAudioServer(sink))
        server.start()
        val port = requireNotNull(server.boundPort)

        Socket("127.0.0.1", port).use { socket ->
            val input = socket.getInputStream()
            val output = socket.getOutputStream()

            send(output, "OPTIONS * RTSP/1.0\r\nCSeq: 1\r\n\r\n")
            assertTrue(readResponseLine(input).startsWith("RTSP/1.0 200"))

            val sdp = "v=0\r\nm=audio 0 RTP/AVP 96\r\na=rtpmap:96 AppleLossless\r\n" +
                "a=fmtp:96 4096 0 16 40 10 14 2 255 0 0 44100\r\n"
            send(
                output,
                "ANNOUNCE rtsp://127.0.0.1/1 RTSP/1.0\r\nCSeq: 2\r\nContent-Length: ${sdp.length}\r\n\r\n$sdp",
            )
            assertTrue(readResponseLine(input).startsWith("RTSP/1.0 200"))

            send(
                output,
                "SETUP rtsp://127.0.0.1/1 RTSP/1.0\r\nCSeq: 3\r\n" +
                    "Transport: RTP/AVP/UDP;unicast;control_port=6001;timing_port=6002\r\n\r\n",
            )
            val setupHeaders = readResponseHeaders(input)
            val transportHeader = requireNotNull(setupHeaders["Transport"])
            val serverPort = Regex("server_port=(\\d+)").find(transportHeader)!!.groupValues[1].toInt()

            send(output, "RECORD rtsp://127.0.0.1/1 RTSP/1.0\r\nCSeq: 4\r\n\r\n")
            assertTrue(readResponseLine(input).startsWith("RTSP/1.0 200"))

            assertTrue(receivedFormat.await(2, TimeUnit.SECONDS))
            assertTrue(capturedFormat is AudioFormat.Alac)

            val rtpPacket = byteArrayOf(0x80.toByte(), 96, 0, 1, 0, 0, 0, 0, 0, 0, 0, 0, 0x11, 0x22, 0x33)
            DatagramSocket().use { udp ->
                udp.send(DatagramPacket(rtpPacket, rtpPacket.size, InetAddress.getByName("127.0.0.1"), serverPort))
            }

            assertTrue(receivedFrame.await(2, TimeUnit.SECONDS))
            assertNotNull(capturedPayload)
            assertEquals(3, capturedPayload!!.size)

            send(output, "TEARDOWN rtsp://127.0.0.1/1 RTSP/1.0\r\nCSeq: 5\r\n\r\n")
            assertTrue(readResponseLine(input).startsWith("RTSP/1.0 200"))
        }
    }

    @Test
    fun `a malformed request on one connection doesn't take down the server for the next connection`() {
        val sink = object : AudioFrameSink {
            override fun onFormat(format: AudioFormat) = Unit
            override fun onFrame(payload: ByteArray, timestamp: Long) = Unit
        }
        server = RaopControlServer(port = 0, audioServer = RaopAudioServer(sink))
        server.start()
        val port = requireNotNull(server.boundPort)

        // Connection 1: an ANNOUNCE with a malformed ALAC fmtp (wrong field
        // count) throws inside the request handler -- this must not cancel
        // the accept loop or any other connection (regression test for a
        // real bug: a plain, non-supervisor accept-loop Job let one bad
        // connection kill the whole server).
        Socket("127.0.0.1", port).use { socket ->
            val output = socket.getOutputStream()
            val badSdp = "v=0\r\nm=audio 0 RTP/AVP 96\r\na=rtpmap:96 AppleLossless\r\na=fmtp:96 1 2 3\r\n"
            send(
                output,
                "ANNOUNCE rtsp://127.0.0.1/1 RTSP/1.0\r\nCSeq: 1\r\nContent-Length: ${badSdp.length}\r\n\r\n$badSdp",
            )
        }

        // Connection 2: an ordinary OPTIONS request must still succeed.
        Socket("127.0.0.1", port).use { socket ->
            send(socket.getOutputStream(), "OPTIONS * RTSP/1.0\r\nCSeq: 1\r\n\r\n")
            assertTrue(readResponseLine(socket.getInputStream()).startsWith("RTSP/1.0 200"))
        }
    }

    private fun send(output: java.io.OutputStream, text: String) {
        output.write(text.toByteArray(Charsets.US_ASCII))
        output.flush()
    }

    private fun readResponseLine(input: java.io.InputStream): String = readResponseHeaders(input).statusLine

    private fun readResponseHeaders(input: java.io.InputStream): ResponseHeaders {
        val statusLine = requireNotNull(readLine(input)) { "connection closed before a status line was received" }
        val headers = linkedMapOf<String, String>()
        while (true) {
            val line = readLine(input) ?: break
            if (line.isEmpty()) break
            val idx = line.indexOf(':')
            if (idx > 0) headers[line.substring(0, idx).trim()] = line.substring(idx + 1).trim()
        }
        return ResponseHeaders(statusLine, headers)
    }

    private fun readLine(input: java.io.InputStream): String? {
        val line = StringBuilder()
        var previousWasCr = false
        while (true) {
            val byte = input.read()
            if (byte == -1) return if (line.isEmpty()) null else line.toString()
            val char = byte.toChar()
            if (previousWasCr && char == '\n') return line.substring(0, line.length - 1)
            line.append(char)
            previousWasCr = char == '\r'
        }
    }

    private class ResponseHeaders(val statusLine: String, private val headers: Map<String, String>) {
        operator fun get(name: String): String? = headers[name]
    }
}

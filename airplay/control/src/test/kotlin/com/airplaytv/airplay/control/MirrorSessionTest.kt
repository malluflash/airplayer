package com.airplaytv.airplay.control

import com.airplaytv.airplay.audio.AudioFormat
import com.airplaytv.airplay.audio.AudioFrameSink
import com.airplaytv.airplay.mirror.AvcConfig
import com.airplaytv.airplay.mirror.MirrorSessionListener
import com.airplaytv.airplay.pairing.ReceiverKeyPair
import com.airplaytv.core.plist.PlistCodec
import org.bouncycastle.crypto.params.X25519PrivateKeyParameters
import org.bouncycastle.crypto.params.X25519PublicKeyParameters
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.DataInputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

val FAKE_KEY = ByteArray(16) { it.toByte() }

class FakeKeyExchange : KeyExchange {
    override fun setup(request: ByteArray) = ByteArray(142)
    override fun handshake(request: ByteArray) = ByteArray(32)
    override fun unwrap(wrappedKey: ByteArray) = FAKE_KEY.takeIf { wrappedKey.size == 72 }
    override fun close() = Unit
}

class RecordingListener : MirrorSessionListener {
    val events = LinkedBlockingQueue<Pair<String, ByteArray>>()
    override fun onSessionStart() { events += "start" to ByteArray(0) }
    override suspend fun onCodecConfig(config: AvcConfig, annexBCsd: ByteArray) { events += "config" to annexBCsd }
    override fun onVideoFrame(annexBPayload: ByteArray, presentationTimestamp: Long) { events += "frame" to annexBPayload }
    override fun onSessionEnd() { events += "end" to ByteArray(0) }
    fun next() = events.poll(5, TimeUnit.SECONDS) ?: error("no event")
}

class RecordingSink : AudioFrameSink {
    val events = LinkedBlockingQueue<Pair<String, Any>>()
    override fun onFormat(format: AudioFormat) { events += "format" to format }
    override fun onFrame(payload: ByteArray, timestamp: Long) { events += "frame" to payload }
    override fun onFrameLost(samples: Int) { events += "lost" to samples }
    override fun onClock(rtpTime: Long, senderUs: Long) { events += "clock" to (rtpTime to senderUs) }
    override fun onFlush() { events += "flush" to 0 }
    override fun onVolume(decibels: Float) { events += "volume" to decibels }
    override fun onEnd() { events += "end" to 0 }
    fun next() = events.poll(5, TimeUnit.SECONDS) ?: error("no event")
}

class MirrorSessionTest {
    private val receiver = ReceiverKeyPair.generate()
    private val listener = RecordingListener()
    private val sink = RecordingSink()
    private val songs = LinkedBlockingQueue<java.util.Optional<NowPlaying>>()
    private val server = AirPlayControlServer(0, { ByteArray(0) }, receiver, { FakeKeyExchange() }, listener, sink, musicListener = { now -> songs += java.util.Optional.ofNullable(now) }).apply { start() }
    private val timing = DatagramSocket().apply { soTimeout = 5000 }
    private val phones = mutableListOf<Phone>()

    @After fun close() { phones.forEach { it.socket.close() }; timing.close(); server.stop() }

    private fun sha(vararg p: ByteArray) = MessageDigest.getInstance("SHA-512").run { p.forEach(::update); digest().copyOf(16) }
    private fun ctr(key: ByteArray, iv: ByteArray) =
        Cipher.getInstance("AES/CTR/NoPadding").apply { init(1, SecretKeySpec(key, "AES"), IvParameterSpec(iv)) }

    private inner class Phone {
        val socket = Socket("127.0.0.1", server.boundPort!!).apply { soTimeout = 5000 }
        private val input = DataInputStream(socket.getInputStream())
        init { phones += this }

        fun send(method: String, uri: String, body: ByteArray = ByteArray(0), type: String = "text/parameters"): Pair<Int, ByteArray> {
            socket.getOutputStream().write("$method $uri RTSP/1.0\r\nCSeq: 1\r\nContent-Type: $type\r\nRTP-Info: seq=200;rtptime=0\r\nContent-Length: ${body.size}\r\n\r\n".toByteArray() + body)
            @Suppress("DEPRECATION")
            val lines = generateSequence { input.readLine() }.takeWhile { it.isNotEmpty() }.toList()
            val size = lines.first { it.startsWith("Content-Length") }.substringAfter(": ").toInt()
            return lines[0].split(" ")[1].toInt() to ByteArray(size).also(input::readFully)
        }

        fun pair(): ByteArray {
            val me = ReceiverKeyPair.generate()
            val eph = X25519PrivateKeyParameters(SecureRandom())
            val pub = eph.generatePublicKey().encoded
            send("POST", "/pair-setup", me.publicKey)
            val reply = send("POST", "/pair-verify", byteArrayOf(1, 0, 0, 0) + pub + me.publicKey).second
            val peer = reply.copyOf(32)
            val secret = ByteArray(32).also { eph.generateSecret(X25519PublicKeyParameters(peer, 0), it, 0) }
            val c = ctr(sha("Pair-Verify-AES-Key".toByteArray(), secret), sha("Pair-Verify-AES-IV".toByteArray(), secret))
            c.update(reply, 32, 64)
            assertEquals(200, send("POST", "/pair-verify", ByteArray(4) + c.update(me.sign(pub + peer))).first)
            return secret
        }

        fun setupSession() = send("SETUP", "rtsp://x/1", PlistCodec.encodeBinary(
            mapOf("ekey" to ByteArray(72), "eiv" to ByteArray(16), "timingPort" to timing.localPort)))

        fun setupVideo(id: Long) = send("SETUP", "rtsp://x/1", PlistCodec.encodeBinary(
            mapOf("streams" to listOf(mapOf("type" to 110, "streamConnectionID" to id)))))
    }

    private fun packet(type: Int, payload: ByteArray): ByteArray =
        ByteBuffer.allocate(128 + payload.size).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(payload.size).put(type.toByte()).put(0x10).also { it.position(128) }.put(payload).array()

    private fun nal(size: Int) = ByteArray(size) { (it * 7 + size).toByte() }
    private val start = byteArrayOf(0, 0, 0, 1)

    @Test fun `a full encrypted session delivers decrypted frames in order`() {
        val phone = Phone()
        val secret = phone.pair()
        assertEquals(142, phone.send("POST", "/fp-setup", ByteArray(16)).second.size)
        assertEquals(32, phone.send("POST", "/fp-setup", ByteArray(164)).second.size)
        assertEquals(200, phone.setupSession().first)
        val poll = DatagramPacket(ByteArray(64), 64).also(timing::receive)
        assertEquals(32, poll.length)

        val id = -1234567890123L // senders use the full unsigned range
        val reply = PlistCodec.decode(phone.setupVideo(id).second)
        val port = (((reply["streams"] as Array<*>)[0] as Map<*, *>)["dataPort"] as Number).toInt()
        assertEquals(200, phone.send("RECORD", "rtsp://x/1").first)

        val session = sha(FAKE_KEY, secret)
        val name = java.lang.Long.toUnsignedString(id)
        val c = ctr(sha("AirPlayStreamKey$name".toByteArray(), session), sha("AirPlayStreamIV$name".toByteArray(), session))
        val sps = byteArrayOf(0x67, 1, 2); val pps = byteArrayOf(0x68, 3)
        val avcC = byteArrayOf(1, 100, 0, 40, -1, -31, 0, 3) + sps + byteArrayOf(1, 0, 2) + pps
        val sizes = listOf(5, 1000, 33, 7) // not multiples of the cipher block
        Socket("127.0.0.1", port).use { data ->
            val out = data.getOutputStream()
            out.write(packet(1, avcC))
            for (size in sizes) {
                out.write(packet(0, c.update(ByteBuffer.allocate(4).putInt(size).array() + nal(size))))
                out.write(packet(5, ByteArray(21))) // statistics are clear and must not disturb the keystream
            }
            assertEquals("start", listener.next().first)
            assertArrayEquals(start + sps + start + pps, listener.next().second)
            for (size in sizes) assertArrayEquals(start + nal(size), listener.next().second)
        }
        assertEquals("end", listener.next().first)
        assertEquals(200, phone.send("TEARDOWN", "rtsp://x/1").first)
    }

    @Test fun `audio is decrypted, reordered, re-requested when lost, and follows volume and flush`() {
        val phone = Phone()
        val key = sha(FAKE_KEY, phone.pair())
        assertEquals(200, phone.setupSession().first)
        val control = DatagramSocket().apply { soTimeout = 5000 }
        val stream = mapOf("type" to 96, "ct" to 2, "spf" to 352, "sr" to 44100, "controlPort" to control.localPort)
        val opened = PlistCodec.decode(phone.send("SETUP", "rtsp://x/1", PlistCodec.encodeBinary(mapOf("streams" to listOf(stream)))).second)
        val ports = (opened["streams"] as Array<*>)[0] as Map<*, *>
        // Phones send audio from another of their addresses than the control connection (127.0.0.1 here).
        val local = java.net.InetAddress.getByName("::1")
        fun port(name: String) = (ports[name] as Number).toInt()

        fun sound(i: Int) = ByteArray(100 + i % 100) { (it + i).toByte() } // never a whole number of blocks for all
        fun rtp(seq: Int): ByteArray {
            val c = Cipher.getInstance("AES/CBC/NoPadding").apply { init(1, SecretKeySpec(key, "AES"), IvParameterSpec(ByteArray(16))) }
            val body = sound(seq)
            c.doFinal(body, 0, body.size / 16 * 16, body, 0)
            return ByteBuffer.allocate(12 + body.size).put(0x80.toByte()).put(0x60).putShort(seq.toShort()).putLong(0).put(body).array()
        }
        fun data(seq: Int) = rtp(seq).let { control.send(DatagramPacket(it, it.size, local, port("dataPort"))) }

        assertEquals("format", sink.next().first)
        // The phone's clock signals keep coming from one address while the sound comes from another.
        val tick = byteArrayOf(0x80.toByte(), 0xD4.toByte()) + ByteArray(10)
        val ticking = kotlin.concurrent.thread {
            repeat(100) {
                control.send(DatagramPacket(tick, tick.size, java.net.InetAddress.getByName("127.0.0.1"), port("controlPort")))
                Thread.sleep(5)
            }
        }
        Thread.sleep(50)
        data(100); data(102)
        val request = DatagramPacket(ByteArray(32), 32).also(control::receive)
        assertArrayEquals(byteArrayOf(0x80.toByte(), 0xD5.toByte(), 0, 1, 0, 101, 0, 1), request.data.copyOf(request.length))
        val resent = byteArrayOf(0x80.toByte(), 0xD6.toByte(), 0, 1) + rtp(101)
        control.send(DatagramPacket(resent, resent.size, local, port("controlPort")))
        for (seq in 100..102) assertArrayEquals(sound(seq), sink.next().second as ByteArray)
        ticking.join()

        val clock = ByteBuffer.allocate(20).put(0x80.toByte()).put(0xD4.toByte()).putShort(4)
            .putInt(-2).putInt((2_208_988_800L + 7).toInt()).putInt(1 shl 30).putInt(0).array()
        control.send(DatagramPacket(clock, clock.size, local, port("controlPort")))
        assertEquals("clock" to (0xFFFFFFFEL to 7_250_000L), sink.next())

        data(104) // 103 never comes
        assertEquals("lost" to 352, sink.next())
        assertArrayEquals(sound(104), sink.next().second as ByteArray)

        phone.send("SET_PARAMETER", "rtsp://x/1", "volume: -12.5\r\n".toByteArray())
        assertEquals("volume" to -12.5f, sink.next())
        assertEquals("volume: -12.5", String(phone.send("GET_PARAMETER", "rtsp://x/1", "volume\r\n".toByteArray()).second).trim())
        phone.send("FLUSH", "rtsp://x/1")
        assertEquals("flush", sink.next().first)
        data(150); data(200)
        assertArrayEquals(sound(200), sink.next().second as ByteArray)

        phone.send("TEARDOWN", "rtsp://x/1")
        assertEquals("end", sink.next().first)
        control.close()
    }

    @Test fun `song details reach the screen, but not while mirroring`() {
        fun item(tag: String, value: ByteArray) = tag.toByteArray() + ByteBuffer.allocate(4).putInt(value.size).array() + value
        fun next() = songs.poll(5, TimeUnit.SECONDS) ?: error("nothing told")
        val phone = Phone().apply { pair() }
        phone.setupSession()
        val stream = mapOf("type" to 96, "ct" to 2, "spf" to 352, "sr" to 44100)
        phone.send("SETUP", "rtsp://x/1", PlistCodec.encodeBinary(mapOf("streams" to listOf(stream))))
        val song = item("mlit", item("minm", "Título".toByteArray()) + item("asar", "Someone".toByteArray()) + item("caps", byteArrayOf(1)))
        phone.send("SET_PARAMETER", "rtsp://x/1", song, "application/x-dmap-tagged")
        assertEquals(NowPlaying("Título", "Someone"), next().get())
        phone.send("SET_PARAMETER", "rtsp://x/1", byteArrayOf(1, 2, 3), "image/jpeg")
        assertArrayEquals(byteArrayOf(1, 2, 3), next().get().artwork!!.bytes)
        phone.send("SET_PARAMETER", "rtsp://x/1", "progress: 1000/442000/8821000\r\n".toByteArray())
        next().get().let { assertEquals(10.0, it.positionSeconds, 0.001); assertEquals(200.0, it.durationSeconds, 0.001) }
        phone.setupVideo(1)
        assertEquals(false, next().isPresent)
        phone.send("TEARDOWN", "rtsp://x/1", PlistCodec.encodeBinary(mapOf("streams" to listOf(mapOf("type" to 110)))))
        assertEquals("Título", next().get().title)
        phone.send("TEARDOWN", "rtsp://x/1")
        assertEquals(false, next().isPresent)
    }

    @Test fun `streaming is refused before pairing`() {
        val phone = Phone()
        assertEquals(470, phone.send("POST", "/fp-setup", ByteArray(16)).first)
        assertEquals(470, phone.setupSession().first)
    }

    @Test fun `a second phone cannot take over`() {
        val first = Phone().apply { pair() }
        assertEquals(200, first.setupSession().first)
        val second = Phone().apply { pair() }
        assertEquals(453, second.setupSession().first)
        assertEquals(200, first.send("POST", "/feedback").first)
    }

    @Test fun `malformed setup is refused without dropping the connection`() {
        val phone = Phone().apply { pair() }
        assertEquals(400, phone.send("SETUP", "rtsp://x/1", ByteArray(9)).first)
        assertEquals(455, phone.setupVideo(1).first)
        assertEquals(400, phone.send("POST", "/fp-setup", ByteArray(3)).first)
        assertEquals(200, phone.setupSession().first)
    }

    @Test fun `128-bit plist integers from Apple decode to the same bits`() {
        val bytes = "62706c6973743030d10102526964140000000000000000f123456789abcdef080b0e000000000000010100000000000000030000000000000000000000000000001f".chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val value = PlistCodec.decode(bytes)["id"] as Number
        assertEquals("f123456789abcdef", java.lang.Long.toHexString(value.toLong()))
    }
}

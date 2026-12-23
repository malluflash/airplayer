package com.airplaytv.airplay.audio

import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.nio.ByteBuffer
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.concurrent.thread

/**
 * Receives one encrypted real-time audio stream over UDP and plays it through [sink].
 *
 * Packets are accepted from any address: a phone has several, and sends its
 * clock signals from one and the sound from another at the same time. The ports
 * are random and told only to the paired phone, and the sound is encrypted, so
 * a stranger on the network could at worst add noise.
 */
class AudioStreamReceiver(
    private val sender: InetAddress,
    private val senderControlPort: Int?,
    key: ByteArray,
    iv: ByteArray,
    private val format: AudioFormat,
    private val samplesPerFrame: Int,
    private val sink: AudioFrameSink,
    private val log: (String) -> Unit = {},
) : AutoCloseable {
    private val data = DatagramSocket().apply { receiveBufferSize = 512 * 1024 }
    private val control = DatagramSocket()
    private val queue = AudioPacketQueue()
    private val keySpec = SecretKeySpec(key, "AES")
    private val ivSpec = IvParameterSpec(iv)
    private var player: Thread? = null
    private var source: InetAddress? = null
    private var heardAt = 0L
    private var longestGapNs = 0L

    val dataPort: Int get() = data.localPort
    val controlPort: Int get() = control.localPort

    fun start() {
        receive(data, "airplay-audio-data") { bytes, length -> accept(bytes, 0, length) }
        receive(control, "airplay-audio-control") { bytes, length ->
            // A resent packet is the original one behind a four-byte header.
            when (bytes[1].toInt() and 0x7F) {
                RESENT -> if (length >= 16) accept(bytes, 4, length)
                CLOCK -> if (length >= 20) readClock(ByteBuffer.wrap(bytes))
            }
        }
        player = thread(name = "airplay-audio-player") { play() }
    }

    private fun receive(socket: DatagramSocket, name: String, handle: (ByteArray, Int) -> Unit) =
        thread(name = name, isDaemon = true) {
            val packet = DatagramPacket(ByteArray(MAX_PACKET), MAX_PACKET)
            while (!socket.isClosed) {
                try {
                    packet.length = MAX_PACKET
                    socket.receive(packet)
                    if (socket === data) heard(packet.address)
                    handle(packet.data, packet.length)
                } catch (_: Exception) {
                    // Closed (the loop ends) or one bad packet (it goes on).
                }
            }
        }

    private fun readClock(packet: ByteBuffer) {
        val rtpTime = packet.getInt(4).toLong() and 0xFFFFFFFFL
        val seconds = (packet.getInt(8) - NTP_EPOCH_OFFSET.toInt()).toLong() and 0xFFFFFFFFL
        val fraction = packet.getInt(12).toLong() and 0xFFFFFFFFL
        sink.onClock(rtpTime, seconds * 1_000_000 + ((fraction * 1_000_000) ushr 32))
    }

    @Synchronized
    private fun heard(address: InetAddress) {
        val now = System.nanoTime()
        if (address != source) {
            source = address
            log("sound arriving from " + if (address == sender) "the control address" else "another address of the phone")
        }
        if (heardAt != 0L) longestGapNs = maxOf(longestGapNs, now - heardAt)
        heardAt = now
    }

    @Synchronized
    private fun takeLongestGapMs(): Long = (longestGapNs / 1_000_000).also { longestGapNs = 0 }

    private fun accept(bytes: ByteArray, from: Int, to: Int) {
        val packet = RtpPacketParser.parse(bytes.copyOfRange(from, to), to - from)
        // Fillers keep their place in the sequence but carry no sound.
        val filler = packet.payload.isEmpty() || packet.payload.contentEquals(NO_DATA) ||
            (format is AudioFormat.Alac && packet.payload.size == ALAC_FORMAT_ONLY)
        val gap = queue.offer(packet.sequenceNumber, if (filler) NOTHING else packet.payload, packet.timestamp)
        if (gap != null) requestAgain(gap.first, gap.second)
    }

    private fun requestAgain(first: Int, count: Int) {
        val port = senderControlPort ?: return
        val request = byteArrayOf(
            0x80.toByte(), 0xD5.toByte(), 0, 1,
            (first shr 8).toByte(), first.toByte(), (count shr 8).toByte(), count.toByte(),
        )
        control.send(DatagramPacket(request, request.size, synchronized(this) { source } ?: sender, port))
    }

    private fun play() {
        var played = 0
        var lost = 0
        val openedAt = System.nanoTime()
        var reportAt = openedAt + REPORT_NS
        try {
            sink.onFormat(format)
            while (true) {
                val item = queue.take() ?: break
                if (System.nanoTime() > reportAt) {
                    reportAt = System.nanoTime() + REPORT_NS
                    log("audio so far: $played played, $lost lost, longest silence between packets ${takeLongestGapMs()} ms")
                }
                when (item) {
                    is AudioPacketQueue.Item.Packet -> if (item.payload.isNotEmpty()) {
                        if (played++ == 0) log("first sound ${(System.nanoTime() - openedAt) / 1_000_000} ms after the stream opened")
                        sink.onFrame(decrypt(item.payload), item.timestamp)
                    }
                    AudioPacketQueue.Item.Lost -> { lost++; sink.onFrameLost(samplesPerFrame) }
                }
            }
        } catch (e: Exception) {
            log("audio stopped: $e")
        } finally {
            log("audio ended: $played packets played, $lost lost")
            sink.onEnd()
        }
    }

    /** Every packet starts afresh from the session IV, and a tail shorter than a block is sent in the clear. */
    private fun decrypt(payload: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/CBC/NoPadding").apply { init(Cipher.DECRYPT_MODE, keySpec, ivSpec) }
        val out = payload.copyOf()
        cipher.doFinal(payload, 0, payload.size / 16 * 16, out, 0)
        return out
    }

    fun flush(sequence: Int?) {
        queue.flush(sequence)
        sink.onFlush()
    }

    /** Waits for the player to let go of [sink], so the next stream can use it. */
    override fun close() {
        queue.close()
        data.close()
        control.close()
        player?.join(1000)
    }

    private companion object {
        const val MAX_PACKET = 4096
        const val RESENT = 0x56
        const val CLOCK = 0x54
        const val NTP_EPOCH_OFFSET = 2_208_988_800L // audio times count from 1900, video times do not
        const val REPORT_NS = 10_000_000_000L
        const val ALAC_FORMAT_ONLY = 32
        val NO_DATA = byteArrayOf(0x00, 0x68, 0x34, 0x00)
        val NOTHING = ByteArray(0)
    }
}

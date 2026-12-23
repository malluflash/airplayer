package com.airplaytv.airplay.control

import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import kotlin.concurrent.thread

/** Polls the sender's clock every few seconds; senders drop receivers that never ask. */
class TimingClient(private val sender: InetAddress, private val senderPort: Int, private val log: (String) -> Unit = {}) : AutoCloseable {
    private val socket = DatagramSocket().apply { soTimeout = INTERVAL_MS }
    val port: Int get() = socket.localPort

    fun start() {
        thread(name = "airplay-timing", isDaemon = true) {
            val reply = DatagramPacket(ByteArray(128), 128)
            var answered: Boolean? = null
            while (!socket.isClosed) {
                val sentAt = System.nanoTime()
                try {
                    val request = request()
                    socket.send(DatagramPacket(request, request.size, sender, senderPort))
                    socket.receive(reply)
                    if (answered != true) { answered = true; log("sender answers clock requests") }
                } catch (e: Exception) {
                    if (!socket.isClosed && answered != false) { answered = false; log("no clock answer: $e") }
                    // Timeout or closed; the loop condition tells them apart.
                }
                val rest = INTERVAL_MS - (System.nanoTime() - sentAt) / 1_000_000
                if (rest > 0 && !socket.isClosed) Thread.sleep(rest)
            }
        }
    }

    private fun request(): ByteArray = ByteArray(32).also { packet ->
        packet[0] = 0x80.toByte(); packet[1] = 0xD2.toByte(); packet[3] = 7
        val millis = System.currentTimeMillis()
        val ntp = ((millis / 1000 + NTP_EPOCH_OFFSET) shl 32) or (((millis % 1000) shl 32) / 1000)
        for (i in 0 until 8) packet[24 + i] = (ntp ushr (56 - 8 * i)).toByte()
    }

    override fun close() = socket.close()

    private companion object {
        const val INTERVAL_MS = 3000
        const val NTP_EPOCH_OFFSET = 2_208_988_800L
    }
}

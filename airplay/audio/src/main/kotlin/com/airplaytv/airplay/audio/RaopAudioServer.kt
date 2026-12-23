package com.airplaytv.airplay.audio

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.net.DatagramPacket
import java.net.DatagramSocket
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Binds the UDP data/control/timing sockets for one RAOP audio session and
 * forwards decoded-format-tagged RTP payloads to [sink]. Control/timing
 * (retransmit requests, clock sync) are accepted but not yet acted on --
 * acceptable for the Phase 2 goal of getting audio playing end to end; real
 * packet-loss recovery and clock-drift correction are Phase 6 hardening work.
 */
@Singleton
class RaopAudioServer @Inject constructor(private val sink: AudioFrameSink) {

    private var dataSocket: DatagramSocket? = null
    private var controlSocket: DatagramSocket? = null
    private var timingSocket: DatagramSocket? = null
    private var receiveJob: Job? = null
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    /** Binds local UDP ports and returns them merged into [clientTransport] for the SETUP response. */
    fun setup(clientTransport: RtspTransport, format: AudioFormat): RtspTransport {
        teardown()
        val data = DatagramSocket(0)
        val control = DatagramSocket(0)
        val timing = DatagramSocket(0)
        dataSocket = data
        controlSocket = control
        timingSocket = timing
        sink.onFormat(format)
        return clientTransport.copy(
            serverPort = data.localPort,
            serverControlPort = control.localPort,
            serverTimingPort = timing.localPort,
        )
    }

    fun record() {
        val socket = dataSocket ?: return
        receiveJob = scope.launch {
            val buffer = ByteArray(MAX_PACKET_SIZE)
            while (true) {
                val packet = DatagramPacket(buffer, buffer.size)
                try {
                    socket.receive(packet)
                } catch (_: Exception) {
                    break
                }
                val rtp = runCatching { RtpPacketParser.parse(packet.data, packet.length) }.getOrNull() ?: continue
                // A single bad frame (decoder hiccup, malformed payload) must not
                // kill the receive loop and silently end the rest of the session's audio.
                runCatching { sink.onFrame(rtp.payload, rtp.timestamp) }
            }
        }
    }

    fun teardown() {
        receiveJob?.cancel()
        receiveJob = null
        dataSocket?.close()
        controlSocket?.close()
        timingSocket?.close()
        dataSocket = null
        controlSocket = null
        timingSocket = null
    }

    private companion object {
        const val MAX_PACKET_SIZE = 2048
    }
}

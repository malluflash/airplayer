package com.airplaytv.airplay.mirror

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket

/** Receives one encrypted video stream on its own TCP port, from [sender] only. */
class MirrorDataServer(
    private val sender: InetAddress,
    private val cipher: MirrorCipher,
    private val listener: MirrorSessionListener,
    private val log: (String) -> Unit = {},
) : AutoCloseable {
    private val server = ServerSocket(0)
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    @Volatile private var client: Socket? = null
    @Volatile private var closed = false

    val port: Int get() = server.localPort

    fun start() {
        scope.launch {
            try {
                val socket = acceptSender()
                client = socket
                if (closed) socket.close() else socket.use { receive(it) }
            } catch (_: Exception) {
                // Socket closed by either side: the normal way a session ends.
            } finally {
                runCatching { server.close() }
            }
        }
    }

    private fun acceptSender(): Socket {
        while (true) {
            val socket = server.accept()
            if (socket.inetAddress == sender) return socket.also { log("video connection accepted") }
            log("video connection refused: not from the paired sender")
            socket.close()
        }
    }

    private suspend fun receive(socket: Socket) {
        socket.tcpNoDelay = true
        val input = socket.getInputStream().buffered(64 * 1024)
        listener.onSessionStart()
        try {
            var config: AvcConfig? = null
            while (true) {
                when (val packet = MirrorFrameReader.readPacket(input) ?: break) {
                    is MirrorPacket.CodecConfig -> {
                        // One bad config must not end the session; keep the last good one.
                        val parsed = runCatching { AvcCsdExtractor.parse(packet.avcC) }.getOrNull() ?: continue
                        config = parsed
                        listener.onCodecConfig(parsed, AvcCsdExtractor.toAnnexB(parsed))
                    }
                    is MirrorPacket.VideoNal -> {
                        val clear = cipher.decrypt(packet.payload) // always, to keep the keystream aligned
                        val active = config ?: continue
                        val frame = AvcCsdExtractor.lengthPrefixedToAnnexB(clear, active.nalLengthSize)
                        if (frame.isNotEmpty()) listener.onVideoFrame(frame, packet.presentationTimestamp)
                    }
                    MirrorPacket.Heartbeat, MirrorPacket.Other -> Unit
                }
            }
        } finally {
            listener.onSessionEnd()
        }
    }

    override fun close() {
        closed = true
        runCatching { server.close() }
        runCatching { client?.close() }
    }
}

package com.airplaytv.airplay.mirror

import com.airplaytv.core.plist.PlistCodec
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.InputStream
import java.io.OutputStream
import java.net.ServerSocket
import java.net.Socket

interface MirrorSessionListener {
    fun onSessionStart()

    /** Suspends until the decoder is configured and ready, so frames aren't fed to it before then. */
    suspend fun onCodecConfig(config: AvcConfig, annexBCsd: ByteArray)
    fun onVideoFrame(annexBPayload: ByteArray, presentationTimestamp: Long)
    fun onSessionEnd()
}

/**
 * HTTP server for screen mirroring's dedicated, fixed port (7100 -- separate
 * from the pairing-gated `_airplay._tcp` control connection): `GET
 * /stream.xml` advertises display capabilities, `POST /stream` hands the
 * connection off to the raw 128-byte-header-framed video stream, per
 * https://openairplay.github.io/airplay-spec/screen_mirroring/http_requests.html.
 */
class MirrorStreamServer(
    private val port: Int,
    private val displayInfoProvider: () -> Map<String, Any>,
    private val listener: MirrorSessionListener,
) {
    private var serverSocket: ServerSocket? = null

    // SupervisorJob: one connection throwing (malformed request, a bad
    // avcC/codec-config packet, etc.) must not cancel the accept loop or
    // any other in-flight connection.
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private var acceptJob: Job? = null

    @Volatile
    private var activeSocket: Socket? = null

    val boundPort: Int?
        get() = serverSocket?.localPort

    fun start() {
        val socket = ServerSocket(port)
        serverSocket = socket
        acceptJob = scope.launch {
            while (true) {
                val client = try {
                    socket.accept()
                } catch (_: Exception) {
                    break
                }
                // Launched on `scope` (not the ambient accept-loop coroutine) so it's
                // a direct child of the SupervisorJob, not of acceptJob -- otherwise
                // acceptJob is a plain Job and one connection's failure would still
                // cancel it (and every other in-flight connection) as its parent.
                // The try/catch matters just as much: SupervisorJob only stops the
                // failure from cancelling siblings, it doesn't catch it -- an
                // uncaught exception here would still crash the whole app process.
                scope.launch {
                    try {
                        handleConnection(client)
                    } catch (_: Exception) {
                        // handleConnection's socket.use{} already closed the socket.
                    }
                }
            }
        }
    }

    fun stop() {
        acceptJob?.cancel()
        serverSocket?.close()
        serverSocket = null
        disconnectActiveSession()
    }

    /** Forcibly ends the current mirroring session, if any (used by the TV UI's disconnect action). */
    fun disconnectActiveSession() {
        activeSocket?.let { runCatching { it.close() } }
    }

    private suspend fun handleConnection(socket: Socket) {
        socket.use {
            val input = socket.getInputStream()
            val output = socket.getOutputStream()
            val request = HttpRequestReader.read(input) ?: return

            when {
                request.method == "GET" && request.path == "/stream.xml" -> {
                    val xml = PlistCodec.encodeXml(displayInfoProvider()).toByteArray(Charsets.UTF_8)
                    writeHttpResponse(output, "text/x-apple-plist+xml", xml)
                }
                request.method == "POST" && request.path == "/stream" -> handleStream(socket, input, request.body)
                else -> writeHttpResponse(output, "text/plain", ByteArray(0), status = "404 Not Found")
            }
        }
    }

    private suspend fun handleStream(socket: Socket, input: InputStream, body: ByteArray) {
        val info = PlistCodec.decode(body)
        // If the sender wrapped the elementary stream's AES key with
        // FairPlay (param1/param2 present) we have no way to unwrap it --
        // that's out of scope (see the project risk log). Keep draining the
        // socket so the sender doesn't stall, but never hand frames to the
        // decoder for an encrypted session.
        val isEncrypted = info.containsKey("param1")

        activeSocket = socket
        listener.onSessionStart()
        try {
            var avcConfig: AvcConfig? = null
            while (true) {
                val packet = MirrorFrameReader.readPacket(input) ?: break
                if (isEncrypted) continue
                // A single malformed codec-config or corrupt video NAL (real
                // possibility under Wi-Fi packet loss) must not end the whole
                // mirroring session -- skip that frame and keep reading.
                try {
                    when (packet) {
                        is MirrorPacket.CodecConfig -> {
                            val config = AvcCsdExtractor.parse(packet.avcC)
                            avcConfig = config
                            listener.onCodecConfig(config, AvcCsdExtractor.toAnnexB(config))
                        }
                        is MirrorPacket.VideoNal -> {
                            val config = avcConfig ?: continue
                            val annexB = AvcCsdExtractor.lengthPrefixedToAnnexB(packet.payload, config.nalLengthSize)
                            listener.onVideoFrame(annexB, packet.presentationTimestamp)
                        }
                        MirrorPacket.Heartbeat, MirrorPacket.Other -> Unit
                    }
                } catch (_: Exception) {
                    // Drop the malformed packet and keep reading -- see the comment above.
                }
            }
        } finally {
            activeSocket = null
            listener.onSessionEnd()
        }
    }

    private fun writeHttpResponse(output: OutputStream, contentType: String, body: ByteArray, status: String = "200 OK") {
        val headerText = "HTTP/1.1 $status\r\nContent-Type: $contentType\r\nContent-Length: ${body.size}\r\n\r\n"
        output.write(headerText.toByteArray(Charsets.US_ASCII))
        output.write(body)
        output.flush()
    }
}

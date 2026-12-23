package com.airplaytv.airplay.control

import com.airplaytv.airplay.audio.AudioFormat
import com.airplaytv.airplay.audio.RaopAudioServer
import com.airplaytv.airplay.audio.RtspTransport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID

/**
 * RTSP server for the classic, unauthenticated RAOP audio flow advertised via
 * `_raop._tcp` (`et=0`): OPTIONS -> ANNOUNCE -> SETUP -> RECORD, then raw RTP
 * audio over UDP. Deliberately separate from the pairing-gated unified
 * control connection on the `_airplay._tcp` port that Phase 3/4 add -- this
 * flow has no pairing step at all.
 */
class RaopControlServer(
    private val port: Int,
    private val audioServer: RaopAudioServer,
) {
    private var serverSocket: ServerSocket? = null
    // SupervisorJob: one connection throwing (malformed request, bad SDP, etc.)
    // must not cancel the accept loop or any other in-flight connection.
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private var acceptJob: Job? = null
    private var pendingFormat: AudioFormat? = null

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
        audioServer.teardown()
    }

    private suspend fun handleConnection(socket: Socket) {
        socket.use {
            val input = socket.getInputStream()
            val output = socket.getOutputStream()
            val session = UUID.randomUUID().toString()
            while (true) {
                val request = try {
                    RtspMessageCodec.readRequest(input)
                } catch (_: Exception) {
                    null
                } ?: break
                val response = handleRequest(request, session)
                RtspMessageCodec.writeResponse(output, request.header("CSeq"), response)
                if (request.method == "TEARDOWN") break
            }
        }
    }

    private fun handleRequest(request: RtspRequest, session: String): RtspResponse = when (request.method) {
        "OPTIONS" -> RtspResponse().header(
            "Public",
            "ANNOUNCE, SETUP, RECORD, PAUSE, FLUSH, TEARDOWN, OPTIONS, GET_PARAMETER, SET_PARAMETER",
        )
        "ANNOUNCE" -> handleAnnounce(request)
        "SETUP" -> handleSetup(request, session)
        "RECORD" -> handleRecord()
        "SET_PARAMETER" -> RtspResponse()
        "GET_PARAMETER" -> RtspResponse()
        "FLUSH" -> RtspResponse()
        "TEARDOWN" -> handleTeardown()
        else -> RtspResponse(statusCode = 501, statusText = "Not Implemented")
    }

    private fun handleAnnounce(request: RtspRequest): RtspResponse {
        val sdp = String(request.body, Charsets.US_ASCII)
        pendingFormat = SdpAudioFormatParser.parse(sdp)
        return RtspResponse()
    }

    private fun handleSetup(request: RtspRequest, session: String): RtspResponse {
        val format = pendingFormat ?: AudioFormat.Pcm(sampleRate = 44100, channelCount = 2, bitDepth = 16)
        val clientTransport = RtspTransport.parse(request.header("Transport") ?: "")
        val negotiated = audioServer.setup(clientTransport, format)
        return RtspResponse()
            .header("Transport", negotiated.toHeaderValue())
            .header("Session", session)
    }

    private fun handleRecord(): RtspResponse {
        audioServer.record()
        return RtspResponse().header("Audio-Latency", "0")
    }

    private fun handleTeardown(): RtspResponse {
        audioServer.teardown()
        pendingFormat = null
        return RtspResponse()
    }
}

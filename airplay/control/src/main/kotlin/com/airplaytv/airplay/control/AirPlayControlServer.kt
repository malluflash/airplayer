package com.airplaytv.airplay.control

import com.airplaytv.airplay.audio.AudioFrameSink
import com.airplaytv.airplay.mirror.MirrorSessionListener
import com.airplaytv.airplay.pairing.LegacyPairingSession
import com.airplaytv.airplay.pairing.PairSetupResult
import com.airplaytv.airplay.pairing.PairSetupSession
import com.airplaytv.airplay.pairing.PairingException
import com.airplaytv.airplay.pairing.PinGate
import com.airplaytv.airplay.pairing.PinSetupSession
import com.airplaytv.airplay.pairing.ReceiverKeyPair
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.atomic.AtomicReference

/**
 * RTSP/HTTP-ish server for the unified, pairing-gated AirPlay control
 * connection on `_airplay._tcp` (port 7000): `GET /info` and
 * `POST /pair-setup` are exchanged in the clear, then every subsequent
 * request/response on that same connection is wrapped in HAP's
 * ChaCha20-Poly1305 framing once transient pair-setup completes (M4).
 * Screen mirroring/audio SETUP over this connection is Phase 4 work; this
 * server currently proves the handshake itself and that the channel
 * decrypts correctly afterward (it answers OPTIONS so that can be verified
 * end to end).
 */
class AirPlayControlServer(
    private val port: Int,
    private val deviceInfoProvider: () -> ByteArray,
    private val identity: ReceiverKeyPair,
    private val keyExchange: () -> KeyExchange,
    private val mirrorListener: MirrorSessionListener,
    private val audioSink: AudioFrameSink,
    private val video: VideoHandover? = null,
    /** Diagnostics only: request line, body size and reply status. Never bodies or keys. */
    private val onExchange: (String) -> Unit = {},
    private val pinRequired: () -> Boolean = { false },
    /** Without one, a receiver that requires a PIN lets nobody in. */
    private val pinGate: PinGate? = null,
    private val musicListener: MusicListener = MusicListener { },
) {
    private var serverSocket: ServerSocket? = null

    // SupervisorJob: one connection throwing (malformed request, a pairing
    // failure mid-handshake, etc.) must not cancel the accept loop or any
    // other in-flight connection.
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private var acceptJob: Job? = null

    /** The connection that is currently mirroring; one at a time. */
    private val streaming = AtomicReference<Socket?>(null)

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
        disconnectMirroring()
    }

    /** Ends the current session, if any (used by the TV UI). */
    fun disconnectMirroring() {
        streaming.get()?.let { runCatching { it.close() } }
    }

    private suspend fun handleConnection(socket: Socket) {
        val legacy = LegacyPairingSession(identity)
        keyExchange().use { keys ->
            MirrorSession(socket.inetAddress, { legacy.sharedSecret.takeIf { isAllowed(legacy) } }, keys, mirrorListener, audioSink, onExchange, musicListener).use { mirror ->
                try {
                    serve(socket, legacy, mirror)
                } finally {
                    streaming.compareAndSet(socket, null)
                }
            }
        }
    }

    /** Null when the request may proceed; otherwise the refusal. Claims the single mirroring slot on SETUP. */
    private fun claimStreaming(request: RtspRequest, socket: Socket): RtspResponse? {
        if (request.method != "SETUP" || streaming.get() === socket) return null
        if (!streaming.compareAndSet(null, socket)) return RtspResponse(453, "Not Enough Bandwidth")
        // Senders poll every couple of seconds; silence means they left without saying goodbye.
        socket.soTimeout = STREAMING_TIMEOUT_MS
        return null
    }

    /** With a PIN required, only a sender that has entered one and has just proved to be that sender. */
    private fun isAllowed(legacy: LegacyPairingSession): Boolean =
        !pinRequired() || legacy.verifiedIdentity?.let { pinGate?.isTrusted(it) } == true

    private fun handleVideo(request: RtspRequest, legacy: LegacyPairingSession): VideoHandover.Reply? {
        if (video == null || request.protocol != RtspMessageCodec.HTTP || !video.owns(request)) return null
        return if (isAllowed(legacy)) video.handle(request) else VideoHandover.Reply(unauthorized())
    }

    /** The sender turns this connection around: from here on we ask and it answers. */
    private fun serveReversed(video: VideoHandover, session: String, input: InputStream, output: OutputStream) {
        val channel = VideoHandover.ReverseChannel { request ->
            synchronized(output) { output.write(request); output.flush() }
        }
        video.attachReverse(session, channel)
        try {
            while (true) RtspMessageCodec.readRequest(input) ?: break // bare acknowledgements
        } finally {
            if (video.detachReverse(session, channel)) {
                scope.launch { delay(REVERSE_GRACE_MS); video.stopIfAbandoned(session) }
            }
        }
    }

    private suspend fun serve(socket: Socket, legacy: LegacyPairingSession, mirror: MirrorSession) {
        socket.use {
            val rawInput = socket.getInputStream()
            val rawOutput = socket.getOutputStream()
            val pairSetup = PairSetupSession()
            val pinSetup = pinGate?.let { PinSetupSession(identity, it) }
            var encrypted: EncryptedConnection? = null

            while (true) {
                val currentConnection = encrypted
                val request = if (currentConnection == null) {
                    RtspMessageCodec.readRequest(rawInput)
                } else {
                    currentConnection.readMessage()?.let { RtspMessageCodec.readRequest(ByteArrayInputStream(it)) }
                } ?: break

                val reversedSession = request.header("X-Apple-Session-ID").takeIf {
                    request.protocol == RtspMessageCodec.HTTP && request.uri == "/reverse" && video != null && isAllowed(legacy)
                }
                if (reversedSession != null) {
                    val switching = RtspResponse(101, "Switching Protocols")
                        .header("Connection", "Upgrade").header("Upgrade", "PTTH/1.0")
                    RtspMessageCodec.writeResponse(rawOutput, null, switching, request.protocol)
                    onExchange("POST /reverse (${request.header("X-Apple-Purpose")}) -> 101")
                    serveReversed(video!!, reversedSession, rawInput, rawOutput)
                    break
                }

                val videoReply = handleVideo(request, legacy)
                val (response, newSharedSecret) = videoReply?.let { it.response to null } ?:
                    (claimStreaming(request, socket) ?: mirror.handle(request))?.let { it to null }
                        ?: handleRequest(request, pairSetup, legacy, pinSetup)
                response.header("Server", "AirTunes/220.68")
                onExchange("${request.method} ${request.uri.withoutAddress()} (${request.body.size} bytes) -> ${response.statusCode}")

                if (currentConnection == null) {
                    RtspMessageCodec.writeResponse(rawOutput, request.header("CSeq"), response, request.protocol)
                } else {
                    val buffer = ByteArrayOutputStream()
                    RtspMessageCodec.writeResponse(buffer, request.header("CSeq"), response)
                    currentConnection.writeMessage(buffer.toByteArray())
                }

                if (newSharedSecret != null) {
                    encrypted = EncryptedConnection(newSharedSecret, rawInput, rawOutput)
                }
                if (mirror.finished || videoReply?.close == true) break
            }
        }
    }

    private fun handleRequest(
        request: RtspRequest,
        pairSetup: PairSetupSession,
        legacy: LegacyPairingSession,
        pinSetup: PinSetupSession?,
    ): Pair<RtspResponse, ByteArray?> = when {
        request.method == "GET" && request.uri == "/info" ->
            RtspResponse(body = deviceInfoProvider()).header("Content-Type", "application/x-apple-binary-plist") to null
        // Legacy senders post a bare 32-byte key; HAP senders post TLV8.
        request.method == "POST" && request.uri == "/pair-setup" && request.body.size == 32 ->
            legacyReply {
                if (pinRequired()) throw PairingException("PIN required")
                legacy.pairSetup(request.body)
            } to null
        request.method == "POST" && request.uri == "/pair-verify" && isUnknownSender(request.body) ->
            RtspResponse() to null // this empty answer is what makes the sender ask for a PIN
        request.method == "POST" && request.uri == "/pair-pin-start" ->
            (if (pinRequired() && pinGate?.open() == true) RtspResponse() else unauthorized()) to null
        request.method == "POST" && request.uri == "/pair-setup-pin" ->
            legacyReply("application/x-apple-binary-plist") {
                if (!pinRequired() || pinSetup == null) throw PairingException("no PIN in use")
                pinSetup.handle(request.body)
            } to null
        request.method == "POST" && request.uri == "/pair-verify" ->
            legacyReply { legacy.pairVerify(request.body) } to null
        request.method == "POST" && request.uri == "/pair-setup" ->
            if (pinRequired()) unauthorized() to null else handlePairSetup(pairSetup, request.body)
        request.method == "OPTIONS" -> RtspResponse().header(
            "Public",
            "ANNOUNCE, SETUP, RECORD, PAUSE, FLUSH, TEARDOWN, OPTIONS, GET_PARAMETER, SET_PARAMETER, GET, POST",
        ) to null
        else -> RtspResponse(statusCode = 501, statusText = "Not Implemented") to null
    }

    /** The first pair-verify message, from a sender that has yet to enter a PIN. */
    private fun isUnknownSender(body: ByteArray): Boolean =
        pinRequired() && body.size == 68 && body[0].toInt() == 1 && pinGate?.isTrusted(body.copyOfRange(36, 68)) != true

    private fun legacyReply(type: String = "application/octet-stream", step: () -> ByteArray): RtspResponse = try {
        RtspResponse(body = step()).header("Content-Type", type)
    } catch (e: PairingException) {
        onExchange("pairing refused: ${e.message}")
        unauthorized()
    }

    private fun unauthorized() = RtspResponse(statusCode = 470, statusText = "Connection Authorization Required")

    private fun handlePairSetup(session: PairSetupSession, body: ByteArray): Pair<RtspResponse, ByteArray?> {
        val result = session.handle(body)
        val response = when (result) {
            is PairSetupResult.Continue -> RtspResponse(body = result.responseTlv)
            is PairSetupResult.Complete -> RtspResponse(body = result.responseTlv)
            is PairSetupResult.Failed -> RtspResponse(body = result.responseTlv)
        }.header("Content-Type", "application/octet-stream")
        val sharedSecret = (result as? PairSetupResult.Complete)?.sharedSecret
        return response to sharedSecret
    }

    private companion object {
        const val STREAMING_TIMEOUT_MS = 30_000
        const val REVERSE_GRACE_MS = 5_000L
    }
}

/** The path alone: what comes before and after it can hold the sender's address or details of what is played. */
internal fun String.withoutAddress(): String =
    substringBefore('?').let { if ("://" in it) "/" + it.substringAfter("://").substringAfter('/', "") else it }

package com.airplaytv.airplay.control

import com.airplaytv.airplay.audio.AlacSpecificConfig
import com.airplaytv.airplay.audio.AudioFormat
import com.airplaytv.airplay.audio.AudioFrameSink
import com.airplaytv.airplay.audio.AudioStreamReceiver
import com.airplaytv.airplay.mirror.MirrorCipher
import com.airplaytv.airplay.mirror.MirrorDataServer
import com.airplaytv.airplay.mirror.MirrorSessionListener
import com.airplaytv.airplay.mirror.deriveSessionKey
import com.airplaytv.core.plist.PlistCodec
import java.net.InetAddress

/**
 * The streaming half of one control connection: key exchange, `SETUP` of the
 * session and its streams, and teardown. Nothing here works until
 * [pairingSecret] exists, i.e. until pair-verify has succeeded.
 */
class MirrorSession(
    private val sender: InetAddress,
    private val pairingSecret: () -> ByteArray?,
    private val keyExchange: KeyExchange,
    private val listener: MirrorSessionListener,
    private val audioSink: AudioFrameSink,
    private val log: (String) -> Unit = {},
    musicListener: MusicListener = MusicListener { },
) : AutoCloseable {
    private var sessionKey: ByteArray? = null
    private var timing: TimingClient? = null
    private var video: MirrorDataServer? = null
    private var audio: AudioStreamReceiver? = null
    private var audioIv: ByteArray? = null
    private var volume = 0f
    private val music = MusicTracker(musicListener)

    /** True once the sender has ended the whole session, not just one stream. */
    var finished = false
        private set

    val active: Boolean get() = sessionKey != null

    /** Returns null for requests that are not this session's business. */
    fun handle(request: RtspRequest): RtspResponse? {
        val isKeyExchange = request.method == "POST" && request.uri == "/fp-setup"
        if (!isKeyExchange && request.method !in METHODS && request.uri !in POSTS) return null
        if (pairingSecret() == null) return RtspResponse(470, "Connection Authorization Required")
        return when {
            isKeyExchange -> exchangeKeys(request.body)
            request.method == "SETUP" -> setup(request.body)
            request.method == "RECORD" -> RtspResponse()
                .header("Audio-Latency", "11025").header("Audio-Jack-Status", "connected; type=analog")
            request.method == "GET_PARAMETER" && String(request.body, Charsets.US_ASCII).startsWith("volume") ->
                RtspResponse(body = "volume: $volume\r\n".toByteArray()).header("Content-Type", "text/parameters")
            request.method == "SET_PARAMETER" -> { setParameter(request); RtspResponse() }
            request.method == "FLUSH" -> {
                val sequence = request.header("RTP-Info")?.let { SEQUENCE.find(it) }?.groupValues?.get(1)?.toIntOrNull()
                audio?.flush(sequence)
                music.paused() // until the next frame is heard
                RtspResponse()
            }
            request.method == "TEARDOWN" -> teardown(request.body)
            else -> RtspResponse()
        }
    }

    private fun exchangeKeys(body: ByteArray): RtspResponse {
        val reply = when (body.size) {
            16 -> keyExchange.setup(body)
            164 -> keyExchange.handshake(body)
            else -> null
        } ?: return badRequest()
        return RtspResponse(body = reply).header("Content-Type", "application/octet-stream")
    }

    private fun setup(body: ByteArray): RtspResponse {
        val request = runCatching { PlistCodec.decode(body) }.getOrNull() ?: return badRequest()
        val reply = linkedMapOf<String, Any>()
        log("setup: " + describe(request))

        val wrapped = request["ekey"] as? ByteArray
        if (wrapped != null) {
            val key = keyExchange.unwrap(wrapped) ?: return badRequest()
            val senderPort = (request["timingPort"] as? Number)?.toInt()?.takeIf { it in 1..65535 }
                ?: return badRequest()
            closeStreams()
            audioIv = (request["eiv"] as? ByteArray)?.takeIf { it.size == 16 }
            sessionKey = deriveSessionKey(key, pairingSecret()!!)
            timing = TimingClient(sender, senderPort, log).also { it.start() }
            reply["eventPort"] = 0
            reply["timingPort"] = timing!!.port
        }

        val streams = (request["streams"] as? Array<*>)?.filterIsInstance<Map<*, *>>()
        if (streams != null) {
            val key = sessionKey ?: return RtspResponse(455, "Method Not Valid in This State")
            reply["streams"] = streams.mapNotNull { stream ->
                log("stream opened: type=${stream["type"]} (110 video, 96 audio) " + describe(stream))
                when ((stream["type"] as? Number)?.toInt()) {
                    VIDEO -> openVideo(key, (stream["streamConnectionID"] as? Number)?.toLong() ?: return badRequest())
                    AUDIO -> openAudio(key, stream) ?: return badRequest()
                    else -> null
                }
            }
        }
        if (reply.isEmpty()) return badRequest()
        return RtspResponse(body = PlistCodec.encodeBinary(reply))
            .header("Content-Type", "application/x-apple-binary-plist")
    }

    private fun openVideo(key: ByteArray, connectionId: Long): Map<String, Any> {
        video?.close()
        val server = MirrorDataServer(sender, MirrorCipher(key, connectionId), listener, log)
        video = server
        music.setPicture(true)
        server.start()
        return mapOf("type" to VIDEO, "dataPort" to server.port)
    }

    /** Null when the request is malformed or names a codec we cannot play. */
    private fun openAudio(key: ByteArray, stream: Map<*, *>): Map<String, Any>? {
        fun number(name: String) = (stream[name] as? Number)?.toInt()
        val iv = audioIv ?: return null
        val rate = number("sr") ?: 44100
        val samples = number("spf") ?: 352
        if (rate !in 8000..48000 || samples !in 1..4096) return null
        val format = when (number("ct")) {
            ALAC -> AudioFormat.Alac(
                rate, 2, AlacSpecificConfig(samples, 0, 16, 40, 10, 14, 2, 255, 0, 0, rate).toMagicCookie(),
            )
            // The two fixed AudioSpecificConfigs that senders use: 44.1 kHz stereo.
            AAC_LC -> AudioFormat.Aac(rate, 2, byteArrayOf(0x12, 0x10)).takeIf { rate == 44100 }
            AAC_ELD -> AudioFormat.Aac(rate, 2, byteArrayOf(0xF8.toByte(), 0xE8.toByte(), 0x50, 0x00)).takeIf { rate == 44100 }
            else -> null
        } ?: return null
        audio?.close()
        val sink = object : AudioFrameSink by audioSink {
            override fun onFrame(payload: ByteArray, timestamp: Long) {
                audioSink.onFrame(payload, timestamp)
                music.heard(timestamp)
            }
        }
        val receiver = AudioStreamReceiver(
            sender, number("controlPort")?.takeIf { it in 1..65535 }, key, iv, format, samples, sink, log,
        )
        audio = receiver
        music.start(rate)
        receiver.start()
        return mapOf("type" to AUDIO, "dataPort" to receiver.dataPort, "controlPort" to receiver.controlPort)
    }

    private fun teardown(body: ByteArray): RtspResponse {
        val types = runCatching { PlistCodec.decode(body)["streams"] as? Array<*> }.getOrNull()
            ?.mapNotNull { ((it as? Map<*, *>)?.get("type") as? Number)?.toInt() }
        if (types == null) {
            close()
            finished = true
        } else {
            if (VIDEO in types) { video?.close(); video = null; music.setPicture(false) }
            if (AUDIO in types) { audio?.close(); audio = null; music.stop() }
        }
        return RtspResponse()
    }

    private fun closeStreams() {
        video?.close(); video = null
        audio?.close(); audio = null
        music.stop()
        timing?.close(); timing = null
    }

    override fun close() {
        closeStreams()
        sessionKey = null
    }

    /** Field names, with values only for harmless flags: no keys, names or addresses in the log. */
    private fun describe(fields: Map<*, *>): String = fields.entries.joinToString(" ") { (name, value) ->
        if (value is Boolean || name in LOGGED_VALUES) "$name=$value" else "$name"
    }

    private fun badRequest() = RtspResponse(400, "Bad Request")

    private fun setParameter(request: RtspRequest) {
        val type = request.header("Content-Type").orEmpty().lowercase()
        when {
            type.startsWith("image/") -> music.artwork(request.body.takeIf { type != "image/none" })
            type == "application/x-dmap-tagged" -> DmapTags.parse(request.body)?.let(music::details)
            request.body.size <= MAX_TEXT_PARAMETERS ->
                String(request.body, Charsets.US_ASCII).lines().forEach { setParameter(it.substringBefore(':'), it.substringAfter(':').trim()) }
        }
    }

    private fun setParameter(name: String, value: String) {
        when (name) {
            "volume" -> {
                volume = value.toFloatOrNull()?.takeIf { it.isFinite() } ?: return
                audioSink.onVolume(volume)
            }
            "progress" -> {
                val times = value.split('/').mapNotNull { it.trim().toLongOrNull() }
                if (times.size == 3) music.progress(times[0], times[1], times[2])
            }
        }
    }

    private companion object {
        val SEQUENCE = Regex("""seq=(\d+)""")
        const val ALAC = 2
        const val AAC_LC = 4
        const val AAC_ELD = 8
        const val VIDEO = 110
        const val MAX_TEXT_PARAMETERS = 512
        const val AUDIO = 96
        val LOGGED_VALUES = setOf("ct", "spf", "sr", "audioFormat", "timingProtocol", "osVersion", "sourceVersion", "et")
        val METHODS = setOf("SETUP", "RECORD", "GET_PARAMETER", "SET_PARAMETER", "FLUSH", "TEARDOWN")
        val POSTS = setOf("/feedback", "/audioMode")
    }
}

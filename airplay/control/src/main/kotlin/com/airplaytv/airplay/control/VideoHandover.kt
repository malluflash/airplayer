package com.airplaytv.airplay.control

import com.airplaytv.core.plist.PlistCodec
import java.net.URLDecoder
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicInteger

/**
 * AirPlay video: the sender posts an address over plain HTTP and this receiver
 * plays it, reporting progress when asked. One sender uses several connections,
 * tied together by a session id. One of them is reversed (`/reverse`), so this
 * side can ask the sender for playlists that only it can resolve.
 */
class VideoHandover(
    private val player: VideoPlayer,
    private val deviceId: String,
    private val log: (String) -> Unit = {},
) {
    /** Sends a request down a connection that the sender has reversed. */
    fun interface ReverseChannel {
        fun send(request: ByteArray)
    }

    class Reply(val response: RtspResponse, val close: Boolean = false)

    private val channels = ConcurrentHashMap<String, CompletableFuture<ReverseChannel>>()
    private val pending = ConcurrentHashMap<Int, Pair<String, CompletableFuture<ByteArray>>>()
    private val requestIds = AtomicInteger()

    @Volatile private var activeSession: String? = null
    @Volatile private var activeItem: String? = null

    fun owns(request: RtspRequest): Boolean = request.uri.substringBefore('?') in PATHS

    /** Null for requests that have nothing to do with video. `/reverse` is the server's to answer. */
    fun handle(request: RtspRequest): Reply? {
        val path = request.uri.substringBefore('?')
        val session = request.header("X-Apple-Session-ID")
        // Another sender has taken over: this one may no longer steer, and hanging up tells it so.
        if (isReplaced(session)) {
            when (request.method to path) {
                "GET" to "/playback-info" -> return Reply(RtspResponse(), close = true)
                "POST" to "/scrub", "POST" to "/rate", "POST" to "/stop" -> return Reply(RtspResponse())
            }
        }
        return when (request.method to path) {
            "GET" to "/server-info" -> Reply(plist(serverInfo()))
            "POST" to "/play" -> Reply(play(request, session))
            "POST" to "/action" -> Reply(action(request, session))
            "POST" to "/scrub" -> {
                query(request, "position")?.let { player.seekTo(it.coerceAtLeast(0.0)) }
                Reply(RtspResponse())
            }
            "GET" to "/scrub" -> Reply(position())
            "POST" to "/rate" -> { query(request, "value")?.let(player::setRate); Reply(RtspResponse()) }
            "POST" to "/stop" -> { stop(); Reply(RtspResponse()) }
            "GET" to "/playback-info" -> playbackInfo()
            "PUT" to "/setProperty" -> { if (!isReplaced(session)) property(request); Reply(plist(mapOf("errorCode" to 0))) }
            "POST" to "/getProperty", "GET" to "/getProperty" -> Reply(RtspResponse())
            // A FairPlay variant for protected videos, which this receiver cannot play.
            "POST" to "/fp-setup2" -> Reply(RtspResponse(421, "Misdirected Request"))
            else -> null
        }
    }

    private fun isReplaced(session: String?): Boolean = activeSession.let { it != null && it != session }

    fun attachReverse(session: String, channel: ReverseChannel) {
        val waiting = channels.computeIfAbsent(session) { CompletableFuture() }
        if (!waiting.complete(channel)) channels[session] = CompletableFuture.completedFuture(channel)
    }

    /** True when the session that is playing has lost its reverse channel. */
    fun detachReverse(session: String, channel: ReverseChannel): Boolean {
        val current = channels[session] ?: return false
        if (current.getNow(null) !== channel) return false
        channels.remove(session, current)
        return session == activeSession
    }

    /** Stops playback if the sender really is gone rather than reconnecting. */
    fun stopIfAbandoned(session: String) {
        if (session == activeSession && channels[session]?.isDone != true) {
            log("video sender went away")
            stop()
        }
    }

    fun stop() {
        activeSession = null
        activeItem = null
        player.stop()
    }

    private fun play(request: RtspRequest, session: String?): RtspResponse {
        val fields = parameters(request)
        val url = fields["Content-Location"] as? String ?: return badRequest()
        return start(url, fields, session)
    }

    private fun start(url: String, fields: Map<String, Any?>, session: String?): RtspResponse {
        val scheme = url.substringBefore(':', "").lowercase()
        if (scheme.isEmpty() || scheme in LOCAL_SCHEMES) return badRequest()
        val video = HandedOverVideo(url, (fields["Start-Position-Seconds"] as? Number)?.toDouble() ?: 0.0, { address ->
            fetch(session ?: throw SenderFetchException("no session"), address)
        }, title = (fields["title"] ?: fields["itemTitle"])?.toString()?.trim()?.take(200)?.ifEmpty { null })
        activeSession = session
        activeItem = fields["uuid"] as? String
        // Never the address itself: it says what is being watched.
        log("video handed over by ${fields["clientProcName"] ?: "an app"}: " + if (video.isPrivate) "playlists via the phone" else "$scheme address")
        log("video fields: ${fields.keys.sorted()}") // names only
        player.play(video)
        return RtspResponse()
    }

    private fun property(request: RtspRequest) {
        val name = request.uri.substringAfter('?', "")
        val value = parameters(request)["value"]
        log("video property: ${name.take(40)}")
        if (name != "selectedMediaArray") return
        val choices = (value as? Array<*>)?.filterIsInstance<Map<*, *>>() ?: return
        fun choice(kinds: Set<String?>) = choices.firstOrNull { it["MediaSelectionGroupMediaType"] as? String in kinds }
        // Which of the two names is used depends on the sender.
        fun Map<*, *>.language() = listOf("MediaSelectionOptionsUnicodeLanguageIdentifier", "MediaSelectionOptionsLanguageCode")
            .firstNotNullOfOrNull { (this[it] as? String)?.takeIf { tag -> tag.isNotBlank() && tag != "und" } }
        val audio = choice(setOf(null, "soun"))?.language() // some senders leave the kind out, and then it is the sound
        val subtitles = choice(setOf("sbtl", "clcp", "text"))?.let { it.language() ?: "" }
        log("chosen on the phone: sound $audio, subtitles ${subtitles?.ifEmpty { "off" }}")
        if (audio != null || subtitles != null) player.preferLanguages(audio, subtitles)
    }

    private fun action(request: RtspRequest, session: String?): RtspResponse {
        val body = parameters(request)
        val params = body["params"] as? Map<*, *> ?: return badRequest()
        val item = (params["item"] as? Map<*, *>)?.entries?.associate { it.key.toString() to it.value }
        when (val type = body["type"]) {
            "unhandledURLResponse" -> answer(params)
            "playlistRemove" -> if (!isReplaced(session) && item?.get("uuid") == activeItem) stop()
            "playlistInsert" -> {
                val url = item?.get("Content-Location") as? String ?: return badRequest()
                return start(url, item, session)
            }
            else -> log("video action ignored: $type")
        }
        return RtspResponse()
    }

    private fun answer(params: Map<*, *>) {
        val id = (params["FCUP_Response_RequestID"] as? Number)?.toInt()
        val url = params["FCUP_Response_URL"] as? String
        val waiting = (id?.let(pending::get) ?: pending.values.firstOrNull { it.first == url })?.second ?: return
        val status = (params["FCUP_Response_StatusCode"] as? Number)?.toInt() ?: 200
        val data = params["FCUP_Response_Data"] as? ByteArray
        if (data != null && status in 0..299) waiting.complete(data)
        else waiting.completeExceptionally(SenderFetchException("the phone answered $status", status))
    }

    /** One at a time, as senders expect. Playlists come back in ordinary form. */
    @Synchronized
    private fun fetch(session: String, url: String): ByteArray {
        val id = requestIds.incrementAndGet()
        val result = CompletableFuture<ByteArray>()
        try {
            val channel = channels.computeIfAbsent(session) { CompletableFuture() }.get(CHANNEL_TIMEOUT_S, TimeUnit.SECONDS)
            pending[id] = url to result
            channel.send(fetchRequest(session, url, id))
            val data = result.get(FETCH_TIMEOUT_S, TimeUnit.SECONDS)
            val isPlaylist = data.size >= 7 && String(data, 0, 7, Charsets.US_ASCII) == "#EXTM3U"
            log("playlist $id received from the phone: ${data.size} bytes")
            return if (isPlaylist) CondensedPlaylist.expand(String(data)).toByteArray() else data
        } catch (e: TimeoutException) {
            throw SenderFetchException("the phone did not answer")
        } catch (e: java.util.concurrent.ExecutionException) {
            val status = (e.cause as? SenderFetchException)?.status
            // YouTube's format number says which version was refused, and nothing about the video.
            log("playlist $id refused by the phone: $status, format ${FORMAT.find(url)?.groupValues?.get(1) ?: "unknown"}")
            throw SenderFetchException(e.cause?.message ?: "failed", status)
        } finally {
            pending.remove(id)
        }
    }

    private fun fetchRequest(session: String, url: String, id: Int): ByteArray {
        val body = PlistCodec.encodeXml(
            mapOf(
                "sessionID" to 1,
                "type" to "unhandledURLRequest",
                "request" to mapOf(
                    "FCUP_Response_ClientInfo" to 1,
                    "FCUP_Response_ClientRef" to 40030004,
                    "FCUP_Response_RequestID" to id,
                    "FCUP_Response_URL" to url,
                    "sessionID" to 1,
                    "FCUP_Response_Headers" to mapOf(
                        "X-Playback-Session-Id" to session,
                        // Senders vary their playlists by player; this is one that they are known to serve.
                        "User-Agent" to "AppleCoreMedia/1.0.0.11B554a (Apple TV; U; CPU OS 7_0_4 like Mac OS X; en_us",
                    ),
                ),
            ),
        ).toByteArray()
        val head = "POST /event HTTP/1.1\r\nX-Apple-Session-ID: $session\r\n" +
            "Content-Type: $XML_PLIST\r\nContent-Length: ${body.size}\r\n\r\n"
        return head.toByteArray() + body
    }

    private fun playbackInfo(): Reply {
        val s = player.status() ?: return Reply(plist(mapOf("readyToPlay" to false)))
        // Hanging up is how a receiver tells the sender that the video is over.
        if (s.ended) { activeSession = null; return Reply(RtspResponse(), close = true) }
        if (!s.ready) return Reply(plist(mapOf("readyToPlay" to false)))
        fun range(start: Double, end: Double) = listOf(mapOf("start" to start, "duration" to (end - start).coerceAtLeast(0.0)))
        return Reply(
            plist(
                mapOf(
                    "duration" to s.durationSeconds,
                    "position" to s.positionSeconds,
                    "rate" to s.rate,
                    "readyToPlay" to true,
                    "playbackBufferEmpty" to s.stalled,
                    "playbackBufferFull" to false,
                    "playbackLikelyToKeepUp" to !s.stalled,
                    "loadedTimeRanges" to range(s.positionSeconds, s.bufferedSeconds),
                    "seekableTimeRanges" to range(0.0, s.durationSeconds),
                ),
            ),
        )
    }

    private fun position(): RtspResponse {
        val s = player.status()
        return RtspResponse(body = "duration: ${s?.durationSeconds ?: 0.0}\nposition: ${s?.positionSeconds ?: 0.0}\n".toByteArray())
            .header("Content-Type", "text/parameters")
    }

    private fun serverInfo() = mapOf(
        "deviceid" to deviceId, "macAddress" to deviceId, "features" to 0x27F, "model" to "AppleTV3,2",
        "osBuildVersion" to "12B435", "protovers" to "1.0", "srcvers" to "220.68", "vv" to 2,
    )

    /** Bodies come as a property list, or from older apps as `Name: value` lines. */
    private fun parameters(request: RtspRequest): Map<String, Any?> =
        if (request.header("Content-Type")?.contains("text/parameters") == true) {
            String(request.body).lines().filter { ':' in it }.associate { it.substringBefore(':').trim() to it.substringAfter(':').trim() }
        } else {
            runCatching { PlistCodec.decode(request.body) }.getOrNull().orEmpty()
        }

    private fun query(request: RtspRequest, name: String): Double? =
        request.uri.substringAfter('?', "").split('&').firstOrNull { it.startsWith("$name=") }
            ?.let { URLDecoder.decode(it.substringAfter('='), "UTF-8").toDoubleOrNull() }?.takeIf { it.isFinite() }

    private fun plist(fields: Map<String, Any>) =
        RtspResponse(body = PlistCodec.encodeXml(fields).toByteArray()).header("Content-Type", XML_PLIST)

    private fun badRequest() = RtspResponse(400, "Bad Request")

    private companion object {
        val PATHS = setOf(
            "/server-info", "/reverse", "/play", "/action", "/scrub", "/rate", "/stop",
            "/playback-info", "/setProperty", "/getProperty", "/fp-setup2",
        )
        const val XML_PLIST = "text/x-apple-plist+xml"
        val FORMAT = Regex("""/itag/(\d+)""")
        const val CHANNEL_TIMEOUT_S = 5L
        const val FETCH_TIMEOUT_S = 15L

        /** A sender must not be able to make the TV open its own files. */
        val LOCAL_SCHEMES = setOf("file", "content", "asset", "data", "android.resource", "rawresource", "jar", "intent")
    }
}

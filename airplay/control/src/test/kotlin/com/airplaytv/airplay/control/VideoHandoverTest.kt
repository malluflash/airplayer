package com.airplaytv.airplay.control

import com.airplaytv.airplay.pairing.ReceiverKeyPair
import com.airplaytv.core.plist.PlistCodec
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.DataInputStream
import java.net.Socket
import java.util.concurrent.CompletableFuture
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

class VideoHandoverTest {
    private class FakePlayer : VideoPlayer {
        val events = LinkedBlockingQueue<Any>()
        @Volatile var current: VideoStatus? = null
        override fun play(video: HandedOverVideo) { events += video }
        override fun seekTo(seconds: Double) { events += "seek $seconds" }
        override fun setRate(rate: Double) { events += "rate $rate" }
        override fun stop() { events += "stop" }
        override fun preferLanguages(audio: String?, subtitles: String?) { events += (audio to subtitles) }
        override fun status() = current
        fun next(): Any = events.poll(8, TimeUnit.SECONDS) ?: error("no event")
    }

    private val player = FakePlayer()
    private var pin = false
    private val server = AirPlayControlServer(
        0, { ByteArray(0) }, ReceiverKeyPair.generate(), { FakeKeyExchange() }, RecordingListener(), RecordingSink(),
        VideoHandover(player, "AA:BB:CC:DD:EE:FF"), pinRequired = { pin },
    ).apply { start() }
    private val open = mutableListOf<Socket>()

    @After fun close() { open.forEach { it.close() }; server.stop() }

    private inner class Connection(private val session: String = "S1") {
        val socket = Socket("127.0.0.1", server.boundPort!!).apply { soTimeout = 8000 }.also { open += it }
        private val input = DataInputStream(socket.getInputStream())

        fun send(line: String, body: ByteArray = ByteArray(0), type: String = "application/x-apple-binary-plist"): Pair<String, ByteArray> {
            socket.getOutputStream().write(
                "$line HTTP/1.1\r\nX-Apple-Session-ID: $session\r\nContent-Type: $type\r\nContent-Length: ${body.size}\r\n\r\n".toByteArray() + body,
            )
            return read()
        }

        @Suppress("DEPRECATION")
        fun read(): Pair<String, ByteArray> {
            val lines = generateSequence { input.readLine() }.takeWhile { it.isNotEmpty() }.toList()
            val size = lines.firstOrNull { it.startsWith("Content-Length") }?.substringAfter(": ")?.toInt() ?: 0
            return lines[0] to ByteArray(size).also(input::readFully)
        }

        fun acknowledge() = socket.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: 0\r\n\r\n".toByteArray())
    }

    private fun plist(vararg fields: Pair<String, Any>) = PlistCodec.encodeBinary(mapOf(*fields))

    @Test fun `private playlists are fetched back through the phone and expanded`() {
        val reverse = Connection()
        assertEquals("HTTP/1.1 101 Switching Protocols", reverse.send("POST /reverse").first)
        val main = Connection()
        val url = "mlhls://localhost/x/master.m3u8"
        assertEquals("HTTP/1.1 200 OK", main.send("POST /play", plist("Content-Location" to url, "Start-Position-Seconds" to 12.5, "uuid" to "U")).first)
        val video = player.next() as HandedOverVideo
        assertEquals(12.5, video.startSeconds, 0.0)
        assertTrue(video.isPrivate)

        repeat(2) { round -> // more than one request must work over the same reversed connection
            val result = CompletableFuture.supplyAsync { String(video.fetchFromSender(url)) }
            val (line, body) = reverse.read()
            assertEquals("POST /event HTTP/1.1", line)
            val asked = PlistCodec.decode(body)["request"] as Map<*, *>
            assertEquals(url, asked["FCUP_Response_URL"])
            reverse.acknowledge()
            val answer = plist(
                "type" to "unhandledURLResponse",
                "params" to mapOf(
                    "FCUP_Response_RequestID" to asked["FCUP_Response_RequestID"]!!, "FCUP_Response_URL" to url,
                    "FCUP_Response_StatusCode" to 200, "FCUP_Response_Data" to "#EXTM3U\nround$round\n".toByteArray(),
                ),
            )
            assertEquals("HTTP/1.1 200 OK", main.send("POST /action", answer).first)
            assertEquals("#EXTM3U\nround$round\n", result.get(5, TimeUnit.SECONDS))
        }
    }

    @Test fun `a refused playlist reports the phone's status`() {
        val reverse = Connection().apply { send("POST /reverse") }
        val main = Connection()
        main.send("POST /play", plist("Content-Location" to "mlhls://localhost/master.m3u8"))
        val video = player.next() as HandedOverVideo
        val status = CompletableFuture.supplyAsync {
            try { video.fetchFromSender("mlhls://localhost/v.m3u8"); null } catch (e: SenderFetchException) { e.status }
        }
        val asked = PlistCodec.decode(reverse.read().second)["request"] as Map<*, *>
        main.send("POST /action", plist("type" to "unhandledURLResponse", "params" to mapOf(
            "FCUP_Response_RequestID" to asked["FCUP_Response_RequestID"]!!, "FCUP_Response_StatusCode" to 404)))
        assertEquals(404, status.get(5, TimeUnit.SECONDS))
    }

    @Test fun `controls and progress`() {
        val main = Connection()
        main.send("POST /play", "Content-Location: https://example.com/a.mp4\r\nStart-Position: 0\r\n".toByteArray(), "text/parameters")
        assertEquals("https://example.com/a.mp4", (player.next() as HandedOverVideo).url)
        assertEquals(false, PlistCodec.decode(main.send("GET /playback-info").second)["readyToPlay"])
        main.send("POST /scrub?position=30.5"); assertEquals("seek 30.5", player.next())
        main.send("POST /rate?value=0.000000"); assertEquals("rate 0.0", player.next())
        player.current = VideoStatus(100.0, 30.5, 60.0, 1.0, ready = true, stalled = false, ended = false)
        val info = PlistCodec.decode(main.send("GET /playback-info").second)
        assertEquals(listOf(100.0, 30.5, 1.0, true), listOf("duration", "position", "rate", "readyToPlay").map(info::get))
        main.send("POST /stop"); assertEquals("stop", player.next())
    }

    @Test fun `the TV's own files and PIN-protected receivers are off limits`() {
        val main = Connection()
        for (url in listOf("file:///data/x.mp4", "content://x/y", "/etc/hosts")) {
            assertEquals("HTTP/1.1 400 Bad Request", main.send("POST /play", plist("Content-Location" to url)).first)
        }
        pin = true
        assertTrue(main.send("POST /play", plist("Content-Location" to "https://example.com/a.mp4")).first.contains("470"))
        assertTrue(main.send("POST /reverse").first.contains("470"))
        assertNull(player.events.poll())
    }

    @Test fun `titles and languages chosen on the phone are passed on`() {
        val main = Connection()
        main.send("POST /play", plist("Content-Location" to "https://example.com/a.mp4", "title" to " A film "))
        assertEquals("A film", (player.next() as HandedOverVideo).title)
        val choices = listOf(
            mapOf("MediaSelectionGroupMediaType" to "soun", "MediaSelectionOptionsUnicodeLanguageIdentifier" to "ml"),
            mapOf("MediaSelectionGroupMediaType" to "sbtl", "MediaSelectionOptionsUnicodeLanguageIdentifier" to "en"),
        )
        assertEquals("HTTP/1.1 200 OK", main.send("PUT /setProperty?selectedMediaArray", plist("value" to choices)).first)
        assertEquals("ml" to "en", player.next())
        val fromYouTube = listOf(
            mapOf("MediaSelectionGroupMediaType" to "sbtl"),
            mapOf("MediaSelectionGroupMediaType" to "soun", "MediaSelectionOptionsLanguageCode" to "hi"),
        )
        main.send("PUT /setProperty?selectedMediaArray", plist("value" to fromYouTube))
        assertEquals("no subtitles", "hi" to "", player.next())
        main.send("PUT /setProperty?selectedMediaArray", plist("value" to "nonsense"))
        main.send("PUT /setProperty?actionAtItemEnd", plist("value" to 1))
        assertNull(player.events.poll())
    }

    @Test fun `a sender that was replaced cannot disturb the new video`() {
        val old = Connection("OLD")
        val new = Connection("NEW")
        for (sender in listOf(old, new)) {
            sender.send("POST /play", plist("Content-Location" to "https://example.com/a.mp4", "uuid" to "same"))
            player.next()
        }
        old.send("POST /rate?value=0")
        old.send("POST /scrub?position=5")
        old.send("POST /action", plist("type" to "playlistRemove", "params" to mapOf("item" to mapOf("uuid" to "same"))))
        old.send("POST /stop")
        assertNull(player.events.poll())
        assertEquals(0, old.send("GET /playback-info").second.size)
        assertEquals(-1, old.socket.getInputStream().read()) // hung up
        new.send("POST /stop")
        assertEquals("stop", player.next())
    }

    @Test fun `playback stops when the phone disappears`() {
        val reverse = Connection().apply { send("POST /reverse") }
        Connection().send("POST /play", plist("Content-Location" to "https://example.com/a.mp4"))
        player.next()
        reverse.socket.close()
        assertEquals("stop", player.next())
    }

    @Test fun `condensed playlists expand and ordinary ones are untouched`() {
        val condensed = """
            #EXTM3U
            #YT-EXT-CONDENSED-URL:BASE-URI="https://v.example/videoplayback/id/1",PARAMS="sq,lmt,file",PREFIX="s/"
            #EXT-X-TARGETDURATION:5
            #EXTINF:5.0,
            s/0/171/seg.ts
            #EXTINF:4.0,
            s/1/172/a/b.ts
            #EXT-X-ENDLIST
        """.trimIndent()
        assertEquals(
            listOf("https://v.example/videoplayback/id/1/sq/0/lmt/171/file/seg.ts", "https://v.example/videoplayback/id/1/sq/1/lmt/172/file/a/b.ts"),
            CondensedPlaylist.expand(condensed).lines().filter { !it.startsWith("#") },
        )
        assertEquals("#EXTM3U\na.ts\n", CondensedPlaylist.expand("#EXTM3U\na.ts\n"))
    }
}

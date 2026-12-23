package com.airplaytv.mediapipeline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VideoTracksTest {
    @Test fun `titles are read from the standard tag only`() {
        val tag = """#EXT-X-SESSION-DATA:DATA-ID="com.apple.hls.title",LANGUAGE="en",VALUE="A film, part 2""""
        assertEquals("A film, part 2", playlistTitle(listOf("#EXT-X-VERSION:6", tag)))
        assertNull(playlistTitle(listOf("""#EXT-X-SESSION-DATA:DATA-ID="com.example.rating",VALUE="5"""")))
        assertNull(playlistTitle(emptyList()))
    }

    @Test fun `qualities go by their usual names`() {
        assertEquals(1080, lines(1920, 1080))
        assertEquals("a wide film", 1080, lines(1920, 804))
        assertEquals("an upright video", 720, lines(720, 1280))
        assertEquals(480, lines(854, 480))
        assertEquals(360, lines(480, 360))
        assertNull(lines(-1, -1))
    }

    @Test fun `the size of the panel is read only when it makes sense`() {
        assertEquals(3840 to 2160, parsePanelSize("3840x2160"))
        for (bad in listOf(null, "", "3840", "0x0", "axb", "3840x2160x3")) assertNull(parsePanelSize(bad))
    }

    @Test fun `4K comes from the codec that has it`() {
        val versions = listOf(Version(0, 1080, "avc", true), Version(1, 1080, "vp9", false), Version(2, 2160, "vp9", false))
        assertEquals(listOf(2160 to listOf(2), 1080 to listOf(0)), byQuality(versions))
    }

    @Test fun `each quality keeps to the codec that is playing`() {
        val versions = listOf(
            Version(0, 360, "avc", false), Version(1, 720, "avc", false), Version(2, 720, "vp9", true),
            Version(3, 1080, "vp9", false), Version(4, 720, "vp9", false), Version(5, null, "avc", false),
        )
        assertEquals(listOf(1080 to listOf(3), 720 to listOf(2, 4), 360 to listOf(0)), byQuality(versions))
    }

    @Test fun `a remembered quality falls to the closest below, or the lowest`() {
        val options = listOf(null, 1080, 480, 240).map { TrackOption("$it", false, TrackKind.QUALITY, 0, it) }
        assertEquals(480, closest(options, 720)!!.lines)
        assertEquals(240, closest(options, 144)!!.lines)
        assertNull(closest(emptyList(), 720))
    }

    @Test fun `tracks are named by label, then language, then number`() {
        assertEquals("Director", trackName("Director", "en", 1))
        assertEquals("English", trackName(null, "en", 1))
        assertEquals("Track 2", trackName(" ", "und", 2))
    }
}

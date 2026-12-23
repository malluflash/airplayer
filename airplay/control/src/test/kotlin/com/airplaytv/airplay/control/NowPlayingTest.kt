package com.airplaytv.airplay.control

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NowPlayingTest {
    private var now = 0L
    private var told: NowPlaying? = null
    private var tells = 0
    private val music = MusicTracker({ told = it; tells++ }, { now })

    private fun song(title: String, album: String = "One") = music.details(mapOf("minm" to title, "asal" to album))

    @Test fun `the frames being played move the song along, over the wrap of RTP time`() {
        music.start(44100)
        song("A")
        val start = 0xFFFFFFFFL - 44_099 // one second before the counter wraps
        music.progress(start, start, (start + 44_100L * 60) and 0xFFFFFFFFL)
        assertEquals(60.0, told!!.durationSeconds, 0.001)
        music.heard(44_100) // two seconds in
        assertTrue(told!!.playing)
        assertEquals(2.0, told!!.positionSeconds, 0.001)
        val before = tells
        music.heard(44_200)
        assertEquals("told about once a second", before, tells)
        now += 1_000
        music.heard(44_100L * 200)
        assertEquals("never past the end", 60.0, told!!.positionSeconds, 0.001)
        music.paused()
        assertEquals(false, told!!.playing)
    }

    @Test fun `a cover goes when its album does, unless a new one came`() {
        music.start(44100)
        song("A"); music.artwork(byteArrayOf(1))
        now += 60_000; song("B")
        now += 6_000; music.heard(0)
        assertNotNull("same album", told!!.artwork)
        song("C", album = "Two"); now += 1_000; music.artwork(byteArrayOf(2))
        now += 6_000; music.heard(0)
        assertEquals(2, told!!.artwork!!.bytes[0].toInt())
        now += 60_000; song("D", album = "Three")
        now += 6_000; music.heard(0)
        assertNull(told!!.artwork)
    }

    @Test fun `sound without a title is not music`() {
        music.start(44100); music.heard(0); music.stop()
        assertEquals(0, tells)
    }

    @Test fun `malformed song details are refused`() {
        assertNull(DmapTags.parse(ByteArray(0)))
        assertNull(DmapTags.parse("minm".toByteArray() + byteArrayOf(0, 0, 0, 0)))
        assertNull(DmapTags.parse("mlit".toByteArray() + byteArrayOf(0x7F, -1, -1, -1)))
        assertNull(DmapTags.parse("mlit".toByteArray() + byteArrayOf(-1, -1, -1, -1, 1)))
        assertNull(DmapTags.parse("mlit".toByteArray() + byteArrayOf(0, 0, 0, 9) + "minm".toByteArray() + byteArrayOf(0, 0, 0, 5, 65)))
    }
}

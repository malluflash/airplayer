package com.airplaytv.airplay.control

import com.airplaytv.airplay.audio.AudioFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SdpAudioFormatParserTest {

    @Test
    fun `parses an AppleLossless announce body into an Alac format`() {
        val sdp = """
            v=0
            o=iTunes 3 0 IN IP4 192.168.1.10
            s=iTunes
            c=IN IP4 192.168.1.20
            t=0 0
            m=audio 0 RTP/AVP 96
            a=rtpmap:96 AppleLossless
            a=fmtp:96 4096 0 16 40 10 14 2 255 0 0 44100
        """.trimIndent()

        val format = SdpAudioFormatParser.parse(sdp)

        assertTrue(format is AudioFormat.Alac)
        format as AudioFormat.Alac
        assertEquals(44100, format.sampleRate)
        assertEquals(2, format.channelCount)
        assertEquals(24, format.magicCookie.size)
    }

    @Test
    fun `falls back to PCM when the codec isn't recognized`() {
        val sdp = """
            v=0
            m=audio 0 RTP/AVP 96
            a=rtpmap:96 L16/44100/2
        """.trimIndent()

        val format = SdpAudioFormatParser.parse(sdp)

        assertTrue(format is AudioFormat.Pcm)
        assertEquals(44100, format.sampleRate)
        assertEquals(2, format.channelCount)
    }
}

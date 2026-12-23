package com.airplaytv.airplay.control

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class RtspMessageCodecTest {

    @Test
    fun `parses a request line, headers and body`() {
        val raw = "ANNOUNCE rtsp://192.168.1.5/1 RTSP/1.0\r\n" +
            "CSeq: 2\r\n" +
            "Content-Type: application/sdp\r\n" +
            "Content-Length: 5\r\n" +
            "\r\n" +
            "hello"
        val request = RtspMessageCodec.readRequest(ByteArrayInputStream(raw.toByteArray(Charsets.US_ASCII)))

        checkNotNull(request)
        assertEquals("ANNOUNCE", request.method)
        assertEquals("rtsp://192.168.1.5/1", request.uri)
        assertEquals("2", request.header("cseq"))
        assertEquals("application/sdp", request.header("Content-Type"))
        assertArrayEquals("hello".toByteArray(Charsets.US_ASCII), request.body)
    }

    @Test
    fun `returns null at end of stream`() {
        val request = RtspMessageCodec.readRequest(ByteArrayInputStream(ByteArray(0)))
        assertNull(request)
    }

    @Test
    fun `writes a response with CSeq echoed and Content-Length computed`() {
        val output = ByteArrayOutputStream()
        val response = RtspResponse().header("Transport", "RTP/AVP/UDP;server_port=6000")

        RtspMessageCodec.writeResponse(output, cseq = "3", response = response)

        val text = output.toString(Charsets.US_ASCII.name())
        assertEquals(
            "RTSP/1.0 200 OK\r\n" +
                "CSeq: 3\r\n" +
                "Transport: RTP/AVP/UDP;server_port=6000\r\n" +
                "Content-Length: 0\r\n" +
                "\r\n",
            text,
        )
    }

    @Test
    fun `logged addresses keep only the path`() {
        assertEquals("/123", "rtsp://[fe80::1]/123".withoutAddress())
        assertEquals("/", "rtsp://192.168.1.5".withoutAddress())
        assertEquals("/rate", "/rate?value=1.0".withoutAddress())
        assertEquals("*", "*".withoutAddress())
    }
}

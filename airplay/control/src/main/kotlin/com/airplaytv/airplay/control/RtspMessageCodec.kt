package com.airplaytv.airplay.control

import java.io.InputStream
import java.io.OutputStream

/** Reads and writes the RTSP/1.0-over-TCP framing RAOP senders use: request-line, headers, CRLF, then an optional body. */
object RtspMessageCodec {

    const val HTTP = "HTTP/1.1"
    const val RTSP = "RTSP/1.0"
    private const val MAX_BODY = 8 * 1024 * 1024

    fun readRequest(input: InputStream): RtspRequest? {
        val requestLine = readLine(input) ?: return null
        if (requestLine.isBlank()) return null
        val parts = requestLine.split(" ")
        require(parts.size >= 2) { "malformed request line: $requestLine" }
        val method = parts[0]
        val uri = parts[1]

        val headers = linkedMapOf<String, String>()
        while (true) {
            val line = readLine(input) ?: break
            if (line.isEmpty()) break
            val idx = line.indexOf(':')
            if (idx <= 0) continue
            headers[line.substring(0, idx).trim()] = line.substring(idx + 1).trim()
        }

        val contentLength = headers.entries
            .firstOrNull { it.key.equals("Content-Length", ignoreCase = true) }
            ?.value?.toIntOrNull() ?: 0
        require(contentLength <= MAX_BODY) { "body too large: $contentLength" }
        val body = if (contentLength > 0) input.readExactly(contentLength) else ByteArray(0)

        return RtspRequest(method, uri, headers, body, protocol = if (parts.getOrNull(2) == HTTP) HTTP else RTSP)
    }

    fun writeResponse(output: OutputStream, cseq: String?, response: RtspResponse, protocol: String = RTSP) {
        val builder = StringBuilder()
        builder.append("$protocol ${response.statusCode} ${response.statusText}\r\n")
        cseq?.let { builder.append("CSeq: $it\r\n") }
        for ((key, value) in response.headers) {
            builder.append("$key: $value\r\n")
        }
        if (response.statusCode != 101) builder.append("Content-Length: ${response.body.size}\r\n")
        builder.append("\r\n")
        output.write(builder.toString().toByteArray(Charsets.US_ASCII))
        if (response.body.isNotEmpty()) output.write(response.body)
        output.flush()
    }

    private fun readLine(input: InputStream): String? {
        val line = StringBuilder()
        var previousWasCr = false
        while (true) {
            val byte = input.read()
            if (byte == -1) return if (line.isEmpty()) null else line.toString()
            val char = byte.toChar()
            if (previousWasCr && char == '\n') {
                return line.substring(0, line.length - 1)
            }
            line.append(char)
            previousWasCr = char == '\r'
        }
    }

    private fun InputStream.readExactly(n: Int): ByteArray {
        val buffer = ByteArray(n)
        var read = 0
        while (read < n) {
            val count = read(buffer, read, n - read)
            if (count == -1) break
            read += count
        }
        return if (read == n) buffer else buffer.copyOf(read)
    }
}

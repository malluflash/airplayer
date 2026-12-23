package com.airplaytv.airplay.mirror

import java.io.InputStream

data class HttpRequest(val method: String, val path: String, val headers: Map<String, String>, val body: ByteArray)

/**
 * Minimal HTTP/1.1 request-line+headers+body parser for the screen-mirroring
 * port (7100), which per spec is plain HTTP, not RTSP -- see
 * https://openairplay.github.io/airplay-spec/screen_mirroring/http_requests.html.
 * `POST /stream`'s body is immediately followed on the same connection by
 * the raw mirror stream, so this only ever reads exactly one request per
 * connection.
 */
object HttpRequestReader {

    fun read(input: InputStream): HttpRequest? {
        val requestLine = readLine(input) ?: return null
        if (requestLine.isBlank()) return null
        val parts = requestLine.split(" ")
        require(parts.size >= 2) { "malformed request line: $requestLine" }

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
        val body = if (contentLength > 0) input.readExactlyOrNull(contentLength) ?: return null else ByteArray(0)

        return HttpRequest(parts[0], parts[1], headers, body)
    }

    private fun readLine(input: InputStream): String? {
        val line = StringBuilder()
        var previousWasCr = false
        while (true) {
            val byte = input.read()
            if (byte == -1) return if (line.isEmpty()) null else line.toString()
            val char = byte.toChar()
            if (previousWasCr && char == '\n') return line.substring(0, line.length - 1)
            line.append(char)
            previousWasCr = char == '\r'
        }
    }

    private fun InputStream.readExactlyOrNull(n: Int): ByteArray? {
        val buffer = ByteArray(n)
        var read = 0
        while (read < n) {
            val count = read(buffer, read, n - read)
            if (count == -1) return null
            read += count
        }
        return buffer
    }
}

package com.airplaytv.airplay.control

data class RtspRequest(
    val method: String,
    val uri: String,
    val headers: Map<String, String>,
    val body: ByteArray,
    val protocol: String = "RTSP/1.0",
) {
    fun header(name: String): String? = headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value
}

data class RtspResponse(
    val statusCode: Int = 200,
    val statusText: String = "OK",
    val headers: MutableMap<String, String> = linkedMapOf(),
    val body: ByteArray = ByteArray(0),
) {
    fun header(name: String, value: String): RtspResponse = apply { headers[name] = value }
}

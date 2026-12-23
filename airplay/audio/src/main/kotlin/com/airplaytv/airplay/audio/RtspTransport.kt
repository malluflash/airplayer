package com.airplaytv.airplay.audio

/** The `Transport` header exchanged during RAOP `SETUP`, e.g. "RTP/AVP/UDP;unicast;control_port=6001;timing_port=6002". */
data class RtspTransport(
    val clientControlPort: Int? = null,
    val clientTimingPort: Int? = null,
    val serverPort: Int? = null,
    val serverControlPort: Int? = null,
    val serverTimingPort: Int? = null,
) {
    fun toHeaderValue(): String {
        val parts = mutableListOf("RTP/AVP/UDP", "unicast", "mode=record")
        serverPort?.let { parts += "server_port=$it" }
        serverControlPort?.let { parts += "control_port=$it" }
        serverTimingPort?.let { parts += "timing_port=$it" }
        return parts.joinToString(";")
    }

    companion object {
        fun parse(headerValue: String): RtspTransport {
            var controlPort: Int? = null
            var timingPort: Int? = null
            for (part in headerValue.split(";")) {
                val key = part.substringBefore("=").trim()
                val value = part.substringAfter("=", "")
                when (key) {
                    "control_port" -> controlPort = value.toIntOrNull()
                    "timing_port" -> timingPort = value.toIntOrNull()
                }
            }
            return RtspTransport(clientControlPort = controlPort, clientTimingPort = timingPort)
        }
    }
}

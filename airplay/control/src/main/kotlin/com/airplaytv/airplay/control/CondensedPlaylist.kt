package com.airplaytv.airplay.control

/**
 * YouTube shortens its media playlists: a header gives a base address, a list
 * of parameter names and a marker, and each segment line is the marker plus
 * the values alone. This restores ordinary addresses. Other playlists pass
 * through unchanged.
 */
object CondensedPlaylist {
    private const val TAG = "#YT-EXT-CONDENSED-URL"

    fun expand(playlist: String): String {
        val lines = playlist.lines()
        val header = lines.take(5).firstOrNull { it.startsWith(TAG) } ?: return playlist
        fun attribute(name: String) = Regex("""\b$name="([^"]*)"""").find(header)?.groupValues?.get(1)
        val base = attribute("BASE-URI") ?: return playlist
        val prefix = attribute("PREFIX") ?: return playlist
        val names = attribute("PARAMS").orEmpty().split(',').filter { it.isNotEmpty() }

        return lines.filter { it !== header }.joinToString("\n") { line ->
            if (line.isEmpty() || line.startsWith("#") || !line.startsWith(prefix)) return@joinToString line
            val rest = line.removePrefix(prefix)
            if (names.isEmpty()) return@joinToString base + rest
            // The last value keeps any further slashes.
            val values = rest.split("/", limit = names.size)
            base + names.zip(values).joinToString("") { (name, value) -> "/$name/$value" }
        }
    }
}

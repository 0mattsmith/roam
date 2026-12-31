package app.roam.feature.webui

/**
 * Which bytes of a track one request gets.
 *
 * Capped, whatever was asked for: a browser opens with "everything from 0",
 * and honouring that would hold a whole FLAC in memory to play ten seconds of
 * it. A short 206 is legal and every media element simply asks for the rest.
 */
object WebRange {
    const val MAX_BYTES = 2L * 1024 * 1024

    private val SHAPE = Regex("""^bytes=(\d*)-(\d*)$""")

    /** Null when nothing in the file answers it, which is a 416. */
    fun of(header: String?, total: Long): LongRange? {
        if (total <= 0) return null
        val match = header?.trim()?.let { SHAPE.find(it) }
        val from = match?.groupValues?.get(1)?.toLongOrNull()
        val to = match?.groupValues?.get(2)?.toLongOrNull()
        val first = when {
            from != null -> from
            // "bytes=-500": the last 500, how a player looks for an index.
            to != null -> (total - to).coerceAtLeast(0)
            else -> 0L
        }
        if (first >= total) return null
        val wanted = if (from != null && to != null) to else total - 1
        if (wanted < first) return null
        return first..minOf(wanted, total - 1, first + MAX_BYTES - 1)
    }

    /**
     * The type by the file's name, before what the source says: everything
     * Roam uploaded before it named audio types is on Drive as octet-stream,
     * and a browser will not play one of those.
     */
    fun audioType(fileName: String?, stored: String): String =
        when (fileName?.substringAfterLast('.', "")?.lowercase()) {
            "mp3" -> "audio/mpeg"
            "m4a" -> "audio/mp4"
            "aac" -> "audio/aac"
            "flac" -> "audio/flac"
            "ogg", "opus" -> "audio/ogg"
            "wav" -> "audio/wav"
            else -> stored
        }
}

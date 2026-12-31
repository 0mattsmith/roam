package app.roam.data.catalog.metadata

import java.util.Locale

/**
 * Synced lyrics moved to match a file whose start was cut off.
 *
 * Every timestamp in Roam's lyrics is from the start of the FILE (LyricLine),
 * so cutting ten seconds off the front leaves every line ten seconds late
 * unless they move with it. Metadata tags (`[ar:]`, `[offset:]`) are left as
 * they are, a line whose every stamp now falls before the start is dropped,
 * and the words themselves are never touched.
 */
object LrcShift {

    /** The same digits-only minutes rule as [LrcLib.parseLrc], for the same reason. */
    private val STAMP = Regex("""\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?]""")

    fun earlier(lrc: String, byMs: Long): String {
        if (byMs <= 0) return lrc
        return lrc.lineSequence().mapNotNull { line ->
            val stamps = STAMP.findAll(line).toList()
            if (stamps.isEmpty()) return@mapNotNull line

            val words = line.substring(stamps.last().range.last + 1)
            val moved = stamps.map { toMs(it) - byMs }.filter { it >= 0 }
            if (moved.isEmpty()) null else moved.joinToString("") { format(it) } + words
        }.joinToString("\n")
    }

    private fun toMs(match: MatchResult): Long {
        val (m, s, frac) = match.destructured
        val fraction = when (frac.length) {
            0 -> 0L
            1 -> frac.toLong() * 100
            2 -> frac.toLong() * 10
            else -> frac.toLong()
        }
        return m.toLong() * 60_000 + s.toLong() * 1_000 + fraction
    }

    /** Centiseconds, as nearly every LRC file is written, unless that would round. */
    private fun format(ms: Long): String {
        val minutes = ms / 60_000
        val seconds = (ms / 1_000) % 60
        val millis = ms % 1_000
        return if (millis % 10 == 0L) {
            String.format(Locale.ROOT, "[%02d:%02d.%02d]", minutes, seconds, millis / 10)
        } else {
            String.format(Locale.ROOT, "[%02d:%02d.%03d]", minutes, seconds, millis)
        }
    }
}

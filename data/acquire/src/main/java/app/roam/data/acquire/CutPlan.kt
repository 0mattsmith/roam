package app.roam.data.acquire

import java.util.Locale
import kotlin.math.abs

/**
 * The decisions in cutting a track's file, kept apart from the Drive and FFmpeg
 * work so they can be tested: which formats, which arguments, what the kept
 * original is called, and whether what came out is what was asked for.
 */
internal object CutPlan {

    /**
     * Formats FFmpeg can cut here and the library scan lists. WMA is left out:
     * its packets do not cut cleanly by copy, and re-encoding a lossy file is
     * the one thing Roam never does to someone's music.
     */
    val SUPPORTED: Set<String> = setOf("mp3", "m4a", "aac", "flac", "ogg", "opus", "wav", "aiff")

    /**
     * Lossless formats are re-encoded rather than copied: it costs nothing, and
     * a copied FLAC keeps the OLD length in its STREAMINFO header, so every
     * player -- and Roam's own tag pass -- would read the uncut duration.
     */
    private val LOSSLESS_REENCODE = mapOf("flac" to "flac")

    private val MP4 = setOf("m4a", "aac")

    /** Wider than one packet either side, narrower than anything audible as wrong. */
    const val LENGTH_TOLERANCE_MS: Long = 1_500

    /**
     * What the untouched original is kept as, beside the cut one:
     * `01 Song.mp3.old`, then `.old2`, `.old3` for a track cut more than once.
     *
     * The suffix goes AFTER the extension so that nothing -- not Roam's scan,
     * not any other player -- lists it as audio any more. Compared without
     * case, because Drive is not consistent about case and neither are people.
     */
    fun archiveName(fileName: String, existing: Collection<String>): String {
        val taken = existing.mapTo(HashSet()) { it.lowercase(Locale.ROOT) }
        var n = 1
        while (true) {
            val candidate = if (n == 1) "$fileName.old" else "$fileName.old$n"
            if (candidate.lowercase(Locale.ROOT) !in taken) return candidate
            n++
        }
    }

    /**
     * FFmpeg's arguments for keeping [startMs] to [endMs] of [input].
     *
     * Seek before the input, length after it: the form every FFmpeg build
     * understands. `-map 0` keeps the embedded cover and `-map_metadata 0` the
     * tags, and everything is copied as it is -- a cut lossy file loses nothing
     * it had, it only ends where it is told to.
     */
    fun ffmpegArgs(input: String, output: String, ext: String, startMs: Long, endMs: Long?): List<String> =
        buildList {
            addAll(listOf("-hide_banner", "-loglevel", "error", "-nostdin", "-y"))
            if (startMs > 0) addAll(listOf("-ss", seconds(startMs)))
            addAll(listOf("-i", input))
            if (endMs != null) addAll(listOf("-t", seconds(endMs - startMs)))
            addAll(listOf("-map", "0", "-map_metadata", "0", "-c", "copy"))
            LOSSLESS_REENCODE[ext]?.let { addAll(listOf("-c:a", it)) }
            // The index at the front, where the tag pass reads first.
            if (ext in MP4) addAll(listOf("-movflags", "+faststart"))
            add(output)
        }

    /** How long the cut file should be, when that can be known. */
    fun expectedLength(startMs: Long, endMs: Long?, originalMs: Long?): Long? =
        (endMs ?: originalMs)?.minus(startMs)?.takeIf { it > 0 }

    /** Whether [measuredMs] is the cut that was asked for. */
    fun isRightLength(expectedMs: Long, measuredMs: Long): Boolean =
        measuredMs > 0 && abs(measuredMs - expectedMs) <= LENGTH_TOLERANCE_MS

    private fun seconds(ms: Long): String = String.format(Locale.ROOT, "%d.%03d", ms / 1000, ms % 1000)
}

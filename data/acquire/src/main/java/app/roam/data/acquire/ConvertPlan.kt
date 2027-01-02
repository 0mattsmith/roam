package app.roam.data.acquire

import app.roam.core.model.DownloadFormat

/** Whether a download needs converting to the chosen format, and how. */
internal object ConvertPlan {

    /** The extension to convert a file ending in [ext] to, or null to keep it as it is. */
    fun target(ext: String, format: DownloadFormat): String? = when (format) {
        DownloadFormat.ORIGINAL -> null
        // Raw AAC is the same audio without a container, and YoutubeSource.finish
        // gives it one by copying. Encoding it would lose quality for nothing.
        DownloadFormat.M4A -> "m4a".takeUnless { ext.lowercase() in setOf("m4a", "aac") }
        DownloadFormat.MP3 -> "mp3".takeUnless { ext.lowercase() == "mp3" }
    }

    /**
     * The audio alone, at a rate well above what it is made from, so that the
     * second encode is not the one that can be heard. Any picture is left
     * behind: a cover belongs in the album's folder (invariant 6c).
     */
    fun ffmpegArgs(input: String, output: String, target: String): List<String> = buildList {
        addAll(listOf("-hide_banner", "-loglevel", "error", "-nostdin", "-y"))
        addAll(listOf("-i", input, "-map", "0:a:0", "-map_metadata", "0"))
        when (target) {
            // LAME's best variable rate, about 245 kbps.
            "mp3" -> addAll(listOf("-c:a", "libmp3lame", "-q:a", "0"))
            "m4a" -> addAll(listOf("-c:a", "aac", "-b:a", "256k", "-movflags", "+faststart"))
            else -> error("Nothing converts to $target")
        }
        add(output)
    }
}

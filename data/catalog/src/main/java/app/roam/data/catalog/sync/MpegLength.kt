package app.roam.data.catalog.sync

/**
 * How long an MP3 plays, from its head and its size.
 *
 * ID3 rarely says and the format has no length of its own, so it is worked out:
 * a file of varying bitrate opens with a frame holding its frame count (Xing,
 * Info or VBRI), and one of constant bitrate is its size divided by its rate.
 * A guess is never returned. An unknown length is left out everywhere, where a
 * wrong one would end up on screen and in the play counts.
 */
internal object MpegLength {

    /** @param from where the audio starts, past any ID3 tag. */
    fun millis(b: ByteArray, from: Int, fileSize: Long?): Long? {
        val at = firstFrame(b, from) ?: return null
        val first = frameAt(b, at) ?: return null

        frameCount(b, at, first)?.let { count ->
            return count.toLong() * first.samples * 1000 / first.sampleRate
        }

        if (fileSize == null || fileSize <= at) return null
        // No count: only a constant rate can be divided by, so check that it is.
        var pos = at
        var seen = 0
        while (seen < FRAMES_TO_CHECK) {
            val frame = frameAt(b, pos) ?: break
            if (frame.kbps != first.kbps) return null
            pos += frame.length
            seen++
        }
        return (fileSize - at) * 8 / first.kbps
    }

    private class Frame(val length: Int, val samples: Int, val sampleRate: Int, val kbps: Int, val tagAt: Int)

    /**
     * The first header that another one follows. Two bytes of a cover or of
     * padding can look like a header; they do not point at a second.
     */
    private fun firstFrame(b: ByteArray, from: Int): Int? {
        for (at in from until minOf(b.size - 4, from + SEARCH_BYTES)) {
            val frame = frameAt(b, at) ?: continue
            if (frameAt(b, at + frame.length) != null) return at
        }
        return null
    }

    /** Layer III only, which is what the 3 in MP3 is. */
    private fun frameAt(b: ByteArray, at: Int): Frame? {
        if (at < 0 || at + 4 > b.size) return null
        val b1 = u8(b, at + 1)
        val b2 = u8(b, at + 2)
        if (u8(b, at) != 0xff || b1 and 0xe0 != 0xe0 || (b1 shr 1) and 3 != 1) return null

        val version = (b1 shr 3) and 3
        if (version == 1) return null
        val mpeg1 = version == 3
        val kbps = (if (mpeg1) KBPS_1 else KBPS_2).getOrNull((b2 shr 4) - 1) ?: return null
        val sampleRate = (RATES.getOrNull((b2 shr 2) and 3) ?: return null) shr when (version) {
            3 -> 0
            2 -> 1
            else -> 2
        }
        val samples = if (mpeg1) 1152 else 576
        val mono = u8(b, at + 3) shr 6 == 3
        val sideInfo = if (mpeg1) (if (mono) 17 else 32) else (if (mono) 9 else 17)
        return Frame(
            length = samples / 8 * kbps * 1000 / sampleRate + ((b2 shr 1) and 1),
            samples = samples, sampleRate = sampleRate, kbps = kbps, tagAt = 4 + sideInfo,
        )
    }

    private fun frameCount(b: ByteArray, at: Int, frame: Frame): Int? {
        val xing = at + frame.tagAt
        val count = when {
            (has(b, xing, "Xing") || has(b, xing, "Info")) && xing + 12 <= b.size ->
                if (u8(b, xing + 7) and 1 != 0) be32(b, xing + 8) else 0
            has(b, at + VBRI_AT, "VBRI") && at + VBRI_AT + 18 <= b.size -> be32(b, at + VBRI_AT + 14)
            else -> 0
        }
        return count.takeIf { it > 0 }
    }

    private fun has(b: ByteArray, at: Int, text: String): Boolean =
        at + text.length <= b.size && text.indices.all { b[at + it] == text[it].code.toByte() }

    private fun u8(b: ByteArray, at: Int): Int = b[at].toInt() and 0xff

    private fun be32(b: ByteArray, at: Int): Int =
        (u8(b, at) shl 24) or (u8(b, at + 1) shl 16) or (u8(b, at + 2) shl 8) or u8(b, at + 3)

    private const val SEARCH_BYTES = 64 * 1024
    private const val FRAMES_TO_CHECK = 200
    private const val VBRI_AT = 36

    private val RATES = listOf(44_100, 48_000, 32_000)
    private val KBPS_1 = listOf(32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320)
    private val KBPS_2 = listOf(8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160)
}

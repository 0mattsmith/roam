package app.roam.feature.player

import app.roam.core.model.CachePolicy
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.roundToLong

/**
 * The two ways to size the cache, and the bounds on both (docs/CACHE.md).
 *
 * Public because Settings draws its sliders from these. The player clamps to
 * them as well, so a value stored by some other build can never ask for a
 * window of ten thousand songs.
 */
object CacheBudgets {
    const val MB: Long = 1024L * 1024
    const val GB: Long = 1024L * MB

    const val MIN_TRACKS: Int = 3
    const val MAX_TRACKS: Int = 30
    const val DEFAULT_TRACKS: Int = 10

    const val MIN_BYTES: Long = 250 * MB
    const val MAX_BYTES: Long = 20 * GB

    /** What "Storage space" starts at: the size the cache had before it had a setting. */
    const val DEFAULT_BYTES: Long = 2 * GB

    /** "Next songs" leaves the size implied -- this much a song, and never under the floor. */
    const val BYTES_PER_TRACK: Long = 12 * MB

    /** A typical song, for turning a size into a count before the songs are known. */
    const val TYPICAL_TRACK_BYTES: Long = 8 * MB

    /** Where the budget slider catches as it passes. */
    val SNAPS: List<Long> = listOf(GB / 2, GB, 2 * GB, 5 * GB, 10 * GB)

    /** How close, in slider travel, a value has to come to a snap point to land on it. */
    private const val SNAP_DISTANCE = 0.03f

    /** The size the cache is held to. */
    fun budgetBytes(policy: CachePolicy): Long = when (policy) {
        is CachePolicy.NextTracks -> maxOf(clampTracks(policy.count) * BYTES_PER_TRACK, MIN_BYTES)
        is CachePolicy.StorageBudget -> clampBytes(policy.bytes)
    }

    fun clampTracks(count: Int): Int = count.coerceIn(MIN_TRACKS, MAX_TRACKS)

    fun clampBytes(bytes: Long): Long = bytes.coerceIn(MIN_BYTES, MAX_BYTES)

    /** About how many songs [bytes] holds. */
    fun tracksIn(bytes: Long): Int = (bytes / TYPICAL_TRACK_BYTES).toInt()

    /**
     * Slider position to size. Logarithmic: 250 MB to 20 GB is a factor of
     * eighty, and a linear slider would spend nearly all its travel on sizes
     * nobody picks.
     */
    fun bytesAt(position: Float): Long {
        val p = position.coerceIn(0f, 1f).toDouble()
        return (MIN_BYTES * exp(p * ln(MAX_BYTES.toDouble() / MIN_BYTES))).roundToLong()
    }

    fun positionOf(bytes: Long): Float =
        (ln(clampBytes(bytes).toDouble() / MIN_BYTES) / ln(MAX_BYTES.toDouble() / MIN_BYTES)).toFloat()

    /** A size a person would choose: a snap point when close to one, a round number otherwise. */
    fun snap(bytes: Long): Long {
        val clamped = clampBytes(bytes)
        val at = positionOf(clamped)
        SNAPS.firstOrNull { abs(positionOf(it) - at) < SNAP_DISTANCE }?.let { return it }
        val step = when {
            clamped < GB -> 10 * MB
            clamped < 10 * GB -> GB / 10
            else -> GB
        }
        return clampBytes((clamped + step / 2) / step * step)
    }

    /** "250 MB", "1.5 GB", "20 GB". Anything that is not nothing reads as at least 1 MB. */
    fun format(bytes: Long): String {
        if (bytes < GB) {
            val mb = (bytes + MB / 2) / MB
            return "${if (bytes > 0) maxOf(mb, 1) else 0} MB"
        }
        val tenths = (bytes * 10 + GB / 2) / GB
        return if (tenths % 10 == 0L) "${tenths / 10} GB" else "${tenths / 10}.${tenths % 10} GB"
    }
}

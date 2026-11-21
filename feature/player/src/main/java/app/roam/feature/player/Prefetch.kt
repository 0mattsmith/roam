package app.roam.feature.player

import androidx.media3.common.C
import app.roam.core.model.CachePolicy
import kotlin.math.min

/**
 * The prefetcher's arithmetic, apart from anything that needs a player or a
 * cache, so it can be tested (docs/CACHE.md).
 */
internal object Prefetch {

    /**
     * Songs kept ready beyond the one playing on mobile data, unless the whole
     * window is allowed there. Two rides out most dead spots on a road for the
     * price of two songs, where a full window can be a few hundred megabytes.
     */
    const val MOBILE_LOOKAHEAD: Int = 2

    /** Bounds on a window worked out from a storage budget. */
    const val MIN_LOOKAHEAD: Int = 3
    const val MAX_LOOKAHEAD: Int = 50

    /** The song playing, plus the most that can ever be ahead of it. */
    const val MAX_ITEMS: Int = 1 + MAX_LOOKAHEAD

    /**
     * Before anything is fetched. A burst of skips settles first, and a song
     * that has just started gets the first seconds of bandwidth to itself.
     */
    const val SETTLE_MS: Long = 3_000

    const val MAX_RETRY_DELAY_MS: Long = 10_000

    /** A song Drive refused is not asked for again for this long. */
    const val FAILED_RETRY_MS: Long = 10 * 60 * 1000L

    /** Fill to here and stop; the rest of the budget is headroom. */
    private const val FILL_PERCENT = 90

    /** How many songs to keep ready after the one playing. */
    fun lookAhead(policy: CachePolicy, metered: Boolean, fillOnMobile: Boolean): Int {
        val full = when (policy) {
            is CachePolicy.NextTracks -> CacheBudgets.clampTracks(policy.count)
            is CachePolicy.StorageBudget -> CacheBudgets.tracksIn(CacheBudgets.clampBytes(policy.bytes))
                .coerceIn(MIN_LOOKAHEAD, MAX_LOOKAHEAD)
        }
        return if (metered && !fillOnMobile) min(full, MOBILE_LOOKAHEAD) else full
    }

    /**
     * The playlist indices that will play, in the order they will play, from
     * [current] on -- the shuffled order when shuffle is on, wrapping when
     * repeat is. [next] is Timeline.getNextWindowIndex with the player's
     * modes; it answers C.INDEX_UNSET past the end. A repeating queue would
     * go round for ever, so the walk stops at the first index it has seen.
     */
    fun upcoming(current: Int, limit: Int, next: (Int) -> Int): List<Int> {
        val order = ArrayList<Int>()
        val seen = HashSet<Int>()
        var index = current
        while (index != C.INDEX_UNSET && order.size < limit && seen.add(index)) {
            order += index
            index = next(index)
        }
        return order
    }

    /** Whether one more song of [next] bytes still fits, with [held] already in the window. */
    fun roomFor(held: Long, next: Long?, budget: Long): Boolean =
        held + (next ?: CacheBudgets.TYPICAL_TRACK_BYTES) <= budget / 100 * FILL_PERCENT

    /** 1, 2, 4, 8, then 10 seconds between tries at a song while the signal is poor. */
    fun retryDelayMs(attempt: Int): Long =
        min(1_000L shl (attempt - 1).coerceIn(0, 10), MAX_RETRY_DELAY_MS)
}

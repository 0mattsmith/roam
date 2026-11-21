package app.roam.feature.player

import androidx.media3.common.C
import app.roam.core.model.CachePolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the prefetcher fetches, in what order, and when it stops. */
class PrefetchTest {

    private val mb = CacheBudgets.MB
    private val gb = CacheBudgets.GB

    /** A playlist of [size] in its own order, as Timeline.getNextWindowIndex walks it. */
    private fun inOrder(size: Int): (Int) -> Int = { if (it + 1 < size) it + 1 else C.INDEX_UNSET }

    @Test
    fun `the window starts with the song playing`() {
        assertEquals(listOf(3, 4, 5), Prefetch.upcoming(current = 3, limit = 3, next = inOrder(10)))
    }

    @Test
    fun `it stops at the end of the queue`() {
        assertEquals(listOf(8, 9), Prefetch.upcoming(current = 8, limit = 5, next = inOrder(10)))
    }

    @Test
    fun `a shuffled queue is walked in the order it will play`() {
        val shuffled = listOf(4, 0, 7, 2)
        val next: (Int) -> Int = { shuffled.getOrNull(shuffled.indexOf(it) + 1) ?: C.INDEX_UNSET }
        assertEquals(listOf(4, 0, 7, 2), Prefetch.upcoming(current = 4, limit = 10, next = next))
    }

    @Test
    fun `a repeating queue is walked once round`() {
        assertEquals(listOf(2, 0, 1), Prefetch.upcoming(current = 2, limit = 10) { (it + 1) % 3 })
    }

    @Test
    fun `nothing playing, nothing to fetch`() {
        assertEquals(emptyList<Int>(), Prefetch.upcoming(current = C.INDEX_UNSET, limit = 10, next = inOrder(10)))
    }

    @Test
    fun `next songs keeps the count it was given, within the slider`() {
        assertEquals(10, Prefetch.lookAhead(CachePolicy.NextTracks(10), metered = false, fillOnMobile = false))
        assertEquals(CacheBudgets.MAX_TRACKS, Prefetch.lookAhead(CachePolicy.NextTracks(500), metered = false, fillOnMobile = false))
        assertEquals(CacheBudgets.MIN_TRACKS, Prefetch.lookAhead(CachePolicy.NextTracks(0), metered = false, fillOnMobile = false))
    }

    @Test
    fun `storage space works out a count from the size`() {
        assertEquals(31, Prefetch.lookAhead(CachePolicy.StorageBudget(250 * mb), metered = false, fillOnMobile = false))
        assertEquals(Prefetch.MAX_LOOKAHEAD, Prefetch.lookAhead(CachePolicy.StorageBudget(20 * gb), metered = false, fillOnMobile = false))
    }

    @Test
    fun `mobile data keeps two ready, unless told to fill the window there too`() {
        assertEquals(2, Prefetch.lookAhead(CachePolicy.NextTracks(10), metered = true, fillOnMobile = false))
        assertEquals(2, Prefetch.lookAhead(CachePolicy.StorageBudget(5 * gb), metered = true, fillOnMobile = false))
        assertEquals(10, Prefetch.lookAhead(CachePolicy.NextTracks(10), metered = true, fillOnMobile = true))
    }

    @Test
    fun `the window stops short of the budget`() {
        val budget = 100 * mb
        assertTrue(Prefetch.roomFor(held = 0, next = 80 * mb, budget = budget))
        assertTrue(Prefetch.roomFor(held = 80 * mb, next = 10 * mb, budget = budget))
        assertFalse(Prefetch.roomFor(held = 80 * mb, next = 11 * mb, budget = budget))
    }

    @Test
    fun `a song not yet sized counts as a typical one`() {
        val budget = 100 * mb
        assertTrue(Prefetch.roomFor(held = 82 * mb, next = null, budget = budget))
        assertFalse(Prefetch.roomFor(held = 83 * mb, next = null, budget = budget))
    }

    @Test
    fun `tries at a song back off to ten seconds`() {
        assertEquals(
            listOf(1_000L, 2_000L, 4_000L, 8_000L, 10_000L, 10_000L),
            (1..6).map { Prefetch.retryDelayMs(it) },
        )
    }
}

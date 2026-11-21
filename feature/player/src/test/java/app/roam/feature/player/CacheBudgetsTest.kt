package app.roam.feature.player

import app.roam.core.model.CachePolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The cache's size, as the policy implies it and as the Settings slider shows it. */
class CacheBudgetsTest {

    private val mb = CacheBudgets.MB
    private val gb = CacheBudgets.GB

    @Test
    fun `next songs implies twelve megabytes a song, and never under the floor`() {
        assertEquals(250 * mb, CacheBudgets.budgetBytes(CachePolicy.NextTracks(10)))
        assertEquals(360 * mb, CacheBudgets.budgetBytes(CachePolicy.NextTracks(30)))
    }

    @Test
    fun `a stored size outside the slider is brought back inside it`() {
        assertEquals(CacheBudgets.MIN_BYTES, CacheBudgets.budgetBytes(CachePolicy.StorageBudget(1)))
        assertEquals(CacheBudgets.MAX_BYTES, CacheBudgets.budgetBytes(CachePolicy.StorageBudget(Long.MAX_VALUE)))
    }

    @Test
    fun `the slider runs from the floor to the ceiling`() {
        assertEquals(CacheBudgets.MIN_BYTES, CacheBudgets.bytesAt(0f))
        assertEquals(CacheBudgets.MAX_BYTES, CacheBudgets.bytesAt(1f))
        assertEquals(0.0, CacheBudgets.positionOf(CacheBudgets.MIN_BYTES).toDouble(), 1e-6)
        assertEquals(1.0, CacheBudgets.positionOf(CacheBudgets.MAX_BYTES).toDouble(), 1e-6)
    }

    @Test
    fun `position and size are inverses`() {
        for (p in listOf(0.1f, 0.33f, 0.5f, 0.9f)) {
            assertEquals(p.toDouble(), CacheBudgets.positionOf(CacheBudgets.bytesAt(p)).toDouble(), 1e-4)
        }
    }

    @Test
    fun `the slider is logarithmic`() {
        // Halfway is the geometric mean of 250 MB and 20 GB, a little over
        // 2 GB -- not ten, which a linear slider would put there.
        assertTrue(CacheBudgets.bytesAt(0.5f) in (2 * gb)..(5 * gb / 2))
    }

    @Test
    fun `it catches on the snap points`() {
        assertEquals(gb, CacheBudgets.snap(gb + 50 * mb))
        assertEquals(5 * gb, CacheBudgets.snap(5 * gb - 300 * mb))
        assertEquals(gb / 2, CacheBudgets.snap(530 * mb))
    }

    @Test
    fun `between them it lands on round numbers`() {
        assertEquals(370 * mb, CacheBudgets.snap(373 * mb))
        assertEquals("3.4 GB", CacheBudgets.format(CacheBudgets.snap(3 * gb + 430 * mb)))
        assertEquals(15 * gb, CacheBudgets.snap(15 * gb + 300 * mb))
    }

    @Test
    fun `sizes read the way a person would say them`() {
        assertEquals("250 MB", CacheBudgets.format(250 * mb))
        assertEquals("1 GB", CacheBudgets.format(gb))
        assertEquals("1.5 GB", CacheBudgets.format(gb + gb / 2))
        assertEquals("20 GB", CacheBudgets.format(20 * gb))
    }

    @Test
    fun `something is never shown as nothing`() {
        assertEquals("0 MB", CacheBudgets.format(0))
        assertEquals("1 MB", CacheBudgets.format(1_000))
    }

    @Test
    fun `a size becomes a rough count of songs`() {
        assertEquals(256, CacheBudgets.tracksIn(2 * gb))
    }
}

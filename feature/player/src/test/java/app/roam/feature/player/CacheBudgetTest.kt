package app.roam.feature.player

import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheSpan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.lang.reflect.Proxy

/**
 * What the cache gives up when it is full. Getting this wrong deletes the very
 * song a dead spot needs, a moment before the dead spot.
 */
class CacheBudgetTest {

    /**
     * Stands in for SimpleCache, which reports a removal back to its evictor.
     * A proxy, because Cache has twenty-odd methods and only one matters here.
     */
    private class FakeCache(evictor: BudgetEvictor, reportsBack: Boolean = true) {
        val removed = mutableListOf<String>()
        val cache: Cache = Proxy.newProxyInstance(
            Cache::class.java.classLoader,
            arrayOf(Cache::class.java),
        ) { proxy, method, args ->
            when (method.name) {
                "removeSpan" -> {
                    val span = args!![0] as CacheSpan
                    removed += span.key
                    if (reportsBack) evictor.onSpanRemoved(proxy as Cache, span)
                    null
                }
                "hashCode" -> System.identityHashCode(proxy)
                "equals" -> proxy === args?.get(0)
                "toString" -> "FakeCache"
                else -> throw UnsupportedOperationException(method.name)
            }
        } as Cache
    }

    private fun span(key: String, length: Long, touched: Long) =
        CacheSpan(key, 0, length, touched, File("$key.exo"))

    private fun BudgetEvictor.add(fake: FakeCache, key: String, length: Long, touched: Long) =
        onSpanAdded(fake.cache, span(key, length, touched))

    @Test
    fun `nothing is evicted before a budget arrives`() {
        val evictor = BudgetEvictor()
        val fake = FakeCache(evictor)
        repeat(100) { evictor.add(fake, "song$it", length = 100 * CacheBudgets.MB, touched = it.toLong()) }
        assertTrue(fake.removed.isEmpty())
    }

    @Test
    fun `over budget, the oldest goes first`() {
        val evictor = BudgetEvictor()
        val fake = FakeCache(evictor)
        evictor.adjust(fake.cache, 250, keep = emptySet())
        evictor.add(fake, "a", 100, touched = 1)
        evictor.add(fake, "b", 100, touched = 2)
        evictor.add(fake, "c", 100, touched = 3)
        assertEquals(listOf("a"), fake.removed)
    }

    @Test
    fun `the window is spared while anything else can go`() {
        val evictor = BudgetEvictor()
        val fake = FakeCache(evictor)
        evictor.adjust(fake.cache, 250, keep = setOf("a"))
        evictor.add(fake, "a", 100, touched = 1)
        evictor.add(fake, "b", 100, touched = 2)
        evictor.add(fake, "c", 100, touched = 3)
        assertEquals(listOf("b"), fake.removed)
    }

    @Test
    fun `with only the window left, it stops rather than eat it`() {
        val evictor = BudgetEvictor()
        val fake = FakeCache(evictor)
        evictor.adjust(fake.cache, 150, keep = setOf("a", "b"))
        evictor.add(fake, "a", 100, touched = 1)
        evictor.add(fake, "b", 100, touched = 2)
        assertTrue(fake.removed.isEmpty())
    }

    @Test
    fun `lowering the budget trims at once`() {
        val evictor = BudgetEvictor()
        val fake = FakeCache(evictor)
        evictor.add(fake, "a", 100, touched = 1)
        evictor.add(fake, "b", 100, touched = 2)
        evictor.add(fake, "c", 100, touched = 3)
        evictor.adjust(fake.cache, 150, keep = emptySet())
        assertEquals(listOf("a", "b"), fake.removed)
    }

    @Test
    fun `the window is kept when only the budget changes`() {
        val evictor = BudgetEvictor()
        val fake = FakeCache(evictor)
        evictor.adjust(fake.cache, Long.MAX_VALUE, keep = setOf("a"))
        evictor.add(fake, "a", 100, touched = 1)
        evictor.add(fake, "b", 100, touched = 2)
        evictor.adjust(fake.cache, 150, keep = null)
        assertEquals(listOf("b"), fake.removed)
    }

    @Test
    fun `a song being listened to moves to the back of the queue`() {
        val evictor = BudgetEvictor()
        val fake = FakeCache(evictor)
        evictor.adjust(fake.cache, 250, keep = emptySet())
        val a = span("a", 100, touched = 1)
        evictor.onSpanAdded(fake.cache, a)
        evictor.add(fake, "b", 100, touched = 2)
        evictor.onSpanTouched(fake.cache, a, span("a", 100, touched = 3))
        evictor.add(fake, "c", 100, touched = 4)
        assertEquals(listOf("b"), fake.removed)
    }

    @Test
    fun `room is made before a file is written`() {
        val evictor = BudgetEvictor()
        val fake = FakeCache(evictor)
        evictor.adjust(fake.cache, 250, keep = emptySet())
        evictor.add(fake, "a", 100, touched = 1)
        evictor.add(fake, "b", 100, touched = 2)
        evictor.onStartFile(fake.cache, "c", 0, 100)
        assertEquals(listOf("a"), fake.removed)
    }

    @Test
    fun `a cache that never reports a removal back cannot hang it`() {
        val evictor = BudgetEvictor()
        val fake = FakeCache(evictor, reportsBack = false)
        evictor.adjust(fake.cache, 100, keep = emptySet())
        evictor.add(fake, "a", 100, touched = 1)
        evictor.add(fake, "b", 100, touched = 2)
        assertEquals(listOf("a"), fake.removed)
    }
}

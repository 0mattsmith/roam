package app.roam.feature.player

import androidx.media3.common.C
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheEvictor
import androidx.media3.datasource.cache.CacheSpan
import java.util.TreeSet
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The size the cache is held to, and the songs it must not drop to get there
 * (docs/CACHE.md).
 *
 * A wrapper rather than the evictor itself because the evictor's supertype is
 * Media3's, and a public class with a supertype from an `implementation`
 * dependency is one its consumers cannot see the hierarchy of.
 */
@Singleton
class CacheBudget @Inject constructor() {

    internal val evictor = BudgetEvictor()

    /**
     * Holds [cache] to [bytes]. [keep] is the window, in the order it will
     * play; null leaves the last one in place.
     */
    internal fun apply(cache: Cache, bytes: Long, keep: Set<String>? = null) {
        evictor.adjust(cache, bytes, keep)
    }
}

/**
 * LeastRecentlyUsedCacheEvictor, with the two things it cannot do.
 *
 * Its budget is fixed at construction, and SimpleCache takes its evictor once,
 * so a budget changed in Settings would wait for a restart. And it knows only
 * when a span was last READ: a song fetched for later is "used" when it was
 * written, so filling the window would evict the window's own oldest songs --
 * the ones due soonest -- before anything long finished with. So spans of the
 * window are spared for as long as anything else is left to evict.
 *
 * Nothing is enforced until the first [adjust]. The budget is a setting, and
 * the settings arrive after the cache has opened and loaded its index; a
 * placeholder budget there would trim a five-gigabyte cache to a quarter of a
 * gigabyte on every launch.
 */
internal class BudgetEvictor : CacheEvictor {

    // Touched only with the cache's monitor held: SimpleCache makes every one
    // of these callbacks from its own synchronized methods, and adjust() takes
    // the same lock, so a trim cannot interleave with a span being added.
    private val spans = TreeSet<CacheSpan>(Eviction.ORDER)
    private var held = 0L
    private var maxBytes = Long.MAX_VALUE
    private var keep: Set<String> = emptySet()

    override fun requiresCacheSpanTouches(): Boolean = true

    override fun onCacheInitialized() {}

    override fun onStartFile(cache: Cache, key: String, position: Long, length: Long) {
        if (length != C.LENGTH_UNSET.toLong()) evict(cache, length)
    }

    override fun onSpanAdded(cache: Cache, span: CacheSpan) {
        spans.add(span)
        held += span.length
        evict(cache, 0)
    }

    override fun onSpanRemoved(cache: Cache, span: CacheSpan) {
        if (spans.remove(span)) held -= span.length
    }

    override fun onSpanTouched(cache: Cache, oldSpan: CacheSpan, newSpan: CacheSpan) {
        onSpanRemoved(cache, oldSpan)
        onSpanAdded(cache, newSpan)
    }

    fun adjust(cache: Cache, bytes: Long, keep: Set<String>?) {
        synchronized(cache) {
            maxBytes = bytes
            if (keep != null) this.keep = keep
            evict(cache, 0)
        }
    }

    /**
     * Over budget with only the window left, this stops rather than eat it:
     * the prefetcher stops filling short of the budget, so the overshoot is
     * at most the song being written.
     */
    private fun evict(cache: Cache, required: Long) {
        while (held + required > maxBytes) {
            val victim = Eviction.victim(spans, keep) ?: return
            cache.removeSpan(victim)
            // removeSpan reports back through onSpanRemoved. Were it ever not
            // to, the span must still leave the set or this never terminates.
            if (spans.remove(victim)) held -= victim.length
        }
    }
}

/** The eviction order, apart from the cache so it can be tested. */
internal object Eviction {

    /** LeastRecentlyUsedCacheEvictor's: oldest touch first, then key and position. */
    val ORDER: Comparator<CacheSpan> = Comparator { a, b ->
        when {
            a.lastTouchTimestamp < b.lastTouchTimestamp -> -1
            a.lastTouchTimestamp > b.lastTouchTimestamp -> 1
            else -> a.compareTo(b)
        }
    }

    /** The span to drop next: the oldest outside the window. Null when only the window is left. */
    fun victim(spans: Iterable<CacheSpan>, keep: Set<String>): CacheSpan? =
        spans.firstOrNull { it.key !in keep }
}

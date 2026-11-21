package app.roam.feature.player

import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.cache.SimpleCache
import app.roam.core.model.CachePolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/** What the cache holds: its size, and how many songs in it are there whole. */
data class CacheUsage(val bytes: Long, val tracks: Int) {
    companion object {
        val EMPTY = CacheUsage(bytes = 0, tracks = 0)
    }
}

/**
 * The cache as Settings sees it: how full it is, a way to empty it, and the
 * budget it is held to. Nothing Media3 crosses this boundary, so Settings
 * needs no Media3 of its own.
 */
@Singleton
class PlaybackCache @Inject internal constructor(
    private val cache: SimpleCache,
    private val budget: CacheBudget,
    private val prefetch: PrefetchCoordinator,
) {
    /**
     * Polled. The cache announces nothing, and Settings only collects this
     * while it is on screen, so it is a few cheap reads every two seconds for
     * as long as someone is looking at the number.
     */
    val usage: Flow<CacheUsage> = flow {
        while (true) {
            emit(read())
            delay(POLL_MS)
        }
    }.flowOn(Dispatchers.IO)

    /**
     * Empties it, and sets the prefetcher going again from the top of the
     * window: what it had found already cached is gone now. So while music is
     * playing the number climbs straight back up, which is the point of it.
     */
    suspend fun clear() {
        withContext(Dispatchers.IO) {
            for (key in cache.keys) cache.removeResource(key)
        }
        prefetch.restart()
    }

    /**
     * For a change made in Settings. The prefetcher applies the budget too,
     * but only while the player is running, and a budget lowered with nothing
     * playing should not wait for the next song to take effect.
     */
    suspend fun applyBudget(policy: CachePolicy) {
        withContext(Dispatchers.IO) { budget.apply(cache, CacheBudgets.budgetBytes(policy)) }
    }

    private fun read(): CacheUsage {
        val whole = cache.keys.count { key ->
            val length = ContentMetadata.getContentLength(cache.getContentMetadata(key))
            length > 0 && cache.isCached(key, 0, length)
        }
        return CacheUsage(bytes = cache.cacheSpace, tracks = whole)
    }

    private companion object {
        const val POLL_MS = 2_000L
    }
}

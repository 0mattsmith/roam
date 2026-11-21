package app.roam.feature.player

import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.CacheDataSink
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.cache.SimpleCache
import app.roam.core.datastore.SettingsRepository
import app.roam.core.model.CachePolicy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.coroutineContext

/**
 * Fetches the songs coming up while there is signal, so a dead spot plays
 * through (docs/CACHE.md).
 *
 * The window is the song playing and the next few in the order they will
 * actually play -- shuffled, repeating, whatever the player is doing. The song
 * playing comes first and is always fetched: the player only buffers about
 * fifty seconds ahead of itself, so without this a dead spot in the middle of a
 * long song stops it however many songs after it are safely on disk.
 *
 * This is the ONLY thing that writes the cache. The player reads it and never
 * writes (see RoamLibraryService): two writers on one song lock each other
 * out, and the loser either waits for the whole song or downloads it a second
 * time without keeping it.
 *
 * Work is one song at a time, nearest first. Any change -- a skip, a new
 * queue, the network, the settings -- abandons the pass and starts again from
 * the top of the new window. Nothing already fetched is lost by that: a write
 * keeps what it had, and the next pass skips it.
 *
 * Only while the music is meant to be playing, which includes buffering. A
 * queue put back when Roam starts -- the car connecting is enough -- or one
 * left paused costs nothing until play is pressed.
 */
@Singleton
class PrefetchCoordinator @Inject internal constructor(
    private val cache: SimpleCache,
    private val budget: CacheBudget,
    private val network: NetworkMonitor,
    private val settings: SettingsRepository,
) {
    /** The window's songs, nearest first. Written on the main thread. */
    private val queue = MutableStateFlow<List<Item>>(emptyList())

    /** playWhenReady, not isPlaying: buffering is exactly when the window matters. */
    private val wantsToPlay = MutableStateFlow(false)

    /** Bumped to start a pass over: after Clear, what it skipped as cached is gone. */
    private val generation = MutableStateFlow(0)

    /** Songs Drive refused, and when. A refusal is not weather; it is not retried soon. */
    private val failedAt = ConcurrentHashMap<String, Long>()

    private var player: Player? = null
    private var scope: CoroutineScope? = null

    private val listener = object : Player.Listener {
        override fun onTimelineChanged(timeline: Timeline, reason: Int) = refresh()
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) = refresh()
        override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) = refresh()
        override fun onRepeatModeChanged(repeatMode: Int) = refresh()
        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            wantsToPlay.value = playWhenReady
        }
    }

    /** Main thread. [upstream] is the source's own data source: where the bytes come from. */
    internal fun start(player: Player, upstream: DataSource.Factory) {
        stop()
        this.player = player
        player.addListener(listener)

        val writers = CacheDataSource.Factory()
            .setCache(cache)
            .setUpstreamDataSourceFactory(upstream)
            .setCacheWriteDataSinkFactory(
                CacheDataSink.Factory().setCache(cache).setFragmentSize(PlayerModule.FRAGMENT_BYTES)
            )
        // No FLAG_IGNORE_CACHE_ON_ERROR here, unlike the player: a writer that
        // quietly stopped writing would download whole songs and keep none.

        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO).also {
            it.launch { work(writers) }
        }
        refresh()
    }

    /** Main thread. */
    internal fun stop() {
        player?.removeListener(listener)
        player = null
        scope?.cancel()
        scope = null
    }

    /** Starts the current pass over from the top of the window. Any thread. */
    internal fun restart() {
        generation.update { it + 1 }
    }

    private fun refresh() {
        val player = player ?: return
        wantsToPlay.value = player.playWhenReady
        val timeline = player.currentTimeline
        if (timeline.isEmpty) {
            queue.value = emptyList()
            return
        }
        // Repeat-one replays the song, but a skip still lands on the next one,
        // which is how Player.getNextMediaItemIndex treats it too.
        val repeat = if (player.repeatMode == Player.REPEAT_MODE_ONE) Player.REPEAT_MODE_OFF else player.repeatMode
        val shuffle = player.shuffleModeEnabled
        val order = Prefetch.upcoming(player.currentMediaItemIndex, Prefetch.MAX_ITEMS) { index ->
            timeline.getNextWindowIndex(index, repeat, shuffle)
        }
        queue.value = order.mapNotNull { index ->
            // The key is the one the player's own reads will ask for:
            // CacheKeyFactory.DEFAULT is the custom key, or else the URI.
            player.getMediaItemAt(index).localConfiguration?.let { config ->
                Item(key = config.customCacheKey ?: config.uri.toString(), uri = config.uri)
            }
        }
    }

    private suspend fun work(writers: CacheDataSource.Factory) {
        val wanted = settings.settings
            .map { Wanted(it.cachePolicy, it.prefetchOnMobile) }
            .distinctUntilChanged()
        combine(queue, wanted, network.state, wantsToPlay, generation) { items, w, net, playing, _ ->
            Plan(items, w.policy, w.fillOnMobile, net, playing)
        }.collectLatest { fill(it, writers) }
    }

    private suspend fun fill(plan: Plan, writers: CacheDataSource.Factory) {
        val budgetBytes = CacheBudgets.budgetBytes(plan.policy)
        val window = plan.items.take(1 + Prefetch.lookAhead(plan.policy, plan.network.metered, plan.fillOnMobile))
        budget.apply(cache, budgetBytes, window.mapTo(HashSet<String>()) { it.key })
        if (window.isEmpty() || !plan.network.connected || !plan.playing) return

        delay(Prefetch.SETTLE_MS)

        var held = 0L
        for ((index, item) in window.withIndex()) {
            val length = lengthOf(item.key)
            if (length != null && cache.isCached(item.key, 0, length)) {
                held += length
                continue
            }
            // The song playing is fetched whatever the budget: it is being
            // streamed anyway, and it is the one a dead spot would stop.
            if (index > 0 && !Prefetch.roomFor(held, length, budgetBytes)) break
            if (refusedRecently(item.key)) continue
            fetch(item, writers)
            held += lengthOf(item.key) ?: CacheBudgets.TYPICAL_TRACK_BYTES
        }
    }

    /** Keeps at it through a poor signal; gives up on a refusal. */
    private suspend fun fetch(item: Item, writers: CacheDataSource.Factory) {
        var attempt = 0
        while (true) {
            try {
                write(item, writers)
                failedAt.remove(item.key)
                return
            } catch (e: IOException) {
                // A cancelled write surfaces as an InterruptedIOException,
                // which is an IOException. Cancellation is not a verdict on the
                // song, and must not be filed as one.
                coroutineContext.ensureActive()
                if (!DeadSpots.isLostSignal(e)) {
                    failedAt[item.key] = System.currentTimeMillis()
                    return
                }
            }
            delay(Prefetch.retryDelayMs(++attempt))
            network.state.first { it.connected }
        }
    }

    private suspend fun write(item: Item, writers: CacheDataSource.Factory) = coroutineScope {
        val writer = CacheWriter(
            writers.createDataSourceForDownloading(),
            DataSpec.Builder().setUri(item.uri).setKey(item.key).build(),
            /* temporaryBuffer = */ null,
            /* progressListener = */ null,
        )
        // Cancelling has to reach a thread blocked inside cache(): the flag
        // stops it between reads, and the interrupt ends a read left waiting
        // on a socket.
        val canceller = launch {
            try {
                awaitCancellation()
            } finally {
                writer.cancel()
            }
        }
        try {
            runInterruptible { writer.cache() }
        } finally {
            canceller.cancel()
        }
    }

    private fun lengthOf(key: String): Long? =
        ContentMetadata.getContentLength(cache.getContentMetadata(key)).takeIf { it >= 0 }

    private fun refusedRecently(key: String): Boolean {
        val at = failedAt[key] ?: return false
        return System.currentTimeMillis() - at < Prefetch.FAILED_RETRY_MS
    }

    private data class Item(val key: String, val uri: Uri)

    private data class Wanted(val policy: CachePolicy, val fillOnMobile: Boolean)

    private data class Plan(
        val items: List<Item>,
        val policy: CachePolicy,
        val fillOnMobile: Boolean,
        val network: NetworkState,
        val playing: Boolean,
    )
}

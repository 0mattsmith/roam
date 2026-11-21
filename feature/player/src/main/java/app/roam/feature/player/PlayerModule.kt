package app.roam.feature.player

import android.content.Context
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.SimpleCache
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.File
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object PlayerModule {

    /**
     * One store, held to the user's budget by [CacheBudget] (docs/CACHE.md).
     * Cache is not download: it lives in filesDir, is opaque, and anything in
     * it can go.
     */
    @Provides @Singleton
    fun cache(@ApplicationContext ctx: Context, budget: CacheBudget): SimpleCache =
        SimpleCache(
            File(ctx.filesDir, "media"),
            budget.evictor,
            StandaloneDatabaseProvider(ctx),
        )

    /**
     * How much the prefetcher writes before a piece of a song becomes
     * readable. The player can only move from streaming to the cache once a
     * piece is committed, so smaller means less of a song downloaded twice
     * when it starts before it was ready. Media3's default is 5 MB.
     */
    const val FRAGMENT_BYTES: Long = 2L * 1024 * 1024

    /**
     * For the player's reads: a fault in the cache itself -- a full disk, a
     * corrupt file -- sends the next read to Drive rather than failing the
     * song. It does nothing about a lost signal; that is
     * RetryThroughDeadSpots' job.
     */
    const val CACHE_FLAGS: Int = CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR
}

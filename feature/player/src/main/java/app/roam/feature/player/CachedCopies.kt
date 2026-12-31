package app.roam.feature.player

import androidx.media3.datasource.cache.SimpleCache
import app.roam.data.source.LocalCopies
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject

/**
 * Forgets one file's cached bytes. The key is the one the player's own reads
 * ask for -- the media item's URI, `drive://file/<id>` (PlayerController) --
 * since Roam sets no custom cache key.
 */
internal class CachedCopies @Inject constructor(private val cache: SimpleCache) : LocalCopies {
    override suspend fun forget(remoteId: String) {
        withContext(Dispatchers.IO) { cache.removeResource("drive://file/$remoteId") }
    }
}

@Module
@InstallIn(SingletonComponent::class)
internal abstract class LocalCopiesModule {
    @Binds
    abstract fun localCopies(impl: CachedCopies): LocalCopies
}

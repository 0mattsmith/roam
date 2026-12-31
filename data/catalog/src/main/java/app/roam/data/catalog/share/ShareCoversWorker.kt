package app.roam.data.catalog.share

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import app.roam.core.database.IndexDao
import app.roam.core.datastore.SettingsRepository
import app.roam.core.model.SourceType
import app.roam.data.catalog.artwork.ArtworkStore
import app.roam.data.source.RoamFolder
import app.roam.data.source.SourceProvider
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import javax.inject.Provider

/**
 * Copies the pictures the index names into `.roam/covers`, once each.
 *
 * Copies, although an album's cover is usually in its folder already: a cover
 * embedded in a track is nowhere the desktop can reach, an artist's photo may
 * only be on this phone, and what Roam shows is its own scaled JPEG. The name
 * is the hash of the bytes, so a file that is there is right by definition and
 * a changed cover is a new file.
 */
@HiltWorker
class ShareCoversWorker @AssistedInject constructor(
    @Assisted ctx: Context,
    @Assisted params: WorkerParameters,
    private val index: IndexDao,
    private val artwork: ArtworkStore,
    private val settings: SettingsRepository,
    private val providers: Map<SourceType, @JvmSuppressWildcards Provider<SourceProvider>>,
) : CoroutineWorker(ctx, params) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val root = settings.settings.first().driveFolderId ?: return@withContext Result.success()
        val provider = providers[SourceType.DRIVE]?.get() ?: return@withContext Result.success()
        try {
            val path = listOf(RoamFolder.NAME, LibraryIndex.COVERS)
            val folder = provider.resolveFolder(root, path, create = true)
                ?: error("Could not make the covers folder")
            val there = provider.listFiles(folder).mapTo(HashSet()) { it.name.substringBeforeLast('.') }
            index.pictures().filterNot { it in there }
                .map { artwork.file(it) }
                .filter { it.exists() }
                .chunked(TOGETHER)
                .forEach { few ->
                    coroutineScope {
                        few.map { async { provider.write(root, path, it.name, it) } }.awaitAll()
                    }
                }
            Result.success()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (t: Throwable) {
            // What did go up is found by the next listing, so this carries on
            // from there rather than starting again.
            if (runAttemptCount < MAX_ATTEMPTS) Result.retry()
            else Result.failure(workDataOf(KEY_ERROR to (t.message ?: "Could not share the covers")))
        }
    }

    companion object {
        const val NAME = "roam_share_covers"
        const val KEY_ERROR = "error"
        private const val TOGETHER = 4
        private const val MAX_ATTEMPTS = 3

        fun enqueue(ctx: Context, wifiOnly: Boolean) {
            val network = if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED
            val request = OneTimeWorkRequestBuilder<ShareCoversWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(network).build())
                .build()
            WorkManager.getInstance(ctx).enqueueUniqueWork(NAME, ExistingWorkPolicy.APPEND_OR_REPLACE, request)
        }
    }
}

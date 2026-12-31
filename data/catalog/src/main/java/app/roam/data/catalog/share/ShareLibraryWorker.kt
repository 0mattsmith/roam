package app.roam.data.catalog.share

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.room.withTransaction
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import app.roam.core.database.IndexDao
import app.roam.core.database.RoamDatabase
import app.roam.core.datastore.SettingsRepository
import app.roam.core.model.SourceType
import app.roam.data.source.RoamFolder
import app.roam.data.source.SourceProvider
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest
import java.util.zip.GZIPOutputStream
import javax.inject.Provider

/**
 * Puts the library's index on the source, so the desktop can open the library
 * with the phone switched off (docs/DESKTOP.md).
 *
 * Runs after a sync and again after the tag pass, which is when the catalogue
 * has moved. The file is overwritten in place, not numbered aside: like
 * album.json it can be made again at any time, and unlike it nobody edits it.
 */
@HiltWorker
class ShareLibraryWorker @AssistedInject constructor(
    @Assisted ctx: Context,
    @Assisted params: WorkerParameters,
    private val db: RoamDatabase,
    private val index: IndexDao,
    private val settings: SettingsRepository,
    private val providers: Map<SourceType, @JvmSuppressWildcards Provider<SourceProvider>>,
) : CoroutineWorker(ctx, params) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val current = settings.settings.first()
        val root = current.driveFolderId ?: return@withContext Result.success()
        val provider = providers[SourceType.DRIVE]?.get() ?: return@withContext Result.success()

        // The name decides the type it is uploaded as, so it is the real one.
        val file = File(File(applicationContext.cacheDir, "share").apply { mkdirs() }, LibraryIndex.FILE)
        try {
            write(file)
            val folder = provider.resolveFolder(root, listOf(RoamFolder.NAME), create = true)
                ?: error("Could not make the ${RoamFolder.NAME} folder")
            val there = provider.listFiles(folder).firstOrNull { it.name == LibraryIndex.FILE }
            when {
                there == null -> provider.write(root, listOf(RoamFolder.NAME), LibraryIndex.FILE, file)
                // Drive's revision is the md5, so a library that has not moved
                // is one listing and no upload.
                there.revision != md5(file) -> provider.overwrite(there.remoteId, file)
            }
            // After, never beside: both would make the folder, and Drive
            // happily keeps two of one name.
            ShareCoversWorker.enqueue(applicationContext, current.wifiOnlyForLargeTransfers)
            Result.success()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (t: Throwable) {
            if (runAttemptCount < MAX_ATTEMPTS) Result.retry()
            else Result.failure(workDataOf(KEY_ERROR to (t.message ?: "Could not share the library")))
        } finally {
            file.delete()
        }
    }

    /** One transaction, or a sync landing halfway gives tracks whose album is not in the file. */
    private suspend fun write(file: File) {
        db.withTransaction {
            GZIPOutputStream(file.outputStream()).bufferedWriter().use { out ->
                val json = LibraryIndex(out)
                json.begin(index.artists(), index.albums())
                var after = Long.MIN_VALUE
                while (true) {
                    val batch = index.tracksAfter(after, BATCH)
                    if (batch.isEmpty()) break
                    json.tracks(batch)
                    after = batch.last().id
                }
                json.end()
            }
        }
    }

    private fun md5(file: File): String =
        MessageDigest.getInstance("MD5").digest(file.readBytes()).joinToString("") { "%02x".format(it) }

    companion object {
        const val NAME = "roam_share_library"
        const val KEY_ERROR = "error"
        private const val BATCH = 500
        private const val MAX_ATTEMPTS = 3

        /**
         * On any connection, like the crawl: it is a few hundred kilobytes. The
         * covers are what wait for wifi.
         *
         * Appended rather than replaced, because replacing stops one that may
         * be halfway through making the folder.
         */
        fun enqueue(ctx: Context) {
            val request = OneTimeWorkRequestBuilder<ShareLibraryWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(ctx).enqueueUniqueWork(NAME, ExistingWorkPolicy.APPEND_OR_REPLACE, request)
        }
    }
}

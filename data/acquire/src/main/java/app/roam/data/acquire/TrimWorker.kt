package app.roam.data.acquire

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
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject

/**
 * Cuts one track's file on Drive ([FileTrimmer]).
 *
 * A worker because it is a whole download and a whole upload, and putting the
 * phone in a pocket half way through should not abandon it. Never retried: a
 * failure before the copy changed nothing, and one after it is better reported
 * than repeated -- a second attempt would keep a second original.
 */
@HiltWorker
class TrimWorker @AssistedInject constructor(
    @Assisted ctx: Context,
    @Assisted params: WorkerParameters,
    private val trimmer: FileTrimmer,
) : CoroutineWorker(ctx, params) {

    override suspend fun doWork(): Result {
        val trackId = inputData.getLong(KEY_TRACK_ID, 0L)
        return trimmer.cut(trackId).fold(
            { report ->
                Result.success(
                    workDataOf(KEY_FILE to report.fileName, KEY_KEPT_AS to report.keptAs)
                )
            },
            { failure ->
                Result.failure(workDataOf(KEY_ERROR to (failure.message ?: "Cutting the file failed")))
            },
        )
    }

    companion object {
        const val KEY_TRACK_ID = "track_id"
        const val KEY_FILE = "file"
        const val KEY_KEPT_AS = "kept_as"
        const val KEY_ERROR = "error"

        /**
         * On the one wifi-only switch, like every other large transfer: this
         * is the whole file down and the whole file back up.
         */
        fun enqueue(ctx: Context, trackId: Long, wifiOnly: Boolean) {
            val request = OneTimeWorkRequestBuilder<TrimWorker>()
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
                        .build()
                )
                .setInputData(workDataOf(KEY_TRACK_ID to trackId))
                .build()
            // KEEP: a second tap while the first cut is under way must not
            // start another, which would keep a second original.
            WorkManager.getInstance(ctx)
                .enqueueUniqueWork(uniqueName(trackId), ExistingWorkPolicy.KEEP, request)
        }

        /**
         * What to watch for the outcome. By name rather than by the request's
         * id, because KEEP may have kept an earlier request instead.
         */
        fun uniqueName(trackId: Long): String = "roam_cut_$trackId"
    }
}

package app.roam.data.acquire

import android.app.Application
import android.media.MediaMetadataRetriever
import app.roam.core.database.TrackDao
import app.roam.core.datastore.SettingsRepository
import app.roam.core.model.SourceType
import app.roam.data.catalog.metadata.DocWriter
import app.roam.data.catalog.metadata.LrcShift
import app.roam.data.source.LocalCopies
import app.roam.data.source.RemoteFile
import app.roam.data.source.SourceProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Provider

/** What cutting one track did, for the message afterwards. */
data class CutReport(
    val fileName: String,
    /** What the untouched original is called now, beside it. */
    val keptAs: String,
    /** Whether a `.lrc` beside the track was moved to match. */
    val lyricFileShifted: Boolean,
)

/**
 * Cuts a track's file to its Start at and End at, so every player plays it
 * that way and not only Roam.
 *
 * Nothing is destroyed (invariant 6d). The original is COPIED aside first, as
 * `<name>.old` -- a copy Drive makes itself, with no download -- and only then
 * are the cut bytes written into the original file. Written into, not
 * uploaded beside it, because a track's identity is its file's id (Ids.track):
 * a new file would be a new track, without its loved flag, its plays or its
 * place in a playlist. The copy is what keeps the original; the id is what
 * keeps the track.
 *
 * Everything that could fail without consequence happens first -- the
 * download, the cut, checking the cut is the length asked for -- so a failure
 * there leaves Drive exactly as it was.
 */
class FileTrimmer @Inject constructor(
    private val app: Application,
    private val youtube: YoutubeSource,
    private val tracks: TrackDao,
    private val settings: SettingsRepository,
    private val providers: Map<SourceType, @JvmSuppressWildcards Provider<SourceProvider>>,
    private val docs: DocWriter,
    private val cached: LocalCopies,
) {

    suspend fun cut(trackId: Long): Result<CutReport> = try {
        Result.success(cutOrThrow(trackId))
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (t: Throwable) {
        Result.failure(t)
    }

    private suspend fun cutOrThrow(trackId: Long): CutReport {
        val track = tracks.byId(trackId) ?: error("That track is no longer in the library")
        val start = track.startMs ?: 0L
        val end = track.endMs
        require(start > 0 || end != null) { "Set a start or an end to cut to first" }
        if (end != null) require(end > start) { "The end is before the start" }

        val fileName = track.fileName
            ?: error("Roam does not know this track's file name yet. Sync, then try again")
        val ext = fileName.substringAfterLast('.', "").lowercase()
        require(ext in CutPlan.SUPPORTED) { "Roam cannot cut .$ext files" }

        val provider = providers[SourceType.DRIVE]?.get() ?: error("No source connected")
        val root = settings.settings.first().driveFolderId ?: error("No music folder chosen")
        val segments = track.folderPath.orEmpty().split('/').filter { it.isNotBlank() }
        val folderId = provider.resolveFolder(root, segments, create = false)
            ?: error("Could not find ${track.folderPath} on Drive")

        // The folder as it is NOW, which is what the kept name must not clash
        // with -- and the check that the file is still the one Roam knows.
        val neighbours = provider.listFiles(folderId)
        val remote = neighbours.firstOrNull { it.remoteId == track.remoteId }
            ?: error("$fileName has moved or changed on Drive since the last sync. Sync, then try again")

        val work = File(app.cacheDir, "cut/$trackId").apply {
            deleteRecursively()
            mkdirs()
        }
        try {
            val original = File(work, "original.$ext")
            provider.download(track.remoteId, original)
            if (remote.sizeBytes > 0 && original.length() != remote.sizeBytes) {
                error("The download of $fileName stopped short. Try again")
            }

            val cut = File(work, "cut.$ext")
            youtube.ffmpeg(CutPlan.ffmpegArgs(original.absolutePath, cut.absolutePath, ext, start, end))
                .getOrThrow()

            val measured = lengthOf(cut) ?: error("Roam could not read the cut file back, so nothing was changed")
            val expected = CutPlan.expectedLength(start, end, lengthOf(original))
            if (expected != null && !CutPlan.isRightLength(expected, measured)) {
                error("The cut came out ${measured / 1000}s long instead of ${expected / 1000}s, so nothing was changed")
            }

            // The point of no return, in the safe order: keep, then replace.
            val keptAs = CutPlan.archiveName(fileName, neighbours.map { it.name })
            provider.copy(track.remoteId, keptAs)
            provider.overwrite(track.remoteId, cut)

            // The trims are IN the file now; leaving them set would cut it twice.
            tracks.markCut(trackId, measured, cut.length())
            // The same id with different bytes: whatever this phone has of the
            // old ones would otherwise go on playing, uncut.
            cached.forget(track.remoteId)

            if (start > 0) {
                track.syncedLyrics?.let { synced ->
                    tracks.setLyrics(
                        id = trackId,
                        plain = track.lyrics,
                        synced = LrcShift.earlier(synced, start),
                        at = track.lyricsAttemptedAt ?: System.currentTimeMillis(),
                    )
                }
            }
            val shifted = if (start > 0) shiftLyricFile(provider, fileName, neighbours, start, work) else false

            // The index states the trims and the length, both of which just
            // changed. Only rewritten where one exists: cutting a file is not
            // a request to start writing metadata files.
            if (docs.hasDocument(track.albumId)) docs.writeAlbum(track.albumId)

            return CutReport(fileName = fileName, keptAs = keptAs, lyricFileShifted = shifted)
        } finally {
            work.deleteRecursively()
        }
    }

    /**
     * Moves a `.lrc` beside the track to match, keeping its original the same
     * way the audio's is kept. Other players read that file, and a cut intro
     * would otherwise leave every line late in all of them.
     */
    private suspend fun shiftLyricFile(
        provider: SourceProvider,
        fileName: String,
        neighbours: List<RemoteFile>,
        startMs: Long,
        work: File,
    ): Boolean {
        val lrcName = fileName.substringBeforeLast('.') + ".lrc"
        val lrc = neighbours.firstOrNull { it.name.equals(lrcName, ignoreCase = true) } ?: return false
        val text = String(provider.read(lrc.remoteId), Charsets.UTF_8).removePrefix("\uFEFF")
        val moved = LrcShift.earlier(text, startMs)
        if (moved == text) return false

        val out = File(work, lrc.name).apply { writeText(moved, Charsets.UTF_8) }
        provider.copy(lrc.remoteId, CutPlan.archiveName(lrc.name, neighbours.map { it.name }))
        provider.overwrite(lrc.remoteId, out)
        return true
    }

    /** The length of a local file, from Android's own reader rather than a guess. */
    private suspend fun lengthOf(file: File): Long? = withContext(Dispatchers.IO) {
        val reader = MediaMetadataRetriever()
        try {
            reader.setDataSource(file.absolutePath)
            reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.takeIf { it > 0 }
        } catch (t: RuntimeException) {
            null
        } finally {
            runCatching { reader.release() }
        }
    }
}

package app.roam.core.database

import androidx.room.Dao
import androidx.room.Query
import androidx.room.RawQuery
import androidx.sqlite.db.SupportSQLiteQuery

/** What it takes to send a track's audio to a browser. */
data class StreamRow(
    val remoteId: String,
    val fileName: String?,
    val mimeType: String,
    val sizeBytes: Long,
    val durationMs: Long,
    val startMs: Long?,
    val endMs: Long?,
)

/**
 * The library, read for the web interface.
 *
 * BLOCKING for the reason [QueueDao] is: each request is answered on one of
 * the server's own threads. And read-only like it, which is what keeps
 * invariant 12 checkable -- nothing the web holds can write.
 */
@Dao
interface BrowseDao {
    @RawQuery fun tracks(query: SupportSQLiteQuery): List<TrackListItem>
    @RawQuery fun albums(query: SupportSQLiteQuery): List<AlbumListItem>
    @RawQuery fun artists(query: SupportSQLiteQuery): List<ArtistListItem>
    @RawQuery fun count(query: SupportSQLiteQuery): Int

    @Query("""
        SELECT remoteId, fileName, mimeType, sizeBytes, durationMs, startMs, endMs
        FROM tracks WHERE id = :id
    """)
    fun stream(id: Long): StreamRow?

    @Query("""
        SELECT id, loved, skipCount, lastPlayedAt FROM tracks
        WHERE hidden = 0 AND missing = 0 AND (:lovedOnly = 0 OR loved = 1)
    """)
    fun shuffleCandidates(lovedOnly: Boolean): List<ShuffleRow>
}

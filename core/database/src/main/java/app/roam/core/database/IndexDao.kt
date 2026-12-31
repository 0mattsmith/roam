package app.roam.core.database

import androidx.room.Dao
import androidx.room.Query

/** An artist as the shared index carries it. */
data class IndexArtistRow(
    val id: Long,
    val name: String,
    val sortName: String,
    val groupArtistId: Long?,
    val artworkId: String?,
    val logoArtworkId: String?,
    val bannerArtworkId: String?,
    val preferLogo: Boolean,
)

data class IndexAlbumRow(
    val id: Long,
    val title: String,
    val sortTitle: String,
    val artistId: Long,
    val compilation: Boolean,
    val year: Int?,
    val artworkId: String?,
    val addedAt: Long,
)

data class IndexTrackRow(
    val id: Long,
    val remoteId: String,
    val title: String,
    val artistId: Long,
    val albumId: Long,
    val trackNo: Int?,
    val discNo: Int?,
    val year: Int?,
    val originalYear: Int?,
    val genre: String?,
    val durationMs: Long,
    val sizeBytes: Long,
    val fileName: String?,
    val folderPath: String?,
    val artworkId: String?,
    val startMs: Long?,
    val endMs: Long?,
    val volumePercent: Int,
    val loudnessLufs: Float?,
    val hidden: Boolean,
    val loved: Boolean,
    val lovedAt: Long?,
    val playCount: Int,
    val skipCount: Int,
    val lastPlayedAt: Long?,
    val addedAt: Long,
    /** Nobody has vouched for the title; see [DocTrackRow.isGuess]. */
    val guess: Boolean,
    /** Corrected on the phone, and not in a document yet. */
    val edited: Boolean,
)

/**
 * The whole library, read out for the index that goes to the source.
 *
 * Tracks come a batch at a time by id (invariant 8), and in id order, so the
 * same library always writes the same bytes and an unchanged one uploads
 * nothing. Hidden tracks are in it, flagged: the desktop has to know a track
 * was removed to keep it removed. Missing ones are not, because there is no
 * file to play.
 */
@Dao
interface IndexDao {
    @Query("""
        SELECT id, name, sortName, groupArtistId, artworkId, logoArtworkId,
               bannerArtworkId, preferLogo
        FROM artists ORDER BY id
    """)
    suspend fun artists(): List<IndexArtistRow>

    @Query("""
        SELECT id, title, sortTitle, artistId, compilation, year, artworkId, addedAt
        FROM albums ORDER BY id
    """)
    suspend fun albums(): List<IndexAlbumRow>

    @Query("""
        SELECT id, remoteId, title, artistId, albumId, trackNo, discNo, year,
               originalYear, genre, durationMs, sizeBytes, fileName, folderPath,
               artworkId, startMs, endMs, volumePercent, loudnessLufs, hidden,
               loved, lovedAt, playCount, skipCount, lastPlayedAt, addedAt,
               (userEdited = 0 AND fromDoc = 0 AND tagState != 'OK') AS guess,
               userEdited AS edited
        FROM tracks WHERE missing = 0 AND id > :after ORDER BY id LIMIT :limit
    """)
    suspend fun tracksAfter(after: Long, limit: Int): List<IndexTrackRow>

    /**
     * Every picture the desktop can ask for: artists', albums', and a track's
     * own only on a compilation. Elsewhere a track's picture is its album's,
     * and one file per track of a big library is a lot to put on a Drive.
     */
    @Query("""
        SELECT artworkId FROM artists WHERE artworkId IS NOT NULL
        UNION SELECT logoArtworkId FROM artists WHERE logoArtworkId IS NOT NULL
        UNION SELECT bannerArtworkId FROM artists WHERE bannerArtworkId IS NOT NULL
        UNION SELECT artworkId FROM albums WHERE artworkId IS NOT NULL
        UNION SELECT t.artworkId FROM tracks t JOIN albums al ON al.id = t.albumId
              WHERE t.artworkId IS NOT NULL AND al.compilation = 1
                AND t.hidden = 0 AND t.missing = 0
    """)
    suspend fun pictures(): List<String>
}

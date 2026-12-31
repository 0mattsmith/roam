package app.roam.data.catalog

import app.roam.core.database.AlbumListItem
import app.roam.core.database.ArtistListItem
import app.roam.core.database.BrowseDao
import app.roam.core.database.ShuffleRow
import app.roam.core.database.StreamRow
import app.roam.core.database.TrackListItem
import app.roam.core.model.AlbumSort
import app.roam.core.model.ArtistSort
import app.roam.core.model.TrackSort
import javax.inject.Inject

/** An artist and everything of theirs, as the phone's artist page shows it. */
data class ArtistContents(
    val artist: ArtistListItem,
    val albums: List<AlbumListItem>,
    val appearsOn: List<AlbumListItem>,
)

data class AlbumContents(val album: AlbumListItem, val tracks: List<TrackListItem>)

data class SearchContents(
    val artists: List<ArtistListItem>,
    val albums: List<AlbumListItem>,
    val songs: List<TrackListItem>,
    val artistCount: Int,
    val albumCount: Int,
    val songCount: Int,
)

/**
 * The library for a caller that asks a page at a time on a thread of its own:
 * the web interface. The queries are [LibraryQueries]', so a list in the
 * browser is the phone's list, hidden tracks and grouped artists included.
 */
class LibraryReader @Inject constructor(private val dao: BrowseDao) {

    fun artists(limit: Int, offset: Int): List<ArtistListItem> =
        dao.artists(LibraryQueries.artistsPage(ArtistSort.NAME, limit, offset))

    fun albums(sort: AlbumSort, limit: Int, offset: Int): List<AlbumListItem> =
        dao.albums(LibraryQueries.albumsPage(sort, limit, offset))

    fun songs(sort: TrackSort, limit: Int, offset: Int): List<TrackListItem> =
        dao.tracks(LibraryQueries.tracksPage(sort, limit, offset))

    fun loved(sort: TrackSort, limit: Int, offset: Int): List<TrackListItem> =
        dao.tracks(LibraryQueries.lovedTracksPage(sort, limit, offset))

    fun artist(id: Long): ArtistContents? {
        val artist = dao.artists(LibraryQueries.artistsForId(id)).firstOrNull() ?: return null
        return ArtistContents(
            artist = artist,
            albums = dao.albums(LibraryQueries.albumsForArtist(id)),
            appearsOn = dao.albums(LibraryQueries.appearsOnForArtist(id)),
        )
    }

    fun album(id: Long): AlbumContents? {
        val album = dao.albums(LibraryQueries.albumsForId(id)).firstOrNull() ?: return null
        return AlbumContents(album, dao.tracks(LibraryQueries.tracksForAlbum(id)))
    }

    fun artistSongs(id: Long, limit: Int): List<TrackListItem> =
        dao.tracks(LibraryQueries.tracksForArtistLimited(id, TrackSort.ALBUM, limit))

    fun search(term: String, limit: Int): SearchContents = SearchContents(
        artists = dao.artists(LibraryQueries.searchArtists(term, limit)),
        albums = dao.albums(LibraryQueries.searchAlbums(term, limit)),
        songs = dao.tracks(LibraryQueries.searchTracks(term, limit)),
        artistCount = dao.count(LibraryQueries.searchArtistsCount(term)),
        albumCount = dao.count(LibraryQueries.searchAlbumsCount(term)),
        songCount = dao.count(LibraryQueries.searchTracksCount(term)),
    )

    fun shuffleCandidates(lovedOnly: Boolean): List<ShuffleRow> = dao.shuffleCandidates(lovedOnly)

    /** Rows for [ids], in that order: SQL returns them in whatever order it likes. */
    fun songsInOrder(ids: List<Long>): List<TrackListItem> {
        if (ids.isEmpty()) return emptyList()
        val byId = dao.tracks(LibraryQueries.tracksForIds(ids)).associateBy { it.id }
        return ids.mapNotNull { byId[it] }
    }

    fun stream(id: Long): StreamRow? = dao.stream(id)
}

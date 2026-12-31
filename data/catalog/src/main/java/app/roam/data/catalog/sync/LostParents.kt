package app.roam.data.catalog.sync

import app.roam.core.model.Ids

/** Names to file a track under again. */
data class Filing(val artist: String, val albumArtist: String, val album: String)

/**
 * Works out where a track belonged when the artist or album it points at is
 * no longer there.
 *
 * The name went with the row, but the id left behind is a hash of it
 * (invariant 7), so a guess can be PROVED: the candidate that hashes to the id
 * is the very name that was lost. Only when none does is it a guess, and the
 * folder's answer beats a track that is in no list at all.
 */
object LostParents {

    /**
     * @param artist the track's own artist, when that row survives.
     * @param album the album's title, when that row survives.
     * @param albumArtist the album's artist, when both of those rows survive.
     * @param storedAlbumArtist the name kept on the track itself.
     */
    fun filing(
        artistId: Long,
        albumId: Long,
        artist: String?,
        album: String?,
        albumArtist: String?,
        storedAlbumArtist: String?,
        path: Filing,
    ): Filing {
        val names = listOfNotNull(storedAlbumArtist, albumArtist, artist, path.albumArtist, path.artist)
            .filter { it.isNotBlank() }
        val titles = listOfNotNull(album, path.album)

        val whoseAlbum = albumArtist
            ?: names.firstOrNull { name -> titles.any { Ids.album(name, it) == albumId } }
            ?: names.first()
        return Filing(
            artist = artist ?: names.firstOrNull { Ids.artist(it) == artistId } ?: whoseAlbum,
            albumArtist = whoseAlbum,
            album = titles.first(),
        )
    }
}

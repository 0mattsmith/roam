package app.roam.data.catalog.sync

import app.roam.core.model.Ids
import org.junit.Assert.assertEquals
import org.junit.Test

class LostParentsTest {

    private val folder = Filing(artist = "Oasis", albumArtist = "Oasis", album = "Morning Glory")

    private fun lost(
        artistId: Long = Ids.artist("Oasis"),
        albumId: Long = Ids.album("Oasis", "Morning Glory"),
        artist: String? = null,
        album: String? = null,
        albumArtist: String? = null,
        stored: String? = null,
    ) = LostParents.filing(artistId, albumId, artist, album, albumArtist, stored, folder)

    @Test fun `the folder's own names are proved by the ids`() {
        assertEquals(folder, lost())
    }

    @Test fun `a corrected artist is recovered from the name kept on the track`() {
        val found = lost(
            artistId = Ids.artist("Noel Gallagher"),
            albumId = Ids.album("Noel Gallagher", "Morning Glory"),
            stored = "Noel Gallagher",
        )
        assertEquals(Filing("Noel Gallagher", "Noel Gallagher", "Morning Glory"), found)
    }

    @Test fun `what survives is kept, whatever the folder says`() {
        val found = lost(artist = "Blur", album = "Parklife", albumArtist = "Various Artists")
        assertEquals(Filing("Blur", "Various Artists", "Parklife"), found)
    }

    @Test fun `a guest artist nothing remembers falls back to the album's`() {
        val found = lost(
            artistId = Ids.artist("Somebody Else"), albumId = Ids.album("Various Artists", "Now 30"),
            album = "Now 30", albumArtist = "Various Artists", stored = "Various Artists",
        )
        assertEquals("Various Artists", found.artist)
        assertEquals("Now 30", found.album)
    }
}

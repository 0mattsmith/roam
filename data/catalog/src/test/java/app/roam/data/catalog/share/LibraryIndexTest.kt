package app.roam.data.catalog.share

import app.roam.core.database.IndexAlbumRow
import app.roam.core.database.IndexArtistRow
import app.roam.core.database.IndexTrackRow
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.StringWriter

class LibraryIndexTest {

    private val artist = IndexArtistRow(
        id = -9007199254740993, name = "Oasis", sortName = "oasis", groupArtistId = null,
        artworkId = "aa", logoArtworkId = null, bannerArtworkId = null, preferLogo = false,
    )
    private val album = IndexAlbumRow(
        id = 5, title = "Definitely \"Maybe\"", sortTitle = "definitely maybe", artistId = artist.id,
        compilation = false, year = 1994, artworkId = "bb", addedAt = 7,
    )

    private fun track(id: Long, loved: Boolean = false, hidden: Boolean = false) = IndexTrackRow(
        id = id, remoteId = "f$id", title = "Song $id", artistId = artist.id, albumId = 5,
        trackNo = 1, discNo = null, year = null, originalYear = null, genre = null,
        durationMs = 1000, sizeBytes = 2000, fileName = "x.mp3", folderPath = "Oasis",
        artworkId = null, startMs = null, endMs = null, volumePercent = 0,
        loudnessLufs = -9.123456f, hidden = hidden, loved = loved, lovedAt = null,
        playCount = 0, skipCount = 0, lastPlayedAt = null, addedAt = 3,
        guess = false, edited = loved,
    )

    private fun write(vararg batches: List<IndexTrackRow>): String = StringWriter().also { out ->
        val index = LibraryIndex(out)
        index.begin(listOf(artist), listOf(album))
        batches.forEach { index.tracks(it) }
        index.end()
    }.toString()

    @Test fun `batches join into one valid document`() {
        val json = JSONObject(write(listOf(track(1), track(2)), emptyList(), listOf(track(3))))
        assertEquals(1, json.getInt("version"))
        assertEquals(3, json.getJSONArray("tracks").length())
        assertEquals("Definitely \"Maybe\"", json.getJSONArray("albums").getJSONObject(0).getString("title"))
    }

    @Test fun `an empty library is still a document`() {
        assertEquals(0, JSONObject(write()).getJSONArray("tracks").length())
    }

    @Test fun `ids are strings, because JavaScript would round them`() {
        val json = JSONObject(write(listOf(track(1))))
        assertEquals("-9007199254740993", json.getJSONArray("artists").getJSONObject(0).get("id"))
        assertEquals("-9007199254740993", json.getJSONArray("tracks").getJSONObject(0).get("artist"))
    }

    @Test fun `a removed track is in it and says so, and what is unset is left out`() {
        val rows = JSONObject(write(listOf(track(1, hidden = true), track(2, loved = true)))).getJSONArray("tracks")
        assertTrue(rows.getJSONObject(0).getBoolean("hidden"))
        assertFalse(rows.getJSONObject(0).has("loved"))
        assertTrue(rows.getJSONObject(1).getBoolean("loved"))
        assertFalse(rows.getJSONObject(1).has("plays"))
        assertTrue(rows.getJSONObject(1).getBoolean("edited"))
        assertFalse(rows.getJSONObject(1).has("guess"))
        assertEquals(-9.12, rows.getJSONObject(0).getDouble("lufs"), 0.0001)
    }

    @Test fun `the same library gives the same bytes`() {
        assertEquals(write(listOf(track(1))), write(listOf(track(1))))
    }
}

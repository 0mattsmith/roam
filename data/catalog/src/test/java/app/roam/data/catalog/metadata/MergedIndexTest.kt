package app.roam.data.catalog.metadata

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The copies Roam left while its lookup could not see a json file. */
class MergedIndexTest {

    private fun copy(track: Int, title: String, extra: String = "") = JSONObject(
        """{"schema":1,"album_artist":"Oasis","album_title":"Morning Glory"$extra,
           "tracks":[{"track":$track,"title":"$title","file":"0$track.mp3"}]}"""
    )

    private fun merge(vararg newestFirst: JSONObject) = JSONObject(DocBuilder.merged(newestFirst.toList()))

    @Test fun `a track from every copy, in order`() {
        val tracks = merge(copy(3, "c"), copy(1, "a"), copy(2, "b")).getJSONArray("tracks")
        assertEquals(listOf("a", "b", "c"), (0..2).map { tracks.getJSONObject(it).getString("title") })
    }

    @Test fun `the newest copy of a track wins, and its album fields`() {
        val out = merge(copy(1, "new", ""","year":1996"""), copy(1, "old", ""","year":1995"""))
        assertEquals("new", out.getJSONArray("tracks").getJSONObject(0).getString("title"))
        assertEquals(1, out.getJSONArray("tracks").length())
        assertEquals(1996, out.getInt("year"))
    }

    @Test fun `what only an older copy has is kept, but nothing cleared comes back`() {
        val out = merge(
            copy(1, "a"),
            copy(2, "b", ""","year":1995,"musicbrainz_release_id":"mb","mine":{"x":1},"previous_artwork":["cover1.jpg"]"""),
        )
        assertEquals("mb", out.getString("musicbrainz_release_id"))
        assertEquals(1, out.getJSONObject("mine").getInt("x"))
        assertEquals("cover1.jpg", out.getJSONArray("previous_artwork").getString(0))
        assertFalse(out.has("year"))
    }

    @Test fun `the result is an index Roam reads`() {
        val doc = LibraryDocs.album(DocBuilder.merged(listOf(copy(1, "a"), copy(2, "b"))))
        assertNotNull(doc)
        assertEquals(2, doc?.tracks?.size)
    }

    @Test fun `the desktop's mark is read, and gone once the phone writes`() {
        val doc = LibraryDocs.album(
            """{"schema":1,"album_artist":"A","album_title":"B","edited_at":"2026-12-31T00:00:00Z",
               "tracks":[{"title":"t","file":"1.mp3","edited_at":"2026-12-31T00:00:00Z"},{"title":"u","file":"2.mp3"}]}"""
        )
        assertNotNull(doc?.editedAt)
        assertNotNull(doc?.tracks?.get(0)?.editedAt)
        assertTrue(doc?.tracks?.get(1)?.editedAt == null)
    }
}

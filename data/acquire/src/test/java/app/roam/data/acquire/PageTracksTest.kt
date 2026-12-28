package app.roam.data.acquire

import app.roam.core.model.FolderNames
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * An album page, offered whole. Getting the folder wrong here files a whole
 * album somewhere Roam cannot move it from (invariant 6d), so a page that is
 * not one album is not offered whole at all.
 */
class PageTracksTest {

    private fun track(
        title: String,
        artist: String = "Low",
        album: String? = "Things We Lost in the Fire",
        year: Int? = 2001,
        n: Int = 0,
    ) = YoutubeResult(
        videoId = "id$n$title",
        title = title,
        artist = artist,
        album = album,
        year = year,
        durationSec = 200,
        thumbnailUrl = null,
        creditedTitle = title,
        creditedArtist = artist,
        extracted = true,
        link = "https://low.bandcamp.com/track/${title.lowercase().replace(' ', '-')}",
    )

    private val page = listOf(track("Sunflower"), track("Whore"), track("Dinosaur Act"))

    @Test
    fun `an album page is one album`() {
        assertEquals("Things We Lost in the Fire", PageTracks.album(page))
    }

    @Test
    fun `a playlist of different records is not offered whole`() {
        assertNull(PageTracks.album(page + track("Lazy", album = "The Great Destroyer")))
        assertNull(PageTracks.placement(page + track("Lazy", album = "The Great Destroyer")))
    }

    @Test
    fun `one track, or no album named, is not an album`() {
        assertNull(PageTracks.album(listOf(track("Sunflower"))))
        assertNull(PageTracks.album(listOf(track("One", album = null), track("Two", album = null))))
    }

    @Test
    fun `album names that differ only in punctuation are one album`() {
        assertEquals(
            "Things We Lost in the Fire",
            PageTracks.album(listOf(track("Sunflower"), track("Whore", album = "Things We Lost In The Fire!"))),
        )
    }

    @Test
    fun `one act files under that act`() {
        val placement = PageTracks.placement(page)!!
        assertEquals("Low", placement.albumArtist)
        assertEquals("Low", placement.artist)
        assertEquals(2001, placement.year)
        assertTrue(!placement.compilation)
    }

    @Test
    fun `a label compilation files under Various Artists`() {
        val comp = listOf(
            track("A", artist = "Low", album = "Kranky 25"),
            track("B", artist = "Labradford", album = "Kranky 25"),
        )
        val placement = PageTracks.placement(comp)!!
        assertEquals(FolderNames.VARIOUS_ARTISTS, placement.albumArtist)
        assertTrue(placement.compilation)
    }

    @Test
    fun `the year most tracks give wins`() {
        val reissue = listOf(track("A", year = 2001), track("B", year = 2001), track("C", year = 2021))
        assertEquals(2001, PageTracks.placement(reissue)!!.year)
    }

    @Test
    fun `tracks are numbered in the page's order and keep their own pages`() {
        val requests = PageTracks.requests(page, PageTracks.placement(page)!!)
        assertEquals(listOf(1, 2, 3), requests.map { it.trackNo })
        assertEquals(listOf("Sunflower", "Whore", "Dinosaur Act"), requests.map { it.title })
        assertEquals(page.map { it.url }, requests.map { it.url })
        assertTrue(requests.all { it.album == "Things We Lost in the Fire" })
    }
}

package app.roam.data.acquire

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What the search box takes for a link or an id. A miss one way sends a link
 * to the catalogues as words; a miss the other way stops a band being searched
 * for at all -- "M83" is a band, not Discogs master 83.
 */
class ManualQueryTest {

    private val mbid = "1f1e2d3c-4b5a-4968-8776-655443322110"

    private fun link(text: String) = ManualQuery.parse(text) as? ManualQuery.Link

    @Test
    fun `links from anywhere yt-dlp reads are links`() {
        assertEquals("https://soundcloud.com/act/track", link("https://soundcloud.com/act/track")?.url)
        assertEquals("https://act.bandcamp.com/album/record", link("https://act.bandcamp.com/album/record")?.url)
        assertEquals("https://youtu.be/dQw4w9WgXcQ", link("https://youtu.be/dQw4w9WgXcQ")?.url)
        assertTrue(ManualQuery.parse("https://soundcloud.com/act/track")!!.replacesSearch)
    }

    @Test
    fun `a link wrapped in words is found, without its full stop`() {
        assertEquals(
            "https://soundcloud.com/act/track",
            link("Listen to this: https://soundcloud.com/act/track.")?.url,
        )
    }

    @Test
    fun `a link pasted without its scheme still is one`() {
        assertEquals("https://soundcloud.com/act/track", link("soundcloud.com/act/track")?.url)
        assertEquals("https://youtu.be/dQw4w9WgXcQ", link("youtu.be/dQw4w9WgXcQ")?.url)
    }

    @Test
    fun `musicbrainz addresses are read as the id they name`() {
        assertEquals(
            ManualQuery.MusicBrainzId(mbid, ManualQuery.MusicBrainzId.Kind.RELEASE),
            ManualQuery.parse("https://musicbrainz.org/release/$mbid"),
        )
        assertEquals(
            ManualQuery.MusicBrainzId(mbid, ManualQuery.MusicBrainzId.Kind.RELEASE_GROUP),
            ManualQuery.parse("https://musicbrainz.org/release-group/$mbid"),
        )
        assertEquals(
            ManualQuery.MusicBrainzId(mbid, ManualQuery.MusicBrainzId.Kind.RECORDING),
            ManualQuery.parse("https://beta.musicbrainz.org/recording/$mbid?x=1"),
        )
        assertEquals(
            ManualQuery.MusicBrainzId(mbid, ManualQuery.MusicBrainzId.Kind.ARTIST),
            ManualQuery.parse("musicbrainz.org/artist/$mbid"),
        )
    }

    @Test
    fun `a bare musicbrainz id could name anything`() {
        val parsed = ManualQuery.parse(mbid.uppercase())
        assertEquals(ManualQuery.MusicBrainzId(mbid, kind = null), parsed)
        assertTrue(parsed!!.replacesSearch)
    }

    @Test
    fun `discogs addresses, in every shape discogs has used`() {
        val release = ManualQuery.DiscogsId.Kind.RELEASE
        assertEquals(ManualQuery.DiscogsId("1234567", release), ManualQuery.parse("https://www.discogs.com/release/1234567-Oasis-Definitely-Maybe"))
        assertEquals(ManualQuery.DiscogsId("1234567", release), ManualQuery.parse("https://www.discogs.com/Oasis-Definitely-Maybe/release/1234567"))
        assertEquals(ManualQuery.DiscogsId("1234567", release), ManualQuery.parse("https://www.discogs.com/de/release/1234567"))
        assertEquals(ManualQuery.DiscogsId("1234567", release), ManualQuery.parse("https://www.discogs.com/sell/release/1234567"))
        assertEquals(ManualQuery.DiscogsId("1234567", release), ManualQuery.parse("https://api.discogs.com/releases/1234567"))
        assertEquals(
            ManualQuery.DiscogsId("8888", ManualQuery.DiscogsId.Kind.MASTER),
            ManualQuery.parse("https://www.discogs.com/master/8888-Oasis-Definitely-Maybe"),
        )
        assertEquals(
            ManualQuery.DiscogsId("40", ManualQuery.DiscogsId.Kind.ARTIST),
            ManualQuery.parse("https://www.discogs.com/artist/40-Oasis"),
        )
    }

    @Test
    fun `discogs shorthand, in brackets or long enough to be an id`() {
        assertEquals(ManualQuery.DiscogsId("123", ManualQuery.DiscogsId.Kind.RELEASE), ManualQuery.parse("[r123]"))
        assertEquals(ManualQuery.DiscogsId("456", ManualQuery.DiscogsId.Kind.MASTER), ManualQuery.parse("[m456]"))
        assertEquals(ManualQuery.DiscogsId("789", ManualQuery.DiscogsId.Kind.ARTIST), ManualQuery.parse("[a789]"))
        assertEquals(ManualQuery.DiscogsId("1234567", ManualQuery.DiscogsId.Kind.RELEASE), ManualQuery.parse("r1234567"))
    }

    @Test
    fun `bands named like shorthand are still bands`() {
        assertNull(ManualQuery.parse("M83"))
        assertNull(ManualQuery.parse("a1"))
        assertNull(ManualQuery.parse("R5"))
    }

    @Test
    fun `a bare number is asked about, and searched for as well`() {
        val parsed = ManualQuery.parse("1234567")
        assertEquals(ManualQuery.DiscogsId("1234567", kind = null), parsed)
        assertFalse(parsed!!.replacesSearch)
    }

    @Test
    fun `a year or a short number is just a title`() {
        assertNull(ManualQuery.parse("1989"))
        assertNull(ManualQuery.parse("2112"))
        assertNull(ManualQuery.parse("808"))
        assertNull(ManualQuery.parse("21"))
    }

    @Test
    fun `ordinary words are words`() {
        assertNull(ManualQuery.parse("Oasis"))
        assertNull(ManualQuery.parse("Definitely Maybe"))
        assertNull(ManualQuery.parse("AC/DC"))
        assertNull(ManualQuery.parse("Mr. Brightside"))
        assertNull(ManualQuery.parse("1.0/2"))
        assertNull(ManualQuery.parse("   "))
        assertNull(ManualQuery.parse(null))
    }

    @Test
    fun `sites are named the way people name them`() {
        assertEquals("YouTube Music", ManualQuery.siteName("https://music.youtube.com/watch?v=x"))
        assertEquals("YouTube", ManualQuery.siteName("https://www.youtube.com/playlist?list=x"))
        assertEquals("Bandcamp", ManualQuery.siteName("https://act.bandcamp.com/album/record"))
        assertEquals("SoundCloud", ManualQuery.siteName("https://m.soundcloud.com/act/track"))
        assertEquals("Mixcloud", ManualQuery.siteName("https://www.mixcloud.com/act/set/"))
        assertEquals("example.org", ManualQuery.siteName("https://www.example.org/song"))
    }
}

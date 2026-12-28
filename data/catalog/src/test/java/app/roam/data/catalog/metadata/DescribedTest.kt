package app.roam.data.catalog.metadata

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Which tracks a fresh install can leave shut. Wrong one way and the fresh start
 * reads every file anyway; wrong the other and a track shows a title or a length
 * nothing vouched for, with no tag read coming to correct it.
 */
class DescribedTest {

    private fun entry(
        title: String? = "Rock 'n' Roll Star",
        track: Int? = 1,
        durationMs: Long? = 323_456,
    ) = AlbumTrackEntry(
        file = "01 Rock 'n' Roll Star.mp3",
        external = null,
        trackMeta = null,
        lyrics = null,
        title = title,
        artist = null,
        disc = 1,
        track = track,
        durationMs = durationMs,
    )

    @Test
    fun `a title, a number, a length and a genre are everything the tags would say`() {
        assertTrue(Described.fully(entry(), genre = "Britpop"))
    }

    @Test
    fun `a decade is as good a genre as any`() {
        // What a smart playlist is built on is whatever the person filed it
        // under, and "90s Britpop" is a genre for that purpose.
        assertTrue(Described.fully(entry(), genre = "90s Britpop"))
    }

    @Test
    fun `no genre means the file is opened, because the file may have one`() {
        assertFalse(Described.fully(entry(), genre = null))
        assertFalse(Described.fully(entry(), genre = "  "))
    }

    @Test
    fun `a title made from the file name is not a title anyone wrote`() {
        assertFalse(Described.fully(entry(title = null), genre = "Britpop"))
        assertFalse(Described.fully(entry(title = ""), genre = "Britpop"))
    }

    @Test
    fun `an unnumbered track is opened, for its number`() {
        assertFalse(Described.fully(entry(track = null), genre = "Britpop"))
    }

    @Test
    fun `no length, or a length of nothing, is opened`() {
        assertFalse(Described.fully(entry(durationMs = null), genre = "Britpop"))
        assertFalse(Described.fully(entry(durationMs = 0), genre = "Britpop"))
    }
}

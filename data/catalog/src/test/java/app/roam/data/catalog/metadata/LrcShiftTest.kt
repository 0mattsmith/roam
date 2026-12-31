package app.roam.data.catalog.metadata

import org.junit.Assert.assertEquals
import org.junit.Test

/** Lyrics after the intro was cut off the file: every line as much earlier. */
class LrcShiftTest {

    @Test
    fun `every line moves earlier by what was cut`() {
        val lrc = "[00:12.50]First line\n[01:02.00]Second line"
        assertEquals("[00:02.50]First line\n[00:52.00]Second line", LrcShift.earlier(lrc, 10_000))
    }

    @Test
    fun `metadata tags and blank lines are left alone`() {
        val lrc = "[ar:Oasis]\n[ti:Wonderwall]\n\n[00:20.00]Today is gonna be the day"
        assertEquals(
            "[ar:Oasis]\n[ti:Wonderwall]\n\n[00:10.00]Today is gonna be the day",
            LrcShift.earlier(lrc, 10_000),
        )
    }

    @Test
    fun `a line sung inside the cut is gone, a repeat after it stays`() {
        val lrc = "[00:05.00]Count in\n[00:08.00][00:40.00]Chorus"
        assertEquals("[00:30.00]Chorus", LrcShift.earlier(lrc, 10_000))
    }

    @Test
    fun `milliseconds survive when centiseconds would round them`() {
        assertEquals("[00:02.345]Words", LrcShift.earlier("[00:12.345]Words", 10_000))
    }

    @Test
    fun `nothing cut means nothing changes`() {
        val lrc = "[00:12.50]First line"
        assertEquals(lrc, LrcShift.earlier(lrc, 0))
    }

    @Test
    fun `the parser reads the moved lyrics as the right times`() {
        val moved = LrcShift.earlier("[00:12.50]A\n[01:02.00]B", 10_000)
        assertEquals(listOf(2_500L, 52_000L), LrcLib.parseLrc(moved).map { it.atMs })
    }
}

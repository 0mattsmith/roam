package app.roam.data.acquire

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Cutting someone's file: the kept original must never collide with anything
 * already there, and the arguments must keep the tags, the cover and every
 * bit of the audio that was asked for.
 */
class CutPlanTest {

    @Test
    fun `the original is kept with old after its extension, so nothing lists it as audio`() {
        assertEquals("01 Song.mp3.old", CutPlan.archiveName("01 Song.mp3", listOf("01 Song.mp3", "cover.jpg")))
    }

    @Test
    fun `a track cut twice keeps both originals`() {
        assertEquals(
            "01 Song.mp3.old2",
            CutPlan.archiveName("01 Song.mp3", listOf("01 Song.mp3", "01 Song.mp3.old")),
        )
        assertEquals(
            "01 Song.mp3.old3",
            CutPlan.archiveName("01 Song.mp3", listOf("01 SONG.MP3.OLD", "01 Song.mp3.old2")),
        )
    }

    @Test
    fun `a lossy file is copied, never encoded`() {
        val args = CutPlan.ffmpegArgs(input = "in.mp3", output = "out.mp3", ext = "mp3", startMs = 10_000, endMs = 200_500)
        assertEquals(listOf("-ss", "10.000"), args.slice(args.indexOf("-ss")..args.indexOf("-ss") + 1))
        assertEquals("190.500", args[args.indexOf("-t") + 1])
        assertEquals("copy", args[args.indexOf("-c") + 1])
        assertFalse("-c:a" in args)
        assertTrue(args.indexOf("-ss") < args.indexOf("-i"))
        assertEquals("out.mp3", args.last())
    }

    @Test
    fun `a flac is re-encoded, losslessly, so its header states the new length`() {
        val args = CutPlan.ffmpegArgs(input = "in.flac", output = "out.flac", ext = "flac", startMs = 0, endMs = 60_000)
        assertEquals("flac", args[args.indexOf("-c:a") + 1])
        assertFalse("-ss" in args)
    }

    @Test
    fun `only an end cuts nothing from the front, only a start runs to the end`() {
        assertFalse("-ss" in CutPlan.ffmpegArgs(input = "a", output = "b", ext = "m4a", startMs = 0, endMs = 30_000))
        assertFalse("-t" in CutPlan.ffmpegArgs(input = "a", output = "b", ext = "m4a", startMs = 5_000, endMs = null))
        assertTrue("+faststart" in CutPlan.ffmpegArgs(input = "a", output = "b", ext = "m4a", startMs = 5_000, endMs = null))
    }

    @Test
    fun `the length asked for, and whether it came out that way`() {
        assertEquals(190_500L, CutPlan.expectedLength(10_000, 200_500, originalMs = 300_000))
        assertEquals(290_000L, CutPlan.expectedLength(10_000, null, originalMs = 300_000))
        assertNull(CutPlan.expectedLength(10_000, null, originalMs = null))
        assertTrue(CutPlan.isRightLength(190_500, 190_520))
        assertFalse(CutPlan.isRightLength(190_500, 300_000))
        assertFalse(CutPlan.isRightLength(190_500, 0))
    }
}

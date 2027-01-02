package app.roam.data.acquire

import app.roam.core.model.DownloadFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ConvertPlanTest {

    @Test
    fun `the original format converts nothing`() {
        for (ext in listOf("m4a", "mp3", "opus", "webm", "flac")) {
            assertNull(ConvertPlan.target(ext, DownloadFormat.ORIGINAL))
        }
    }

    @Test
    fun `a file already in the chosen format is never encoded again`() {
        assertNull(ConvertPlan.target("mp3", DownloadFormat.MP3))
        assertNull(ConvertPlan.target("MP3", DownloadFormat.MP3))
        assertNull(ConvertPlan.target("m4a", DownloadFormat.M4A))
        assertNull(ConvertPlan.target("aac", DownloadFormat.M4A))
    }

    @Test
    fun `anything else is converted to it`() {
        for (ext in listOf("m4a", "webm", "opus", "ogg", "flac")) {
            assertEquals("mp3", ConvertPlan.target(ext, DownloadFormat.MP3))
        }
        for (ext in listOf("mp3", "webm", "opus", "flac")) {
            assertEquals("m4a", ConvertPlan.target(ext, DownloadFormat.M4A))
        }
    }

    @Test
    fun `only the audio goes in, and the output comes last`() {
        val args = ConvertPlan.ffmpegArgs("in.webm", "out.mp3", "mp3")
        assertEquals("0:a:0", args[args.indexOf("-map") + 1])
        assertEquals("libmp3lame", args[args.indexOf("-c:a") + 1])
        assertEquals("out.mp3", args.last())
        assertTrue("+faststart" in ConvertPlan.ffmpegArgs("in.mp3", "out.m4a", "m4a"))
    }
}

package app.roam.feature.webui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WebRangeTest {
    private val mb = 1024L * 1024

    @Test
    fun `an open range is answered a piece at a time`() {
        assertEquals(0L until 2 * mb, WebRange.of("bytes=0-", 10 * mb))
        assertEquals(0L until 2 * mb, WebRange.of(null, 10 * mb))
        assertEquals(9 * mb until 10 * mb, WebRange.of("bytes=${9 * mb}-", 10 * mb))
    }

    @Test
    fun `a closed range is what was asked, never past the end`() {
        assertEquals(0L..1L, WebRange.of("bytes=0-1", 1000))
        assertEquals(500L..999L, WebRange.of("bytes=500-5000", 1000))
        assertEquals(900L..999L, WebRange.of("bytes=-100", 1000))
    }

    @Test
    fun `nothing there is nothing, not a crash`() {
        assertNull(WebRange.of("bytes=1000-", 1000))
        assertNull(WebRange.of("bytes=5-2", 1000))
        assertNull(WebRange.of("bytes=0-", 0))
    }

    @Test
    fun `the name decides the type, because Drive may only know octet-stream`() {
        assertEquals("audio/mpeg", WebRange.audioType("01 A.MP3", "application/octet-stream"))
        assertEquals("audio/mp4", WebRange.audioType("01 A.m4a", "audio/x-m4a"))
        assertEquals("audio/x-odd", WebRange.audioType(null, "audio/x-odd"))
    }
}

package app.roam.data.catalog.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MpegLengthTest {

    /** 128 kbps, 44.1 kHz, stereo: 417 bytes and 1152 samples a frame. */
    private fun frame(rate: Int = 0x90, fill: (ByteArray) -> Unit = {}): ByteArray {
        val length = if (rate == 0x90) 417 else 522
        return ByteArray(length).also {
            it[0] = -1; it[1] = 0xfb.toByte(); it[2] = rate.toByte(); it[3] = 0
            fill(it)
        }
    }

    private fun put(b: ByteArray, at: Int, text: String) = text.forEachIndexed { i, c -> b[at + i] = c.code.toByte() }

    private fun join(vararg parts: ByteArray) = parts.reduce { a, b -> a + b }

    @Test
    fun `a counted file is its frames, whatever its size says`() {
        val xing = frame { put(it, 36, "Xing"); it[43] = 1; it[46] = 0x26; it[47] = 0x12 }   // 9746 frames
        val b = join(ByteArray(300), xing, frame())
        assertEquals(9746L * 1152 * 1000 / 44_100, MpegLength.millis(b, 300, fileSize = 5))
    }

    @Test
    fun `a constant rate is size over rate, not counting what comes before the audio`() {
        val b = join(ByteArray(1000), *Array(20) { frame() })
        assertEquals(240_000L, MpegLength.millis(b, 1000, fileSize = 1000 + 240L * 16_000))
    }

    @Test
    fun `a varying rate with no count is not guessed at`() {
        assertNull(MpegLength.millis(join(frame(), frame(0xa0), frame()), 0, fileSize = 4_000_000))
    }

    @Test
    fun `bytes that only look like a header are passed over`() {
        val stray = ByteArray(50).also { it[10] = -1; it[11] = 0xfb.toByte(); it[12] = 0x90.toByte() }
        assertEquals(240_000L, MpegLength.millis(join(stray, *Array(5) { frame() }), 0, fileSize = 50 + 240L * 16_000))
        assertNull(MpegLength.millis(ByteArray(5000), 0, fileSize = 5000))
        assertNull(MpegLength.millis(ByteArray(0), 0, fileSize = 0))
    }
}

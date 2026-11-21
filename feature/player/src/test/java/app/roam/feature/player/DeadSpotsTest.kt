package app.roam.feature.player

import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.datasource.DataSourceException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/**
 * Which failures are a dead spot, and how long each kind is tried for.
 *
 * A miss on one side is the bug this started from: a lost signal treated as
 * final, and the car left on an error screen. A miss on the other is a file
 * Drive will never serve, retried for ever behind a spinner.
 */
class DeadSpotsTest {

    @Test
    fun `no way through to the server is a lost signal`() {
        assertTrue(DeadSpots.isLostSignal(UnknownHostException("www.googleapis.com")))
        assertTrue(DeadSpots.isLostSignal(ConnectException("failed to connect")))
        assertTrue(DeadSpots.isLostSignal(SocketException("Software caused connection abort")))
        assertTrue(DeadSpots.isLostSignal(SSLException("Read error: I/O error during system call")))
    }

    @Test
    fun `a read that timed out is a lost signal`() {
        assertTrue(DeadSpots.isLostSignal(SocketTimeoutException("timeout")))
    }

    @Test
    fun `media3's connection codes are a lost signal, whatever caused them`() {
        assertTrue(
            DeadSpots.isLostSignal(
                DataSourceException(
                    IOException("unexpected end of stream"),
                    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
                )
            )
        )
        assertTrue(
            DeadSpots.isLostSignal(
                DataSourceException(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT)
            )
        )
    }

    /*
     * The player-error half -- a PlaybackException read by its code -- is not
     * here because one cannot be built on the JVM: its constructor reads the
     * Android clock. The cause walk below is the same walk it gets.
     */
    @Test
    fun `the cause is looked through`() {
        assertTrue(DeadSpots.isLostSignal(IOException("load failed", IOException(UnknownHostException()))))
        assertTrue(
            DeadSpots.isLostSignal(
                IOException(DataSourceException(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED))
            )
        )
    }

    @Test
    fun `something answering is not a lost signal`() {
        assertFalse(DeadSpots.isLostSignal(DataSourceException(PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS)))
        assertFalse(DeadSpots.isLostSignal(DataSourceException(PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND)))
        assertFalse(DeadSpots.isLostSignal(FileNotFoundException()))
        assertFalse(DeadSpots.isLostSignal(IOException("No space left on device")))
        assertFalse(DeadSpots.isLostSignal(null))
    }

    @Test
    fun `being cancelled is not a lost signal`() {
        assertFalse(DeadSpots.isLostSignal(InterruptedIOException()))
        // How Media3 files an interruption: a runtime-check code, the cause attached.
        assertFalse(DeadSpots.isLostSignal(DataSourceException(InterruptedIOException(), FAILED_RUNTIME_CHECK)))
    }

    @Test
    fun `a cause chain that loops does not hang`() {
        val a = IOException("a")
        val b = IOException("b", a)
        a.initCause(b)
        assertFalse(DeadSpots.isLostSignal(a))
    }

    @Test
    fun `a lost signal is tried for ever, never more than three seconds apart`() {
        val lost = UnknownHostException()
        assertEquals(0L, DeadSpots.delayBeforeRetry(lost, errorCount = 1, fallback = 0))
        assertEquals(1_000L, DeadSpots.delayBeforeRetry(lost, errorCount = 2, fallback = 0))
        assertEquals(3_000L, DeadSpots.delayBeforeRetry(lost, errorCount = 4, fallback = 0))
        assertEquals(3_000L, DeadSpots.delayBeforeRetry(lost, errorCount = 100_000, fallback = 0))
    }

    @Test
    fun `anything else gets a few tries, then fails`() {
        val refused = DataSourceException(PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS)
        assertEquals(2_000L, DeadSpots.delayBeforeRetry(refused, errorCount = 3, fallback = 2_000))
        assertEquals(5_000L, DeadSpots.delayBeforeRetry(refused, DeadSpots.OTHER_ATTEMPTS, fallback = 5_000))
        assertEquals(C.TIME_UNSET, DeadSpots.delayBeforeRetry(refused, DeadSpots.OTHER_ATTEMPTS + 1, fallback = 5_000))
    }

    @Test
    fun `what ExoPlayer already knows is hopeless stays hopeless`() {
        assertEquals(C.TIME_UNSET, DeadSpots.delayBeforeRetry(FileNotFoundException(), errorCount = 1, fallback = C.TIME_UNSET))
    }

    @Test
    fun `recoveries back off to half a minute`() {
        assertEquals(
            listOf(1_000L, 2_000L, 4_000L, 8_000L, 16_000L, 30_000L, 30_000L),
            (1..7).map { DeadSpots.recoveryDelayMs(it) },
        )
        assertEquals(30_000L, DeadSpots.recoveryDelayMs(1_000))
    }

    private companion object {
        /** PlaybackException.ERROR_CODE_FAILED_RUNTIME_CHECK. */
        const val FAILED_RUNTIME_CHECK = 1004
    }
}

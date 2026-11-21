package app.roam.feature.player

import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.datasource.DataSourceException
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import kotlin.math.min

/**
 * What a dead spot looks like from inside the player, and how long to wait one
 * out (docs/CACHE.md).
 *
 * A lost signal and a file Drive will not serve arrive as the same thing -- an
 * IOException from a load -- and need opposite answers. A refusal will be
 * refused again, so retrying it for ever only postpones the error. A signal
 * comes back, so ANY limit on retrying it is a limit on how long a tunnel may
 * be, and what happens at that limit is the bug this exists to fix: ExoPlayer
 * gives up, the session reports an error, and Android Auto sits on it with no
 * play button until Android Auto itself is restarted.
 */
internal object DeadSpots {

    /** Tries at anything that is NOT a lost signal before it is allowed to fail. */
    const val OTHER_ATTEMPTS: Int = 6

    /**
     * The longest the player waits between tries while the signal is gone.
     * A failed try costs one DNS lookup, so this is short: it is how long the
     * music takes to come back after the signal does.
     */
    const val MAX_RETRY_DELAY_MS: Long = 3_000

    /** Recoveries in a row, without playback getting going, before Roam stops trying. */
    const val MAX_RECOVERIES: Int = 10
    const val MAX_RECOVERY_DELAY_MS: Long = 30_000

    /**
     * How long playback may sit stuck, waiting for a signal, before it pauses
     * instead. Pressing play starts another round.
     *
     * Counted from when the music STOPS, not from when the signal goes: songs
     * playing from the cache are not waiting for anything. Five minutes rides
     * out nearly any dead spot on a road without a hand on the screen, and is
     * short enough that a phone which lost signal on a walk does not start
     * playing in a pocket long after it was forgotten.
     */
    const val GIVE_UP_AFTER_MS: Long = 5 * 60 * 1000L

    private val LOST_SIGNAL_CODES = setOf(
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
    )

    /** A cause chain can loop back on itself, and nothing real is this deep. */
    private const val MAX_DEPTH = 12

    /**
     * True when [error] is the network going away, rather than the other end
     * answering no.
     *
     * Media3 files every IOException from OkHttp under one of the two
     * connection codes, so the codes do most of the work. The exception types
     * cover what reaches here unwrapped. An HTTP status is never a lost
     * signal: something answered.
     */
    fun isLostSignal(error: Throwable?): Boolean {
        var cause = error
        var depth = 0
        while (cause != null && depth++ < MAX_DEPTH) {
            when {
                // A timeout is the one interruption that really is the network;
                // every other kind is something being cancelled -- a skip, a
                // release -- and must not be retried as if it were weather.
                cause is SocketTimeoutException -> return true
                cause is InterruptedIOException -> return false
                // ConnectException and NoRouteToHostException are SocketExceptions.
                cause is UnknownHostException || cause is SocketException || cause is SSLException ->
                    return true
                cause is DataSourceException && cause.reason in LOST_SIGNAL_CODES -> return true
                cause is PlaybackException && cause.errorCode in LOST_SIGNAL_CODES -> return true
            }
            cause = cause.cause
        }
        return false
    }

    /** 0, 1, 2, then 3 seconds between tries, for as long as it takes. */
    fun retryDelayMs(errorCount: Int): Long =
        min((errorCount - 1).coerceAtLeast(0) * 1_000L, MAX_RETRY_DELAY_MS)

    /**
     * The load policy's whole decision, kept out of the class so it can be
     * tested: a LoadErrorInfo cannot be built off a device.
     *
     * [fallback] is what ExoPlayer would have done, which still decides the
     * errors it already knows are hopeless -- a parse failure, a missing file.
     */
    fun delayBeforeRetry(error: IOException, errorCount: Int, fallback: Long): Long = when {
        isLostSignal(error) -> retryDelayMs(errorCount)
        errorCount > OTHER_ATTEMPTS -> C.TIME_UNSET
        else -> fallback
    }

    /** 1, 2, 4, 8, 16, then 30 seconds before each recovery. */
    fun recoveryDelayMs(attempt: Int): Long =
        min(1_000L shl (attempt - 1).coerceIn(0, 15), MAX_RECOVERY_DELAY_MS)
}

/**
 * ExoPlayer's load policy, except that a lost signal is never a reason to stop.
 *
 * The default does keep retrying, but it SURFACES the error once a load has
 * failed more than three times and the buffer has run dry -- in a car, about
 * a minute into any dead spot -- and a surfaced error is terminal: the player
 * goes idle and stays there. So the minimum retry count is made unreachable,
 * and what should fail is made to fail outright instead: anything that is not
 * the network, once it has had [DeadSpots.OTHER_ATTEMPTS] tries.
 */
internal class RetryThroughDeadSpots : DefaultLoadErrorHandlingPolicy() {

    override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): Long {
        val fallback = super.getRetryDelayMsFor(loadErrorInfo)
        return DeadSpots.delayBeforeRetry(loadErrorInfo.exception, loadErrorInfo.errorCount, fallback)
    }

    /**
     * Never reached. A failure meant to end playback is made FATAL above, and
     * a fatal error is thrown whatever this says.
     */
    override fun getMinimumLoadableRetryCount(dataType: Int): Int = Int.MAX_VALUE
}

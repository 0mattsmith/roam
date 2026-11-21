package app.roam.feature.player

import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Brings playback back from a dead spot, and decides when to stop waiting for
 * one to end (docs/CACHE.md).
 *
 * [RetryThroughDeadSpots] means a lost signal should never become an error.
 * This is for one that does anyway, by some route the classifier does not
 * recognise, because missing one costs the whole bug: an error is terminal for
 * ExoPlayer, the car shows it, and nothing short of restarting Android Auto
 * brings the music back. prepare() keeps the queue, the position and
 * playWhenReady, so it hands the player straight back to the policy's own
 * patient retrying -- which is also why nothing here waits for the network.
 *
 * And the other half: waiting for ever is wrong too. After
 * [DeadSpots.GIVE_UP_AFTER_MS] stuck, playback pauses. A paused player is not
 * an error -- the car shows its ordinary play button -- and pressing it starts
 * another round. The loader keeps trying while paused, so if the signal came
 * back in the meantime, play is instant.
 *
 * Main thread only, like the player.
 */
internal class DeadSpotWatch(
    private val player: Player,
    private val scope: CoroutineScope,
) : Player.Listener {

    private var recovery: Job? = null
    private var stall: Job? = null

    /** Recoveries since playback last got going. */
    private var recoveries = 0

    override fun onPlayerError(error: PlaybackException) {
        if (!DeadSpots.isLostSignal(error)) return
        recovery?.cancel()
        recoveries++
        if (recoveries > DeadSpots.MAX_RECOVERIES) return
        val attempt = recoveries
        recovery = scope.launch {
            delay(DeadSpots.recoveryDelayMs(attempt))
            // Someone may have pressed play, or picked another song, meanwhile.
            if (player.playbackState == Player.STATE_IDLE &&
                player.playerError != null &&
                player.mediaItemCount > 0
            ) {
                player.prepare()
            }
        }
    }

    override fun onPlaybackStateChanged(playbackState: Int) {
        if (playbackState == Player.STATE_READY) recoveries = 0
        watchForStall()
    }

    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
        watchForStall()
    }

    /**
     * Stuck means trying to play and having nothing to play: BUFFERING with
     * playWhenReady. Every change of either restarts the question, so the
     * clock only ever measures one unbroken wait.
     */
    private fun watchForStall() {
        val stuck = player.playWhenReady && player.playbackState == Player.STATE_BUFFERING
        if (!stuck) {
            stall?.cancel()
            stall = null
            return
        }
        if (stall?.isActive == true) return
        stall = scope.launch {
            delay(DeadSpots.GIVE_UP_AFTER_MS)
            if (player.playWhenReady && player.playbackState == Player.STATE_BUFFERING) player.pause()
        }
    }

    fun release() {
        recovery?.cancel()
        stall?.cancel()
    }
}

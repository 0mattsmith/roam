package app.roam.data.catalog

import app.roam.core.database.TrackDao
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The one owner of what a person does to a track by listening to it: the
 * heart, the play and the skip.
 *
 * The phone, the car and the browser all come through here, so a week of
 * listening on the laptop counts exactly as a week in the car does, and the
 * web interface needs no DAO with a write in it (invariant 12).
 */
@Singleton
class UserState @Inject constructor(private val tracks: TrackDao) {

    suspend fun setLoved(trackId: Long, loved: Boolean) {
        tracks.setLoved(trackId, loved, if (loved) System.currentTimeMillis() else null)
    }

    /**
     * A track was left at [positionMs] of the [durationMs] it plays for.
     *
     * One that ran to its [ended] counts however long it was: the person heard
     * all of it, which is the strongest evidence there is.
     */
    suspend fun left(trackId: Long, positionMs: Long, durationMs: Long, ended: Boolean) {
        when {
            ended || PlayThreshold.countsAsPlay(positionMs, durationMs) ->
                tracks.markPlayed(trackId, System.currentTimeMillis())
            PlayThreshold.countsAsSkip(positionMs, durationMs) -> tracks.markSkipped(trackId)
        }
    }
}

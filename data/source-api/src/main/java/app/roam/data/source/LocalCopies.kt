package app.roam.data.source

/**
 * Whatever this device keeps of a file's bytes, for the rare change that keeps
 * the file's id but replaces what is in it -- cutting a track to its trims.
 *
 * Playback caches by id, so without this the phone goes on playing the bytes
 * it already had, uncut, for as long as they stay cached. An interface here
 * because the cache belongs to the player and the change to the acquire path,
 * and neither may depend on the other.
 */
interface LocalCopies {
    suspend fun forget(remoteId: String)
}

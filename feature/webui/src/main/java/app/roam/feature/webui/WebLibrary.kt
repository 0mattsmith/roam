package app.roam.feature.webui

import app.roam.core.model.SourceType
import app.roam.data.catalog.LibraryReader
import app.roam.data.catalog.UserState
import app.roam.data.source.SourceProvider
import app.roam.feature.player.ShuffleEngine
import kotlinx.coroutines.runBlocking
import javax.inject.Inject
import javax.inject.Provider

/** A piece of a track, ready to send. */
class AudioPiece(val bytes: ByteArray, val from: Long, val total: Long, val type: String)

/**
 * Answers the library's routes: what to read, and who to tell.
 *
 * Owns no rule. Lists are [LibraryReader]'s, hearts and plays are
 * [UserState]'s, the shuffle is the car's. runBlocking is right here and only
 * here: every call arrives on a server thread whose one job is to wait for it.
 */
class WebLibrary @Inject constructor(
    private val reader: LibraryReader,
    private val userState: UserState,
    private val shuffle: ShuffleEngine,
    private val providers: Map<SourceType, @JvmSuppressWildcards Provider<SourceProvider>>,
) {

    /** One more than the page is asked for, so "is there more" costs no count. */
    fun list(route: Route.Library): String {
        val ask = route.limit + 1
        return when (route.list) {
            LibraryList.ARTISTS ->
                WebJson.page(reader.artists(ask, route.offset), route.limit, WebJson::artist)
            LibraryList.ALBUMS ->
                WebJson.page(reader.albums(route.albumSort, ask, route.offset), route.limit, WebJson::album)
            LibraryList.SONGS ->
                WebJson.page(reader.songs(route.trackSort, ask, route.offset), route.limit, WebJson::song)
            LibraryList.LOVED ->
                WebJson.page(reader.loved(route.trackSort, ask, route.offset), route.limit, WebJson::song)
        }
    }

    fun artist(id: Long): String? = reader.artist(id)?.let(WebJson::artistPage)

    fun album(id: Long): String? = reader.album(id)?.let(WebJson::albumPage)

    fun search(term: String): String = WebJson.search(reader.search(term, SEARCH_ROWS))

    /** Songs to play now: the whole library or Loved shuffled, or an artist's. */
    fun queue(route: Route.Queue): String {
        val songs = when (route.from) {
            QueueFrom.LIBRARY, QueueFrom.LOVED -> {
                val candidates = reader.shuffleCandidates(lovedOnly = route.from == QueueFrom.LOVED)
                reader.songsInOrder(shuffle.shuffle(candidates).take(QUEUE_ROWS))
            }
            QueueFrom.ARTIST -> reader.artistSongs(route.id, QUEUE_ROWS)
        }
        return WebJson.page(songs, songs.size, WebJson::song)
    }

    fun setLoved(id: Long, loved: Boolean) {
        runBlocking { userState.setLoved(id, loved) }
    }

    /** Position is from where the track STARTS playing, as the phone measures it. */
    fun left(id: Long, positionMs: Long, ended: Boolean) {
        val row = reader.stream(id) ?: return
        val span = (row.endMs ?: row.durationMs) - (row.startMs ?: 0L)
        runBlocking { userState.left(id, positionMs.coerceAtLeast(0), span, ended) }
    }

    /** Null when there is no such track, or nothing at that range. */
    fun audio(id: Long, rangeHeader: String?): AudioPiece? {
        val row = reader.stream(id) ?: return null
        val range = WebRange.of(rangeHeader, row.sizeBytes) ?: return null
        val provider = providers[SourceType.DRIVE]?.get() ?: error("No source connected")
        val bytes = runBlocking {
            provider.readRange(row.remoteId, range.first, range.last - range.first + 1)
        }
        return AudioPiece(bytes, range.first, row.sizeBytes, WebRange.audioType(row.fileName, row.mimeType))
    }

    private companion object {
        const val SEARCH_ROWS = 60
        const val QUEUE_ROWS = 500
    }
}

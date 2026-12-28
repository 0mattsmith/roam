package app.roam.data.acquire

import app.roam.data.catalog.metadata.ArtistMatch
import app.roam.data.catalog.metadata.Discogs
import app.roam.data.catalog.metadata.MetadataSource
import app.roam.data.catalog.metadata.MusicBrainz
import app.roam.data.catalog.metadata.RecordingMatch
import app.roam.data.catalog.metadata.ReleaseDetail
import app.roam.data.catalog.metadata.ReleaseMatch
import javax.inject.Inject

/** What a link or an id turned out to name (docs/SEARCH.md, "Links and ids"). */
data class LookupResult(
    /** A link's tracks: one, or an album's or a playlist's worth. */
    val songs: List<YoutubeResult> = emptyList(),
    /**
     * Each record the id named, as every edition of it with the one named
     * first. Usually one record; a bare Discogs number can be a release and a
     * master both, and those are two different records.
     */
    val releases: List<List<ReleaseMatch>> = emptyList(),
    val artist: ArtistMatch? = null,
    /** Why nothing came back, in words somebody can act on. */
    val problem: String? = null,
)

/**
 * Asks whichever place a link or an id belongs to what it names.
 *
 * Every answer is something the search page already knows how to draw -- song
 * rows, album rows, an artist row -- so a pasted link or id ends in the same
 * + and the same sheets as a search does, and nothing about adding is new.
 */
class CatalogueLookup @Inject constructor(
    private val youtube: YoutubeSource,
    private val musicBrainz: MusicBrainz,
    private val discogs: Discogs,
) {

    suspend fun look(query: ManualQuery): LookupResult = when (query) {
        is ManualQuery.Link -> link(query)
        is ManualQuery.MusicBrainzId -> musicBrainz(query)
        is ManualQuery.DiscogsId -> discogs(query)
    }

    private suspend fun link(query: ManualQuery.Link): LookupResult {
        // A video's own link reads that video alone. A watch link can carry a
        // whole mix in its list= parameter, and a radio mix never ends.
        val videoId = YoutubeLink.videoId(query.url)
        val read = if (videoId != null) youtube.enrich(listOf(videoId)) else youtube.readLink(query.url)
        val songs = read.getOrElse { cause ->
            return LookupResult(problem = "Could not read that link. ${ytDlpSays(cause)}")
        }
        if (songs.isEmpty()) return LookupResult(problem = "Nothing at that link that Roam can add")
        return LookupResult(songs = songs)
    }

    /**
     * A bare id says nothing of what it names, so each kind is tried in turn,
     * the likeliest first. One request a second, so at worst a few seconds.
     */
    private suspend fun musicBrainz(query: ManualQuery.MusicBrainzId): LookupResult {
        val kinds = query.kind?.let { listOf(it) } ?: ManualQuery.MusicBrainzId.Kind.entries
        for (kind in kinds) {
            val found = when (kind) {
                ManualQuery.MusicBrainzId.Kind.RELEASE ->
                    musicBrainz.release(query.mbid).getOrNull()
                        ?.let { LookupResult(releases = listOf(listOf(it.asMatch()))) }
                ManualQuery.MusicBrainzId.Kind.RELEASE_GROUP ->
                    musicBrainz.releasesInGroup(query.mbid).getOrNull()
                        ?.takeIf { it.isNotEmpty() }
                        ?.let { LookupResult(releases = listOf(it)) }
                ManualQuery.MusicBrainzId.Kind.RECORDING ->
                    musicBrainz.recording(query.mbid).getOrNull()
                        ?.let(::releaseOf)
                        ?.let { LookupResult(releases = listOf(listOf(it))) }
                ManualQuery.MusicBrainzId.Kind.ARTIST ->
                    musicBrainz.artist(query.mbid).getOrNull()
                        ?.let { LookupResult(artist = it) }
            }
            if (found != null) return found
        }
        return LookupResult(problem = "Nothing came back from MusicBrainz for that id. Check it, or try again in a moment.")
    }

    /**
     * The release a recording files under -- the album the song is on, which
     * the album sheet then opens with that song among the rest.
     */
    private fun releaseOf(recording: RecordingMatch): ReleaseMatch? {
        val release = RecordingPicker.releaseOf(recording) ?: return null
        return ReleaseMatch(
            id = release.id,
            source = MetadataSource.MUSICBRAINZ,
            title = release.title,
            artist = release.artist.ifBlank { recording.artist },
            year = release.year,
            trackCount = 0,
            format = null,
            coverUrl = release.coverUrl,
            isCompilation = release.isCompilation,
        )
    }

    /**
     * A bare number is asked about as both a release and a master, and when
     * neither answers it is left to be the title it may well be -- "1989" --
     * with nothing said. Discogs answers nothing at all without a token, so a
     * bare number is not even tried then.
     */
    private suspend fun discogs(query: ManualQuery.DiscogsId): LookupResult {
        if (!discogs.available()) {
            return if (query.kind == null) {
                LookupResult()
            } else {
                LookupResult(problem = "Discogs needs a personal access token first. Paste one in Settings, under Discogs.")
            }
        }
        val found = when (query.kind) {
            ManualQuery.DiscogsId.Kind.RELEASE -> release(query.id)?.let { listOf(listOf(it)) }
            ManualQuery.DiscogsId.Kind.MASTER -> master(query.id)?.let { listOf(listOf(it)) }
            ManualQuery.DiscogsId.Kind.ARTIST ->
                return discogs.artist(query.id).getOrNull()?.let { LookupResult(artist = it) }
                    ?: nothingOnDiscogs()
            null -> listOfNotNull(release(query.id), master(query.id))
                .distinctBy { it.id }
                .map { listOf(it) }
                .takeIf { it.isNotEmpty() }
        }
        return when {
            found != null -> LookupResult(releases = found)
            query.kind == null -> LookupResult()
            else -> nothingOnDiscogs()
        }
    }

    private suspend fun release(id: String): ReleaseMatch? = discogs.release(id).getOrNull()?.asMatch()

    private suspend fun master(id: String): ReleaseMatch? =
        discogs.mainRelease(id).getOrNull()?.let { release(it) }

    private fun nothingOnDiscogs() =
        LookupResult(problem = "Nothing came back from Discogs for that id. Check it, or try again in a moment.")

    /** The row an id becomes: the release itself, before its tracklist is opened. */
    private fun ReleaseDetail.asMatch() = ReleaseMatch(
        id = id,
        source = source,
        title = title,
        artist = artist,
        year = year,
        trackCount = tracks.size,
        format = null,
        coverUrl = coverUrl,
    )

    /**
     * yt-dlp's own reason, which is the useful part -- "Unsupported URL" reads
     * very differently from a blocked request -- without its "ERROR:" prefix
     * or the extractor tag in front.
     */
    private fun ytDlpSays(cause: Throwable): String {
        val said = cause.message.orEmpty().lineSequence()
            .map { it.trim() }
            .firstOrNull { it.startsWith("ERROR:") }
            ?.removePrefix("ERROR:")
            ?.replace(Regex("""^\s*\[[^]]*]\s*"""), "")
            ?.trim()
        return said?.takeIf { it.isNotEmpty() }
            ?: cause.message?.lineSequence()?.firstOrNull()?.trim()?.takeIf { it.isNotEmpty() }
            ?: "yt-dlp did not say why."
    }
}

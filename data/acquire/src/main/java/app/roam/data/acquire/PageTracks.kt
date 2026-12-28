package app.roam.data.acquire

import app.roam.core.model.FolderNames

/**
 * The tracks of an album page someone pasted -- a Bandcamp album, a SoundCloud
 * set with its album filled in -- named as the page names them, for one
 * placement question (docs/SEARCH.md, "Links and ids").
 *
 * Only an ALBUM is offered whole. A playlist of songs by twenty acts has no one
 * answer to "where does this go", and asking it once would file every song
 * under the first one's act. Those are added a row at a time instead, each put
 * to MusicBrainz and asked about on its own.
 *
 * Nothing here asks MusicBrainz. An album page already names its own tracks
 * better than a video names itself, and a lookup per track is a second each at
 * MusicBrainz's pace -- a minute's wait for a long album, to learn what the
 * page already said.
 */
object PageTracks {

    /** The album every track names, or null when they do not all name the same one. */
    fun album(rows: List<YoutubeResult>): String? {
        if (rows.size < 2) return null
        val names = rows.map { it.album?.trim().orEmpty() }
        val first = names.first()
        if (first.isEmpty()) return null
        val key = FolderNames.key(first)
        return first.takeIf { names.all { FolderNames.key(it) == key } }
    }

    /**
     * Where the whole page would file, or null when it is not one album: one
     * act's folder, or Various Artists when its tracks credit several -- a
     * label's compilation is ordinary on Bandcamp.
     */
    fun placement(rows: List<YoutubeResult>): AlbumPlacement? {
        val album = album(rows) ?: return null
        val named = rows.map(::named)
        val acts = named.map { FolderNames.key(it.artist) }.filter { it.isNotEmpty() }.distinct()
        val various = acts.size > 1
        val act = named.firstOrNull { it.artist.isNotBlank() }?.artist.orEmpty()
        return AlbumPlacement(
            artist = if (various) "" else act,
            album = album,
            albumArtist = if (various) FolderNames.VARIOUS_ARTISTS else act,
            // The year most of them give. A page can carry a reissue's year on
            // one track and the original's on the rest.
            year = rows.mapNotNull { it.year }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key,
            compilation = various,
        )
    }

    /**
     * One request per track, numbered in the page's order and keeping each
     * track's own credit. Every track is numbered, even one that will not be
     * asked for because it is yours already: the number is its place on the
     * album, not its place in what is left.
     */
    fun requests(rows: List<YoutubeResult>, placement: AlbumPlacement): List<DownloadRequest> =
        rows.mapIndexed { index, row ->
            val track = named(row)
            DownloadRequest(
                url = row.url,
                title = track.title,
                artist = track.artist,
                album = placement.album,
                trackNo = index + 1,
            )
        }

    /** The page's own credit where it gave one, else what the title says, cleaned. */
    private fun named(row: YoutubeResult): VideoClues.Guess =
        VideoClues.read(row).firstOrNull()
            ?: VideoClues.Guess(VideoClues.cleanTitle(row.videoTitle).ifEmpty { row.title }, row.artist)
}

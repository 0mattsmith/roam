package app.roam.data.catalog.metadata

/**
 * Whether an album.json entry says everything the tag pass would have come
 * back with, so the audio file need not be opened at all (docs/ALBUM_JSON.md,
 * "Tracks Roam does not open").
 *
 * Judged from the document alone, because the file cannot be asked -- not
 * opening it is the point. A title somebody wrote rather than one made from
 * the file name, a track number, an exact length and a genre.
 *
 * The year is not asked for. An old record or a compilation often has none
 * anywhere, and requiring one would open those files for nothing on every
 * fresh start. The genre is, because that is what smart playlists are built
 * on, and a document without one may well be sitting beside a file that has
 * one.
 *
 * The cover is the one condition this cannot see: the cover pass runs after
 * the document pass. `TrackDao.pendingTags` asks about it instead.
 */
internal object Described {

    fun fully(entry: AlbumTrackEntry, genre: String?): Boolean =
        !entry.title.isNullOrBlank() &&
            entry.track != null &&
            (entry.durationMs ?: 0L) > 0L &&
            !genre.isNullOrBlank()
}

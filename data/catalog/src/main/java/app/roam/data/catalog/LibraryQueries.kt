package app.roam.data.catalog

import androidx.sqlite.db.SimpleSQLiteQuery
import androidx.sqlite.db.SupportSQLiteQuery
import app.roam.core.model.AlbumSort
import app.roam.core.model.ArtistSort
import app.roam.core.model.TrackSort

/**
 * Builds the raw queries behind the library's sortable lists.
 *
 * Only ORDER BY varies, and only ever from an enum constant. Anything
 * caller-supplied -- an artist id, an album id -- goes through a bind argument
 * rather than string concatenation.
 */
object LibraryQueries {

    private const val TRACK_COLUMNS = """
        SELECT t.id AS id, t.remoteId AS remoteId, t.title AS title,
               ar.name AS artistName, al.title AS albumTitle,
               aar.name AS albumArtistName, al.compilation AS compilation,
               al.id AS albumId, al.artworkId AS albumArtworkId, al.year AS albumYear,
               al.discTotal AS albumDiscTotal,
               t.trackNo AS trackNo, t.discNo AS discNo, t.durationMs AS durationMs,
               -- A track with no picture of its own shows its album's. A cover
               -- that came from the folder (every download's) lands on the ALBUM
               -- row only, so without this a downloaded track drew nothing in a
               -- list, in Now Playing or in the car, though its album had one.
               COALESCE(t.artworkId, al.artworkId) AS artworkId, t.loved AS loved,
               t.startMs AS startMs, t.endMs AS endMs
        FROM tracks t
        JOIN artists ar  ON ar.id  = t.artistId
        JOIN albums  al  ON al.id  = t.albumId
        -- The album's own artist, which is what album-major views group by.
        -- Without this join a compilation fragments across every guest artist.
        JOIN artists aar ON aar.id = al.artistId
        -- Hidden and missing tracks are excluded HERE rather than at each call
        -- site, so a new query cannot forget to do it. Every caller below
        -- therefore appends AND, never WHERE.
        --
        -- Two flags because they mean different things: hidden is the person's
        -- decision and survives a sync, missing is Roam's observation and is
        -- cleared the moment the file is seen again.
        WHERE t.hidden = 0 AND t.missing = 0
    """

    fun tracks(sort: TrackSort): SupportSQLiteQuery =
        SimpleSQLiteQuery("$TRACK_COLUMNS ORDER BY ${sort.orderBy}")

    fun lovedTracks(sort: TrackSort): SupportSQLiteQuery =
        SimpleSQLiteQuery("$TRACK_COLUMNS AND t.loved = 1 ORDER BY ${sort.orderBy}")

    /**
     * Tracks BY this artist, plus tracks on albums CREDITED to them.
     *
     * The second clause is what makes "Various Artists" show its compilations:
     * no track on one carries that as its own artist, so filtering on t.artistId
     * alone would open an artist page with nothing in it.
     */
    fun tracksForArtist(artistId: Long, sort: TrackSort): SupportSQLiteQuery =
        SimpleSQLiteQuery(
            "$TRACK_COLUMNS AND $BY_ARTIST_OR_GROUPED ORDER BY ${sort.orderBy}",
            arrayOf(artistId, artistId, artistId, artistId),
        )

    /**
     * One album, narrowed to what a particular artist plays on it.
     *
     * For opening a record from an artist's "Appears on": the interesting thing
     * about a forty-track compilation on somebody's page is the one track that
     * put it there, and a list of thirty-nine strangers buries it. The album is
     * still one expand away -- this decides what shows FIRST, not what exists.
     *
     * Grouped aliases count, the same as everywhere else an artist is matched.
     */
    fun tracksForAlbumByArtist(albumId: Long, artistId: Long): SupportSQLiteQuery =
        SimpleSQLiteQuery(
            "$TRACK_COLUMNS AND t.albumId = ? " +
                "AND (t.artistId = ? " +
                "OR t.artistId IN (SELECT id FROM artists WHERE groupArtistId = ?)) " +
                "ORDER BY t.discNo, t.trackNo, t.title",
            arrayOf(albumId, artistId, artistId),
        )

    /**
     * Everything filed under a genre, matched the way a person says it.
     *
     * LIKE against the joined column rather than an equality test, because the
     * column holds "Britpop; Alternative Rock; Rock" and somebody asking for
     * Britpop means the first of those as much as a track that carries it
     * alone. `Genres.key` cannot help here -- it collapses punctuation on a
     * whole string, and this has to match one item inside one.
     */
    fun tracksByGenre(genre: String, sort: TrackSort, limit: Int): SupportSQLiteQuery {
        val like = "%${genre.trim()}%"
        return SimpleSQLiteQuery(
            "$TRACK_COLUMNS AND t.genre LIKE ? ORDER BY ${sort.orderBy} LIMIT $limit",
            arrayOf(like),
        )
    }

    /**
     * A decade, by when the music was MADE rather than when this copy was sold.
     *
     * `COALESCE(t.originalYear, t.year)` is the whole point. A 2011 remaster of
     * a 1994 record is a 1994 record, and a nineties request that misses it is
     * wrong in the way people notice immediately -- it is their own album, and
     * they know what year it is.
     *
     * The genre clause is not redundant with the years. Plenty of libraries tag
     * a decade as a genre and plenty do not, and a track with no year at all
     * would otherwise be unreachable by the only phrasing that describes it.
     */
    fun tracksByDecade(from: Int, to: Int, sort: TrackSort, limit: Int): SupportSQLiteQuery {
        val tag = "%${from % 100}s%"          // 1980 -> "%80s%"
        return SimpleSQLiteQuery(
            "$TRACK_COLUMNS AND (COALESCE(t.originalYear, t.year) BETWEEN ? AND ? " +
                "OR t.genre LIKE ?) ORDER BY ${sort.orderBy} LIMIT $limit",
            arrayOf(from, to, tag),
        )
    }

    fun tracksForAlbum(albumId: Long): SupportSQLiteQuery =
        SimpleSQLiteQuery(
            "$TRACK_COLUMNS AND t.albumId = ? ORDER BY t.discNo, t.trackNo, t.title",
            arrayOf(albumId),
        )

    /** Queue building: same order as the visible list, capped. */
    fun tracksLimited(sort: TrackSort, limit: Int): SupportSQLiteQuery =
        SimpleSQLiteQuery("$TRACK_COLUMNS ORDER BY ${sort.orderBy} LIMIT $limit")

    fun lovedTracksLimited(sort: TrackSort, limit: Int): SupportSQLiteQuery =
        SimpleSQLiteQuery("$TRACK_COLUMNS AND t.loved = 1 ORDER BY ${sort.orderBy} LIMIT $limit")

    /**
     * Top-level artists only. A grouped alias is deliberately absent -- its
     * records show up inside whoever it was folded into, and listing it twice
     * would defeat the point of grouping it.
     */
    fun artists(sort: ArtistSort): SupportSQLiteQuery =
        SimpleSQLiteQuery(
            """
            $ARTIST_COLUMNS
            WHERE ar.groupArtistId IS NULL AND $HAS_SOMETHING_TO_SHOW
            ORDER BY ${sort.orderBy}
            """
        )

    fun albums(sort: AlbumSort): SupportSQLiteQuery =
        SimpleSQLiteQuery(
            """
            $ALBUM_COLUMNS
            ORDER BY ${sort.orderBy}
            """
        )

    // ---- the car -------------------------------------------------------------
    //
    // Android Auto asks for one page at a time rather than observing a
    // PagingSource, so these take an explicit window. LIMIT and OFFSET are
    // interpolated, never bound: they come from Media3's page arithmetic and
    // are Ints by the time they arrive.

    fun artistsPage(sort: ArtistSort, limit: Int, offset: Int): SupportSQLiteQuery =
        SimpleSQLiteQuery(
            """
            $ARTIST_COLUMNS
            WHERE ar.groupArtistId IS NULL AND $HAS_SOMETHING_TO_SHOW
            ORDER BY ${sort.orderBy}
            LIMIT $limit OFFSET $offset
            """
        )

    fun albumsPage(sort: AlbumSort, limit: Int, offset: Int): SupportSQLiteQuery =
        SimpleSQLiteQuery(
            """
            $ALBUM_COLUMNS
            ORDER BY ${sort.orderBy}
            LIMIT $limit OFFSET $offset
            """
        )

    /**
     * The artist's own albums plus those of anyone grouped into them, newest
     * first -- how a discography is usually read.
     */
    fun albumsForArtist(artistId: Long): SupportSQLiteQuery =
        SimpleSQLiteQuery(
            "$ALBUM_COLUMNS WHERE (al.artistId = ? " +
                "OR al.artistId IN (SELECT id FROM artists WHERE groupArtistId = ?)) " +
                "ORDER BY al.year DESC, al.sortTitle",
            arrayOf(artistId, artistId),
        )

    /**
     * Albums this artist has tracks on but is not credited for.
     *
     * The gap that made compilation-only artists look empty. The artist page is
     * album-centric and [albumsForArtist] matches `al.artistId` alone, so
     * somebody whose only appearance is one track on a various-artists record
     * had no albums at all and opened on nothing -- even though their track was
     * sitting right there in the library and `tracksForArtist` could find it.
     *
     * A QUERY, deliberately, and not a duplicated row. Ids are content-derived
     * and re-sync must be idempotent (invariant 7), so a "mirror" track would
     * either collide with the real one or be rediscovered as a new file -- and
     * `recomputeRollups` would count it twice either way.
     *
     * The NOT EXISTS is what keeps this list to genuine guest appearances: an
     * artist's own albums are already above, and listing them twice would be
     * worse than not listing them at all.
     */
    fun appearsOnForArtist(artistId: Long): SupportSQLiteQuery =
        SimpleSQLiteQuery(
            """
            $ALBUM_COLUMNS
            WHERE al.artistId != ?
              AND al.artistId NOT IN (SELECT id FROM artists WHERE groupArtistId = ?)
              AND EXISTS (
                SELECT 1 FROM tracks t
                WHERE t.albumId = al.id AND t.hidden = 0 AND t.missing = 0
                  AND (t.artistId = ?
                    OR t.artistId IN (SELECT id FROM artists WHERE groupArtistId = ?))
              )
            ORDER BY al.year DESC, al.sortTitle
            """,
            arrayOf(artistId, artistId, artistId, artistId),
        )

    fun recentAlbums(limit: Int): SupportSQLiteQuery =
        SimpleSQLiteQuery("$ALBUM_COLUMNS ORDER BY al.addedAt DESC LIMIT $limit")

    fun recentTracks(limit: Int): SupportSQLiteQuery =
        SimpleSQLiteQuery(
            "$TRACK_COLUMNS AND t.lastPlayedAt IS NOT NULL " +
                "ORDER BY t.lastPlayedAt DESC LIMIT $limit"
        )

    fun tracksPage(sort: TrackSort, limit: Int, offset: Int): SupportSQLiteQuery =
        SimpleSQLiteQuery("$TRACK_COLUMNS ORDER BY ${sort.orderBy} LIMIT $limit OFFSET $offset")

    fun lovedTracksPage(sort: TrackSort, limit: Int, offset: Int): SupportSQLiteQuery =
        SimpleSQLiteQuery(
            "$TRACK_COLUMNS AND t.loved = 1 ORDER BY ${sort.orderBy} LIMIT $limit OFFSET $offset"
        )

    fun tracksForArtistLimited(artistId: Long, sort: TrackSort, limit: Int): SupportSQLiteQuery =
        SimpleSQLiteQuery(
            "$TRACK_COLUMNS AND $BY_ARTIST_OR_GROUPED " +
                "ORDER BY ${sort.orderBy} LIMIT $limit",
            arrayOf(artistId, artistId, artistId, artistId),
        )

    /**
     * Rows for an explicit id list, for a queue the shuffle engine has already
     * ordered. The placeholders are generated from the list size, never from
     * anything caller-supplied -- the ids themselves are bound.
     */
    fun tracksForIds(ids: List<Long>): SupportSQLiteQuery {
        val placeholders = List(ids.size) { "?" }.joinToString(",")
        return SimpleSQLiteQuery(
            "$TRACK_COLUMNS AND t.id IN ($placeholders)",
            ids.toTypedArray(),
        )
    }

    /**
     * Free-text search over title, artist and album.
     *
     * LIKE rather than FTS, deliberately for now. A personal library is tens of
     * thousands of rows, not millions, and the three columns are already
     * indexed for sorting -- an FTS table would mean another migration and a
     * second copy of every title to keep in step. The car's voice search will
     * need real FTS (it has to rank, not just filter); this does not.
     *
     * The term is BOUND, never interpolated. The wildcards are added around the
     * bound value so a user typing % searches for a percent sign.
     */
    fun search(term: String, sort: TrackSort, limit: Int): SupportSQLiteQuery {
        val like = "%${term.trim()}%"
        return SimpleSQLiteQuery(
            // Bracketed, because AND binds tighter than OR: without these the
            // hidden filter would apply only to the title clause and a removed
            // track would come straight back via its artist or album.
            "$TRACK_COLUMNS AND (t.title LIKE ? OR ar.name LIKE ? OR al.title LIKE ?) " +
                "ORDER BY ${sort.orderBy} LIMIT $limit",
            arrayOf(like, like, like),
        )
    }

    // ---- the search page ------------------------------------------------------
    //
    // One term, three kinds of row, each with a count for its See all. The term
    // is BOUND, never interpolated, and escaped as well: a percent sign or an
    // underscore someone types is a character to find, not a wildcard.
    //
    // Each list puts what STARTS with the term first. Typing a title should
    // find that song, and in plain artist order a search for "wonder" buries
    // Wonderwall under everyone alphabetically ahead of Oasis who used the word.

    /** Every track the term matches, by title, artist or album. */
    fun searchTracks(term: String, limit: Int? = null): SupportSQLiteQuery {
        val anywhere = containing(term)
        return SimpleSQLiteQuery(
            "$TRACK_COLUMNS AND $TRACK_MATCH " +
                "ORDER BY CASE WHEN t.title LIKE ? ESCAPE '\\' THEN 0 " +
                "WHEN t.title LIKE ? ESCAPE '\\' THEN 1 ELSE 2 END, " +
                "${TrackSort.ARTIST.orderBy}${limitClause(limit)}",
            arrayOf(anywhere, anywhere, anywhere, startingWith(term), anywhere),
        )
    }

    fun searchTracksCount(term: String): SupportSQLiteQuery {
        val anywhere = containing(term)
        return SimpleSQLiteQuery(
            "SELECT COUNT(*) FROM ($TRACK_COLUMNS AND $TRACK_MATCH)",
            arrayOf(anywhere, anywhere, anywhere),
        )
    }

    /**
     * Top-level artists, as the Artists tab lists them, matched on their own
     * name or on the name of anyone grouped into them. Searching an alias
     * finds whoever it was folded into, rather than nothing.
     */
    fun searchArtists(term: String, limit: Int? = null): SupportSQLiteQuery {
        val anywhere = containing(term)
        return SimpleSQLiteQuery(
            "$ARTIST_COLUMNS WHERE ar.groupArtistId IS NULL AND $HAS_SOMETHING_TO_SHOW " +
                "AND $ARTIST_MATCH " +
                "ORDER BY CASE WHEN ar.name LIKE ? ESCAPE '\\' THEN 0 ELSE 1 END, " +
                "${ArtistSort.NAME.orderBy}${limitClause(limit)}",
            arrayOf(anywhere, anywhere, startingWith(term)),
        )
    }

    fun searchArtistsCount(term: String): SupportSQLiteQuery {
        val anywhere = containing(term)
        return SimpleSQLiteQuery(
            "SELECT COUNT(*) FROM artists ar " +
                "WHERE ar.groupArtistId IS NULL AND $HAS_SOMETHING_TO_SHOW AND $ARTIST_MATCH",
            arrayOf(anywhere, anywhere),
        )
    }

    /**
     * Albums by their own title or by whoever they are credited to. An album
     * with every track removed is left out: opening it would show nothing.
     */
    fun searchAlbums(term: String, limit: Int? = null): SupportSQLiteQuery {
        val anywhere = containing(term)
        return SimpleSQLiteQuery(
            "$ALBUM_COLUMNS WHERE al.trackCount > 0 AND $ALBUM_MATCH " +
                "ORDER BY CASE WHEN al.title LIKE ? ESCAPE '\\' THEN 0 " +
                "WHEN al.title LIKE ? ESCAPE '\\' THEN 1 ELSE 2 END, " +
                "${AlbumSort.ARTIST.orderBy}${limitClause(limit)}",
            arrayOf(anywhere, anywhere, startingWith(term), anywhere),
        )
    }

    fun searchAlbumsCount(term: String): SupportSQLiteQuery {
        val anywhere = containing(term)
        return SimpleSQLiteQuery(
            "SELECT COUNT(*) FROM albums al JOIN artists ar ON ar.id = al.artistId " +
                "WHERE al.trackCount > 0 AND $ALBUM_MATCH",
            arrayOf(anywhere, anywhere),
        )
    }

    private const val TRACK_MATCH =
        "(t.title LIKE ? ESCAPE '\\' OR ar.name LIKE ? ESCAPE '\\' OR al.title LIKE ? ESCAPE '\\')"

    private const val ARTIST_MATCH =
        "(ar.name LIKE ? ESCAPE '\\' OR ar.id IN " +
            "(SELECT groupArtistId FROM artists WHERE name LIKE ? ESCAPE '\\'))"

    private const val ALBUM_MATCH = "(al.title LIKE ? ESCAPE '\\' OR ar.name LIKE ? ESCAPE '\\')"

    /** The term with LIKE's own characters taken literally, under the ESCAPE '\\' above. */
    private fun escaped(term: String): String =
        term.trim().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")

    private fun containing(term: String): String = "%${escaped(term)}%"

    private fun startingWith(term: String): String = "${escaped(term)}%"

    private fun limitClause(limit: Int?): String = limit?.let { " LIMIT $it" }.orEmpty()

    /** Single row lookups, for resolving one browse node. */
    fun tracksForTrack(trackId: Long): SupportSQLiteQuery =
        SimpleSQLiteQuery("$TRACK_COLUMNS AND t.id = ?", arrayOf(trackId))

    fun artistsForId(artistId: Long): SupportSQLiteQuery =
        SimpleSQLiteQuery("$ARTIST_COLUMNS WHERE ar.id = ?", arrayOf(artistId))

    fun albumsForId(albumId: Long): SupportSQLiteQuery =
        SimpleSQLiteQuery("$ALBUM_COLUMNS WHERE al.id = ?", arrayOf(albumId))

    /**
     * Tracks by an artist, on albums credited to them, or belonging to anyone
     * grouped into them. Four binds, all the same artist id.
     *
     * Kept on one line: it is interpolated into ordinary quoted strings, and a
     * multi-line fragment would break them.
     */
    private const val BY_ARTIST_OR_GROUPED =
        "(t.artistId = ? OR al.artistId = ? " +
            "OR t.artistId IN (SELECT id FROM artists WHERE groupArtistId = ?) " +
            "OR al.artistId IN (SELECT id FROM artists WHERE groupArtistId = ?))"

    /**
     * An artist worth listing: one whose page would not open empty.
     *
     * Hiding a track is not deleting it, so an artist whose every track has
     * been removed still has a row, an album count and a name -- and used to
     * still have a place in the list, leading to a page with nothing on it.
     *
     * Reads the rollup rather than asking the tracks table, which is what makes
     * this free at read time. That is only correct because `trackCount` counts
     * exactly what the page shows -- including tracks reached through the
     * ALBUM artist, so "Various Artists" is not mistaken for empty -- and
     * because every path that hides or restores a track recomputes the rollups
     * before returning. Break either and compilations start disappearing.
     */
    private const val HAS_SOMETHING_TO_SHOW = "ar.trackCount > 0"

    private const val ARTIST_COLUMNS = """
        SELECT ar.id AS id, ar.name AS name,
               ar.albumCount AS albumCount, ar.trackCount AS trackCount,
               ar.artworkId AS artworkId, ar.logoArtworkId AS logoArtworkId,
               ar.preferLogo AS preferLogo, ar.sortAs AS sortAs,
               ar.groupArtistId AS groupArtistId, ar.bannerArtworkId AS bannerArtworkId
        FROM artists ar
    """

    private const val ALBUM_COLUMNS = """
        SELECT al.id AS id, al.title AS title, ar.name AS artistName,
               al.year AS year, al.trackCount AS trackCount,
               al.artworkId AS artworkId
        FROM albums al
        JOIN artists ar ON ar.id = al.artistId
    """
}

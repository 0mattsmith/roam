package app.roam.data.catalog.metadata

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import javax.inject.Inject
import javax.inject.Singleton

/**
 * MusicBrainz, and Cover Art Archive alongside it.
 *
 * The canonical source for what an album actually contains -- which is a
 * different question from what YouTube happens to have. Used both to fill in a
 * downloaded track's tags and to show the real tracklist for an album,
 * including the tracks that are missing from the library.
 *
 * TWO RULES, both enforced by their infrastructure rather than by etiquette:
 * one request per second, and a User-Agent that identifies the application.
 * Break either and the answer becomes 503 for everyone on your address.
 */
@Singleton
class MusicBrainz @Inject constructor() : ReleaseSource {

    override val source = MetadataSource.MUSICBRAINZ

    /** No account, no token, nothing to set up. Always usable. */
    override suspend fun available(): Boolean = true


    private val client = OkHttpClient()

    /**
     * Every call goes through here, so the rate limit holds across callers.
     * The delay is AFTER the request rather than before, so the first lookup in
     * a session is not made to wait for a limit nobody has used yet.
     */
    private val gate = Mutex()

    private suspend fun get(url: String): JSONObject? = withContext(Dispatchers.IO) {
        gate.withLock {
            try {
                val request = Request.Builder()
                    .url(url)
                    .header("User-Agent", USER_AGENT)
                    .build()

                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) return@use null
                    response.body?.string()?.let { JSONObject(it) }
                }
            } finally {
                delay(RATE_LIMIT_MS)
            }
        }
    }

    /**
     * Candidate releases for a free-text query.
     *
     * Deliberately returns several. The same album exists as an original, a
     * remaster, a deluxe edition and three regional pressings with different
     * tracklists, and only the person looking at them knows which they own.
     */
    override suspend fun searchReleases(
        query: String,
        limit: Int,
        compilationsOnly: Boolean,
    ): Result<List<ReleaseMatch>> =
        runCatching {
            if (query.isBlank()) return@runCatching emptyList()
            // Lucene syntax, which is what the search endpoint speaks. The
            // secondary type is what distinguishes a various-artists
            // collection from a studio album of the same name.
            val lucene = if (compilationsOnly) {
                "${query.trim()} AND secondarytype:compilation"
            } else {
                query.trim()
            }
            val url = "$BASE/release/?query=${lucene.encoded()}&fmt=json&limit=$limit"
            val json = get(url) ?: return@runCatching emptyList()
            val releases = json.optJSONArray("releases") ?: return@runCatching emptyList()

            (0 until releases.length()).mapNotNull { i ->
                val release = releases.optJSONObject(i) ?: return@mapNotNull null
                val id = release.optString("id").ifBlank { return@mapNotNull null }
                ReleaseMatch(
                    id = id,
                    source = MetadataSource.MUSICBRAINZ,
                    title = release.optString("title").ifBlank { "Unknown" },
                    artist = release.creditedArtist(),
                    year = release.optString("date").take(4).toIntOrNull(),
                    trackCount = release.optInt("track-count"),
                    format = release.optJSONArray("media")
                        ?.optJSONObject(0)
                        ?.optString("format")
                        ?.ifBlank { null },
                    coverUrl = coverUrl(id),
                )
            }
        }

    override suspend fun searchArtists(query: String, limit: Int): Result<List<ArtistMatch>> =
        runCatching {
            if (query.isBlank()) return@runCatching emptyList()
            val url = "$BASE/artist/?query=${query.trim().encoded()}&fmt=json&limit=$limit"
            val artists = get(url)?.optJSONArray("artists") ?: return@runCatching emptyList()

            (0 until artists.length()).mapNotNull { i ->
                val artist = artists.optJSONObject(i) ?: return@mapNotNull null
                ArtistMatch(
                    id = artist.optString("id").ifBlank { return@mapNotNull null },
                    source = MetadataSource.MUSICBRAINZ,
                    name = artist.optString("name").ifBlank { "Unknown" },
                    // The disambiguation is the whole point of showing a list:
                    // three bands called Nirvana, and only one is the one.
                    detail = listOfNotNull(
                        artist.optString("disambiguation").ifBlank { null },
                        artist.optString("country").ifBlank { null },
                    ).joinToString(" · ").ifBlank { null },
                    // MusicBrainz holds no images of its own.
                    imageUrl = null,
                )
            }
        }

    override suspend fun releasesForArtist(artistId: String, limit: Int): Result<List<ReleaseMatch>> =
        runCatching {
            // RELEASE GROUPS, not releases. Browsing releases answers with every
            // pressing, country edition and bootleg as a row of its own, capped
            // at a hundred -- so a prolific act's hundred came back as reissues
            // and singles, and their studio albums were simply not in it. A
            // group is one record however many editions it has, carries its
            // primary and secondary types, and opening one offers the editions.
            //
            // Albums and EPs only, which is where mixtapes, live albums and
            // compilations live too; singles would bury the albums again.
            val out = ArrayList<ReleaseMatch>()
            var offset = 0
            while (out.size < limit) {
                val url = "$BASE/release-group?artist=$artistId&type=album%7Cep" +
                    "&inc=artist-credits&fmt=json&limit=$MAX_LIMIT&offset=$offset"
                val page = get(url) ?: break
                val groups = page.optJSONArray("release-groups") ?: break
                for (i in 0 until groups.length()) {
                    groups.optJSONObject(i)?.let { grouped(it) }?.let { out += it }
                }
                offset += groups.length()
                if (groups.length() < MAX_LIMIT || offset >= page.optInt("release-group-count")) break
            }
            out.sortedByDescending { it.year ?: 0 }
        }

    /** One release group, as a discography row. */
    private fun grouped(group: JSONObject): ReleaseMatch? {
        val id = group.optString("id").ifBlank { return null }
        val secondary = group.optJSONArray("secondary-types")
            ?.let { arr -> (0 until arr.length()).map { arr.optString(it) } }
            .orEmpty()
            .filter { it.isNotBlank() }
        return ReleaseMatch(
            id = id,
            source = MetadataSource.MUSICBRAINZ,
            title = group.optString("title").ifBlank { "Unknown" },
            artist = group.creditedArtist(),
            year = group.optString("first-release-date").take(4).toIntOrNull(),
            trackCount = 0,
            format = null,
            coverUrl = coverArtGroupUrl(id),
            isCompilation = secondary.any { it.equals("Compilation", ignoreCase = true) },
            primaryType = group.optString("primary-type").ifBlank { null },
            secondaryTypes = secondary,
            isGroup = true,
        )
    }

    /**
     * Every release in one release group -- every edition of one record --
     * official ones first, then the oldest: what a pasted release-group id
     * opens on, each edition offered as the album sheet's choice
     * (docs/SEARCH.md, "Links and ids").
     */
    suspend fun releasesInGroup(groupId: String): Result<List<ReleaseMatch>> = runCatching {
        val url = "$BASE/release?release-group=$groupId" +
            "&inc=artist-credits+media+release-groups&fmt=json&limit=$MAX_LIMIT"
        val releases = get(url)?.optJSONArray("releases") ?: return@runCatching emptyList()

        (0 until releases.length())
            .mapNotNull { releases.optJSONObject(it) }
            .sortedWith(
                compareBy<JSONObject>(
                    { !it.optString("status").equals("Official", ignoreCase = true) },
                    // Undated last, rather than first by sorting as "".
                    { it.optString("date").ifBlank { "9999" } },
                )
            )
            .mapNotNull { browsed(it) }
    }

    /**
     * One recording, with every release it is on. Where a pasted recording id
     * files is chosen from these the way a video's is.
     */
    suspend fun recording(mbid: String): Result<RecordingMatch?> = runCatching {
        val url = "$BASE/recording/$mbid?inc=releases+release-groups+artist-credits+media&fmt=json"
        val json = get(url) ?: return@runCatching null
        // A lookup answers with the recording itself, a search with a list of
        // them. Wrapped, so one reading serves both.
        RecordingResults.parse(JSONObject().put("recordings", JSONArray().put(json))).firstOrNull()
    }

    /** One artist, for a pasted artist link: enough to open their discography. */
    suspend fun artist(mbid: String): Result<ArtistMatch?> = runCatching {
        val json = get("$BASE/artist/$mbid?fmt=json") ?: return@runCatching null
        ArtistMatch(
            id = json.optString("id").ifBlank { mbid },
            source = MetadataSource.MUSICBRAINZ,
            name = json.optString("name").ifBlank { return@runCatching null },
            detail = listOfNotNull(
                json.optString("disambiguation").ifBlank { null },
                json.optString("country").ifBlank { null },
            ).joinToString(" · ").ifBlank { null },
            imageUrl = null,
        )
    }

    /** One release from a browse answer, as a search row would show it. */
    private fun browsed(release: JSONObject): ReleaseMatch? {
        val id = release.optString("id").ifBlank { return null }
        val media = release.optJSONArray("media")
        return ReleaseMatch(
            id = id,
            source = MetadataSource.MUSICBRAINZ,
            title = release.optString("title").ifBlank { "Unknown" },
            artist = release.creditedArtist(),
            year = release.optString("date").take(4).toIntOrNull(),
            // Every disc, not the first: a double album is two media.
            trackCount = (0 until (media?.length() ?: 0))
                .sumOf { media?.optJSONObject(it)?.optInt("track-count") ?: 0 },
            format = media?.optJSONObject(0)?.optString("format")?.ifBlank { null },
            coverUrl = coverUrl(id),
            // MusicBrainz has no popularity data at all.
            popularity = null,
            isCompilation = release.isCompilation(),
        )
    }

    /**
     * Recordings with this title by this artist, each with the releases it
     * appears on.
     *
     * What a video is put to. Its title and channel are clues, not answers,
     * and this is the question they are asked. The artist is required, because
     * a title alone finds every cover version anyone ever recorded. Both are
     * phrases, which match INSIDE a longer name as well -- the caller narrows
     * that down by comparing the answers, not by trusting the ranking.
     *
     * The limit is the most the API allows, and it needs to be. A famous song
     * comes back as dozens of recordings with one title and one artist -- the
     * studio take, a remaster, live ones off every tour -- all scoring alike,
     * so the one wanted can sit anywhere in the list.
     *
     * An error page FAILS rather than coming back empty: "MusicBrainz does not
     * know this song" and "MusicBrainz said 503" lead to different sentences
     * on screen, and only one of them is about the song.
     */
    suspend fun searchRecordings(
        title: String,
        artist: String,
        limit: Int = MAX_LIMIT,
    ): Result<List<RecordingMatch>> = runCatching {
        if (title.isBlank() || artist.isBlank()) return@runCatching emptyList()
        val lucene = "recording:${title.phrase()} AND artist:${artist.phrase()}"
        val url = "$BASE/recording/?query=${lucene.encoded()}&fmt=json&limit=$limit"
        val json = get(url) ?: error("MusicBrainz did not answer")
        RecordingResults.parse(json)
    }.onFailure {
        // runCatching catches cancellation too, and a lookup abandoned for a
        // newer one must stop -- not come back as a failure that something
        // then tries to explain on screen.
        if (it is CancellationException) throw it
    }

    /** A Lucene phrase. Inside quotes only the quote and the backslash need escaping. */
    private fun String.phrase(): String =
        "\"" + trim().replace("\\", "\\\\").replace("\"", "\\\"") + "\""

    /** The tracklist, flattened across discs but keeping the disc number. */
    override suspend fun release(mbid: String): Result<ReleaseDetail?> = runCatching {
        val url = "$BASE/release/$mbid?inc=recordings+artist-credits&fmt=json"
        val json = get(url) ?: return@runCatching null

        val media = json.optJSONArray("media")
        val tracks = buildList {
            for (d in 0 until (media?.length() ?: 0)) {
                val disc = media?.optJSONObject(d) ?: continue
                val discNo = disc.optInt("position", d + 1)
                val entries = disc.optJSONArray("tracks") ?: continue

                for (t in 0 until entries.length()) {
                    val track = entries.optJSONObject(t) ?: continue
                    add(
                        ReleaseTrack(
                            position = track.optInt("position", t + 1),
                            discNo = discNo,
                            title = track.optString("title").ifBlank { "Unknown" },
                            // The track's own credit where it has one; a
                            // compilation's tracks each name a different act.
                            artist = track.creditedArtist()
                                .ifBlank { json.creditedArtist() },
                            durationMs = track.optLong("length").takeIf { it > 0 },
                        )
                    )
                }
            }
        }

        ReleaseDetail(
            id = mbid,
            source = MetadataSource.MUSICBRAINZ,
            coverUrl = coverUrl(mbid),
            title = json.optString("title").ifBlank { "Unknown" },
            artist = json.creditedArtist(),
            year = json.optString("date").take(4).toIntOrNull(),
            tracks = tracks,
        )
    }

    /** See [mbCredit], which the recording results read the same way. */
    private fun JSONObject.creditedArtist(): String = mbCredit(this)

    /**
     * Cover Art Archive is keyed on the SAME release id, so no second lookup
     * is needed -- the URL either resolves or 404s and the image simply does
     * not load.
     */
    private fun JSONObject.isCompilation(): Boolean {
        val types = optJSONObject("release-group")?.optJSONArray("secondary-types")
            ?: return false
        return (0 until types.length()).any { types.optString(it).equals("Compilation", true) }
    }

    private fun coverUrl(mbid: String): String = coverArtUrl(mbid)

    private fun String.encoded(): String = URLEncoder.encode(this, "UTF-8")

    private companion object {
        const val BASE = "https://musicbrainz.org/ws/2"

        /**
         * A real contact address is part of the requirement, not decoration --
         * an anonymous agent gets blocked rather than throttled.
         */
        const val USER_AGENT = "Roam/1.0 ( https://github.com/0mattsmith/roam )"

        /** One per second, with a little headroom for clock jitter. */
        const val RATE_LIMIT_MS = 1_100L

        /** The most the search API returns in one page. */
        const val MAX_LIMIT = 100
    }
}

/**
 * artist-credit is an ARRAY, because a track can be credited to several
 * acts with joining words between them ("Queen feat. David Bowie"). Taking
 * element zero loses the feature; joining them keeps what was written.
 */
internal fun mbCredit(json: JSONObject): String {
    val credits = json.optJSONArray("artist-credit") ?: return ""
    return buildString {
        for (i in 0 until credits.length()) {
            val credit = credits.optJSONObject(i) ?: continue
            append(credit.optString("name").ifBlank { credit.optJSONObject("artist")?.optString("name").orEmpty() })
            append(credit.optString("joinphrase"))
        }
    }.trim()
}

/**
 * Cover Art Archive is keyed on the SAME release id, so no second lookup is
 * needed -- the URL either resolves or 404s and the image simply does not load.
 */
internal fun coverArtUrl(mbid: String): String = "https://coverartarchive.org/release/$mbid/front-500"

/**
 * The cover of the RECORD rather than of one pressing of it. Cover Art Archive
 * answers for a release group from whichever of its releases has art, and the
 * pressing a lookup lands on -- a 1994 CD single, say -- often has none of its
 * own while the group plainly does.
 */
internal fun coverArtGroupUrl(groupId: String): String =
    "https://coverartarchive.org/release-group/$groupId/front-500"

/**
 * A recording search's answer as plain values.
 *
 * Apart from the client so the shape can be tested without a network: the
 * search API nests the one matching track inside each release's medium, under
 * a key spelled differently from a release lookup's ("track", not "tracks").
 */
internal object RecordingResults {

    fun parse(json: JSONObject): List<RecordingMatch> {
        val recordings = json.optJSONArray("recordings") ?: return emptyList()
        return (0 until recordings.length()).mapNotNull { i ->
            val rec = recordings.optJSONObject(i) ?: return@mapNotNull null
            val releases = rec.optJSONArray("releases")
            RecordingMatch(
                id = rec.text("id") ?: return@mapNotNull null,
                title = rec.text("title").orEmpty(),
                artist = mbCredit(rec),
                artistNames = creditNames(rec),
                lengthMs = rec.optLong("length").takeIf { it > 0 },
                releases = (0 until (releases?.length() ?: 0))
                    .mapNotNull { r -> releases?.optJSONObject(r)?.let { appearance(it) } },
            )
        }
    }

    private fun appearance(release: JSONObject): ReleaseAppearance? {
        val id = release.text("id") ?: return null
        val group = release.optJSONObject("release-group")
        val secondary = group?.optJSONArray("secondary-types")
        val medium = release.optJSONArray("media")?.optJSONObject(0)
        val track = (medium?.optJSONArray("track") ?: medium?.optJSONArray("tracks"))?.optJSONObject(0)
        val groupId = group?.text("id")
        return ReleaseAppearance(
            id = id,
            groupId = groupId,
            title = release.text("title").orEmpty(),
            artist = mbCredit(release),
            date = release.text("date"),
            status = release.text("status"),
            primaryType = group?.text("primary-type"),
            secondaryTypes = secondary
                ?.let { arr -> (0 until arr.length()).mapNotNull { arr.optString(it).trim().ifEmpty { null } } }
                .orEmpty(),
            trackNumber = trackNumber(medium, track),
            coverUrl = groupId?.let(::coverArtGroupUrl) ?: coverArtUrl(id),
        )
    }

    /**
     * Where on its disc the track sits: its position where given, else the
     * medium's offset, and only then the digits of its number -- on vinyl
     * "B2" is the seventh track and its digits say two.
     */
    private fun trackNumber(medium: JSONObject?, track: JSONObject?): Int? =
        track?.optInt("position", 0)?.takeIf { it > 0 }
            ?: medium?.optInt("track-offset", -1)?.takeIf { it >= 0 }?.plus(1)
            ?: track?.optString("number")?.filter { it.isDigit() }?.toIntOrNull()

    /**
     * A field's text, or null when it is missing, blank or JSON null. Android's
     * org.json reads a JSON null as the four letters "null" through optString,
     * and a release with no type is exactly where the catalogue sends one.
     */
    private fun JSONObject.text(key: String): String? =
        if (isNull(key)) null else optString(key).trim().takeIf { it.isNotEmpty() }

    /**
     * Each act separately, as credited AND as named. A credit can spell an
     * act differently from the act's own entry -- "Jay Z" on one record,
     * "JAY-Z" on the artist -- and either is what a video might say.
     */
    private fun creditNames(json: JSONObject): List<String> {
        val credits = json.optJSONArray("artist-credit") ?: return emptyList()
        return (0 until credits.length()).flatMap { i ->
            val credit = credits.optJSONObject(i) ?: return@flatMap emptyList()
            listOf(credit.optString("name"), credit.optJSONObject("artist")?.optString("name").orEmpty())
        }.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    }
}

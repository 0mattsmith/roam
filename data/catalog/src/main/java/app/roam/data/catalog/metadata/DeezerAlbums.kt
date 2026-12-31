package app.roam.data.catalog.metadata

import app.roam.core.model.Ids
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder
import javax.inject.Inject
import javax.inject.Singleton

/**
 * An artist's own studio records, from Deezer: the basics, without the
 * thousand pressings, bootlegs and guest spots a full catalogue carries.
 *
 * Deezer lists what the labels deliver, and types each record album, EP,
 * single or compilation (`record_type`). It needs no account or key -- the
 * same public API the artist photos come from. It does not mark a live album,
 * so those are told by their titles, and it lists every edition of a record
 * separately, so editions are folded into the first-released one.
 *
 * Rows only: a tracklist still comes from MusicBrainz or Discogs, found by
 * name when one is opened ([ReleaseMatch.findByName]).
 */
@Singleton
class DeezerAlbums @Inject constructor() {

    private val client = OkHttpClient()

    /** Empty when Deezer does not know the artist by exactly that name. */
    suspend fun studioAlbums(artist: String): Result<List<ReleaseMatch>> = runCatching {
        withContext(Dispatchers.IO) {
            val wanted = Ids.normalise(artist)
            val found = get("$BASE/search/artist?q=${artist.encoded()}&limit=5")
                ?.optJSONArray("data") ?: return@withContext emptyList()
            val id = (0 until found.length())
                .mapNotNull { found.optJSONObject(it) }
                .firstOrNull { Ids.normalise(it.optString("name")) == wanted }
                ?.optLong("id")?.takeIf { it > 0 }
                ?: return@withContext emptyList()

            val albums = get("$BASE/artist/$id/albums?limit=$LIMIT")
                ?.optJSONArray("data") ?: return@withContext emptyList()
            val rows = (0 until albums.length()).mapNotNull { albums.optJSONObject(it) }
                .filter { it.optString("record_type").lowercase() in STUDIO }
                .filterNot { LIVE.containsMatchIn(it.optString("title")) }
                .map { album ->
                    ReleaseMatch(
                        id = "deezer:${album.optLong("id")}",
                        source = MetadataSource.MUSICBRAINZ,
                        title = album.optString("title").ifBlank { "Unknown" },
                        artist = artist,
                        year = album.optString("release_date").take(4).toIntOrNull(),
                        trackCount = album.optInt("nb_tracks"),
                        format = null,
                        coverUrl = album.optString("cover_xl").ifBlank { album.optString("cover_big") }
                            .ifBlank { null },
                        primaryType = if (album.optString("record_type").equals("ep", true)) "EP" else "Album",
                        findByName = true,
                    )
                }
            // One row per record: the deluxe, the remaster and the anniversary
            // edition are the same album, kept as the first that came out.
            rows.sortedBy { it.year ?: Int.MAX_VALUE }
                .distinctBy { Ids.normalise(EDITION.replace(it.title, "")) }
        }
    }

    private fun get(url: String): JSONObject? {
        val request = Request.Builder().url(url).header("User-Agent", USER_AGENT).build()
        return client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) null else response.body?.string()?.let { JSONObject(it) }
        }
    }

    private fun String.encoded(): String = URLEncoder.encode(this, "UTF-8")

    private companion object {
        const val BASE = "https://api.deezer.com"
        const val LIMIT = 200
        const val USER_AGENT = "Roam/1.0 (https://github.com/0mattsmith/roam)"
        val STUDIO = setOf("album", "ep")
        val LIVE = Regex("""\blive\s+(at|in|from)\b|[(\[]\s*live\b""", RegexOption.IGNORE_CASE)
        val EDITION = Regex(
            """\s*[(\[][^)\]]*\b(deluxe|remaster(ed)?|edition|anniversary|expanded|bonus)\b[^)\]]*[)\]]""",
            RegexOption.IGNORE_CASE,
        )
    }
}

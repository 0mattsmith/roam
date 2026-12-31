package app.roam.feature.webui

import app.roam.core.model.AlbumSort
import app.roam.core.model.TrackSort

/**
 * The jobs the queue page offers, by their slug in the URL.
 *
 * A slug rather than an ordinal for the same reason settings store enums by
 * name: a constant inserted in the middle would silently renumber every
 * bookmark. The labels and the explanations live in the front end, because
 * copy is not the server's business and changing a word should not recompile
 * anything.
 */
enum class QueueJob(val slug: String) {
    NEEDS_LOOK("needs-look"),
    NO_YEAR("no-year"),
    NO_GENRE("no-genre"),
    NO_COVER("no-cover"),
    FROZEN("frozen"),
    MISSING("missing");

    companion object {
        fun bySlug(slug: String): QueueJob? = entries.firstOrNull { it.slug == slug }
    }
}

/** The library's tabs, by their name in the URL. */
enum class LibraryList(val slug: String) {
    ARTISTS("artists"), ALBUMS("albums"), SONGS("songs"), LOVED("loved");

    companion object {
        fun bySlug(slug: String): LibraryList? = entries.firstOrNull { it.slug == slug }
    }
}

enum class QueueFrom { LIBRARY, LOVED, ARTIST }

/** Everything the server can be asked for. */
sealed interface Route {
    /** The one HTML page. */
    data object Index : Route

    /** A static file out of the module's assets. */
    data class Asset(val name: String) : Route

    /** Every count at once, which is the whole landing page. */
    data object Counts : Route

    /** The rows behind one count. */
    data class Job(val job: QueueJob, val limit: Int, val offset: Int) : Route

    /** One page of a library tab. */
    data class Library(
        val list: LibraryList,
        val limit: Int,
        val offset: Int,
        val albumSort: AlbumSort = AlbumSort.ARTIST,
        val trackSort: TrackSort = TrackSort.ARTIST,
    ) : Route

    data class Artist(val id: Long) : Route

    data class Album(val id: Long) : Route

    data class Search(val term: String) : Route

    /** Songs to play now, in the order to play them. */
    data class Queue(val from: QueueFrom, val id: Long = 0) : Route

    /** A track's audio, a piece at a time. */
    data class Stream(val id: Long) : Route

    /** The heart, set or cleared. */
    data class Love(val id: Long) : Route

    /** The browser left a track: a play, a skip or neither. */
    data class Left(val id: Long) : Route

    /** Cover bytes, straight off disk. */
    data class Artwork(val id: String, val size: Int?) : Route

    /** The PIN being offered. */
    data object Pin : Route

    /** Nothing here. Also what a path that tries to escape assets/ becomes. */
    data object NotFound : Route
}

/**
 * Turns a request into a [Route], and nothing else.
 *
 * Pure and separate from the server so that it can be tested without a socket
 * -- the server is the part that cannot be unit-tested on the JVM, so as
 * little as possible lives in it. Deciding what a URL means is the part most
 * likely to be wrong, and it is all here.
 */
object WebRoutes {

    /** Beyond this a browser is asking for more than it can show at once. */
    const val MAX_LIMIT = 200
    const val DEFAULT_LIMIT = 50

    /** Served without a PIN: the page that asks for the PIN, and its styling. */
    fun isPublic(route: Route): Boolean =
        route is Route.Index || route is Route.Asset || route is Route.Pin

    fun parse(method: String, uri: String, params: Map<String, String> = emptyMap()): Route {
        val path = uri.substringBefore('?').trimEnd('/').ifEmpty { "/" }

        if (path == "/" || path == "/index.html") return Route.Index

        if (!path.startsWith("/api/")) {
            // An asset, and the name is checked rather than trusted. "../"
            // inside a path the AssetManager will happily follow is the oldest
            // mistake in serving files, and the guard belongs here where it is
            // visible, not at the open() call where it looks like a detail.
            val name = path.removePrefix("/")
            return if (isSafeAsset(name)) Route.Asset(name) else Route.NotFound
        }

        val rest = path.removePrefix("/api/")
        val segments = rest.split('/')

        return when {
            rest == "counts" && method == "GET" -> Route.Counts

            rest == "pin" && method == "POST" -> Route.Pin

            segments.size == 2 && segments[0] == "job" && method == "GET" -> {
                val job = QueueJob.bySlug(segments[1]) ?: return Route.NotFound
                Route.Job(
                    job = job,
                    limit = params["limit"]?.toIntOrNull()
                        ?.coerceIn(1, MAX_LIMIT) ?: DEFAULT_LIMIT,
                    // Negative is not a smaller page, it is a different query.
                    offset = params["offset"]?.toIntOrNull()?.coerceAtLeast(0) ?: 0,
                )
            }

            segments.size == 1 && method == "GET" && LibraryList.bySlug(rest) != null ->
                Route.Library(
                    list = LibraryList.bySlug(rest) ?: return Route.NotFound,
                    limit = params["limit"]?.toIntOrNull()?.coerceIn(1, MAX_LIMIT) ?: DEFAULT_LIMIT,
                    offset = params["offset"]?.toIntOrNull()?.coerceAtLeast(0) ?: 0,
                    // By name against the enum. The sort is SQL, so a value
                    // that is not one of ours must become the default, never
                    // text in a query.
                    albumSort = AlbumSort.entries.firstOrNull { it.name.equals(params["sort"], true) }
                        ?: AlbumSort.ARTIST,
                    trackSort = TrackSort.entries.firstOrNull { it.name.equals(params["sort"], true) }
                        ?: TrackSort.ARTIST,
                )

            rest == "search" && method == "GET" ->
                params["q"]?.trim()?.take(MAX_TERM)?.takeIf { it.isNotEmpty() }
                    ?.let { Route.Search(it) } ?: Route.NotFound

            rest == "play/library" && method == "GET" -> Route.Queue(QueueFrom.LIBRARY)
            rest == "play/loved" && method == "GET" -> Route.Queue(QueueFrom.LOVED)
            segments.size == 3 && segments[0] == "play" && segments[1] == "artist" && method == "GET" ->
                withId(segments[2]) { Route.Queue(QueueFrom.ARTIST, it) }

            segments.size == 2 && method == "GET" && segments[0] == "artist" ->
                withId(segments[1]) { Route.Artist(it) }
            segments.size == 2 && method == "GET" && segments[0] == "album" ->
                withId(segments[1]) { Route.Album(it) }
            segments.size == 2 && method == "GET" && segments[0] == "stream" ->
                withId(segments[1]) { Route.Stream(it) }

            segments.size == 3 && method == "POST" && segments[0] == "track" -> when (segments[2]) {
                "loved" -> withId(segments[1]) { Route.Love(it) }
                "left" -> withId(segments[1]) { Route.Left(it) }
                else -> Route.NotFound
            }

            segments.size == 2 && segments[0] == "artwork" && method == "GET" -> {
                val id = segments[1]
                // Artwork ids are hex sha256. Checking the SHAPE is what stops
                // this being a file read primitive with an id-shaped argument.
                if (!id.matches(HEX)) Route.NotFound
                else Route.Artwork(id, params["size"]?.toIntOrNull()?.takeIf { it > 0 })
            }

            else -> Route.NotFound
        }
    }

    /** Ids are 64-bit hashes, so half of them are negative. */
    private fun withId(raw: String, route: (Long) -> Route): Route =
        raw.toLongOrNull()?.let(route) ?: Route.NotFound

    /** Longer than any title; past it somebody is not searching. */
    private const val MAX_TERM = 200

    private val HEX = Regex("^[0-9a-f]{16,64}$")

    /**
     * A plain filename in a known set, not a path.
     *
     * Allow-listing the handful of files that exist is stricter than
     * sanitising, and it costs nothing: a front end with no build step has no
     * file the author did not type. It does mean a new asset has to be added
     * here as well as written, so `tools/check-deps.py` compares this list
     * against the assets directory in both directions -- a file with no entry
     * is a 404 on something plainly there, an entry with no file is a 404
     * nothing explains.
     */
    fun isSafeAsset(name: String): Boolean = name in ASSETS

    val ASSETS = setOf(
        "app.js",
        "ui.js",
        "backend.js",
        "library.js",
        "player.js",
        "needs-a-look.js",
        "style.css",
        // Installable as a windowed app. The manifest and the icons are public
        // for the same reason index.html is: a browser reads them before it has
        // any idea what a PIN is, and an install that showed a broken icon
        // would be worse than no install.
        "manifest.webmanifest",
        "icon.svg",
        "icon-192.png",
        "icon-512.png",
        "icon-maskable-512.png",
        "apple-touch-icon.png",
    )

    /**
     * Content type by extension.
     *
     * Here rather than in the server because it is a decision, and everything
     * decidable in this module is testable. `application/manifest+json` is the
     * registered type and the one Chrome wants -- served as plain json the
     * manifest is fetched and then ignored, which looks exactly like not having
     * written one.
     */
    fun mime(name: String): String = when {
        name.endsWith(".js") -> "application/javascript"
        name.endsWith(".css") -> "text/css"
        name.endsWith(".svg") -> "image/svg+xml"
        name.endsWith(".png") -> "image/png"
        name.endsWith(".webmanifest") -> "application/manifest+json"
        name.endsWith(".html") -> "text/html"
        else -> "application/octet-stream"
    }
}

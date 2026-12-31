package app.roam.feature.webui

import app.roam.core.model.AlbumSort
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What a URL means. All of it, because this is the part of the server that can
 * be tested without a socket, and the part most likely to be wrong.
 */
class WebRoutesTest {

    private fun get(uri: String, params: Map<String, String> = emptyMap()) =
        WebRoutes.parse("GET", uri, params)

    @Test
    fun `root and index are the same page`() {
        assertEquals(Route.Index, get("/"))
        assertEquals(Route.Index, get("/index.html"))
        // A trailing slash is a typo, not a different resource.
        assertEquals(Route.Index, get("//"))
    }

    @Test
    fun `a query string is not part of the path`() {
        assertEquals(Route.Index, get("/?reload=1"))
    }

    @Test
    fun `the real assets are served and nothing else is`() {
        assertEquals(Route.Asset("app.js"), get("/app.js"))
        assertEquals(Route.Asset("style.css"), get("/style.css"))
        assertEquals(Route.NotFound, get("/secrets.txt"))
    }

    // The allow-list against the directory it allow-lists is checked by
    // tools/check-deps.py instead: a unit test would have to find the assets
    // through a relative path, and a test that silently checks nothing when
    // the working directory moves is worse than no test.

    @Test
    fun `installing as an app needs the manifest and the icons`() {
        assertEquals(Route.Asset("manifest.webmanifest"), get("/manifest.webmanifest"))
        assertEquals(Route.Asset("icon-192.png"), get("/icon-192.png"))
        assertEquals(Route.Asset("icon-512.png"), get("/icon-512.png"))
        assertEquals(Route.Asset("apple-touch-icon.png"), get("/apple-touch-icon.png"))

        // Read before a browser has any idea what a PIN is. An install that
        // showed a broken icon would be worse than no install.
        assertTrue(WebRoutes.isPublic(Route.Asset("manifest.webmanifest")))
        assertTrue(WebRoutes.isPublic(Route.Asset("icon-512.png")))
    }

    /**
     * Served as plain json, a manifest is fetched and then ignored -- which
     * looks exactly like not having written one.
     */
    @Test
    fun `the manifest gets its registered content type`() {
        assertEquals("application/manifest+json", WebRoutes.mime("manifest.webmanifest"))
        assertEquals("image/png", WebRoutes.mime("icon-512.png"))
        assertEquals("image/svg+xml", WebRoutes.mime("icon.svg"))
        assertEquals("text/html", WebRoutes.mime("index.html"))
        assertEquals("application/javascript", WebRoutes.mime("app.js"))
        assertEquals("text/css", WebRoutes.mime("style.css"))
        assertEquals("application/octet-stream", WebRoutes.mime("mystery"))
    }

    /**
     * The oldest mistake in serving files. An allow-list cannot be talked
     * round -- there is no encoding of "../../databases/roam.db" that is in it.
     */
    @Test
    fun `traversal is refused however it is spelled`() {
        assertEquals(Route.NotFound, get("/../databases/roam.db"))
        assertEquals(Route.NotFound, get("/web/../../app.js"))
        assertEquals(Route.NotFound, get("/..%2Fapp.js"))
        assertEquals(Route.NotFound, get("/subdir/app.js"))
        assertFalse(WebRoutes.isSafeAsset("../app.js"))
        assertFalse(WebRoutes.isSafeAsset("app.js/../../x"))
    }

    @Test
    fun `counts is a GET and only a GET`() {
        assertEquals(Route.Counts, get("/api/counts"))
        assertEquals(Route.NotFound, WebRoutes.parse("POST", "/api/counts"))
    }

    @Test
    fun `pin is a POST and only a POST`() {
        assertEquals(Route.Pin, WebRoutes.parse("POST", "/api/pin"))
        assertEquals(Route.NotFound, get("/api/pin"))
    }

    @Test
    fun `every job slug resolves, and nothing else does`() {
        for (job in QueueJob.entries) {
            val route = get("/api/job/${job.slug}")
            assertEquals(Route.Job(job, WebRoutes.DEFAULT_LIMIT, 0), route)
        }
        assertEquals(Route.NotFound, get("/api/job/no-such-job"))
        assertEquals(Route.NotFound, get("/api/job"))
    }

    @Test
    fun `paging is clamped rather than trusted`() {
        val huge = get("/api/job/no-year", mapOf("limit" to "100000")) as Route.Job
        assertEquals(WebRoutes.MAX_LIMIT, huge.limit)

        val zero = get("/api/job/no-year", mapOf("limit" to "0")) as Route.Job
        assertEquals(1, zero.limit)

        val nonsense = get("/api/job/no-year", mapOf("limit" to "lots")) as Route.Job
        assertEquals(WebRoutes.DEFAULT_LIMIT, nonsense.limit)

        // A negative offset is not a smaller page, it is a different query.
        val back = get("/api/job/no-year", mapOf("offset" to "-50")) as Route.Job
        assertEquals(0, back.offset)
    }

    /**
     * An artwork id is a sha256 prefix. Checking the shape is what keeps this
     * from being a file-read primitive that happens to take an id.
     */
    @Test
    fun `artwork ids must look like hashes`() {
        val ok = get("/api/artwork/a3f9c1b2d4e5f607") as Route.Artwork
        assertEquals("a3f9c1b2d4e5f607", ok.id)
        assertEquals(null, ok.size)

        assertEquals(Route.NotFound, get("/api/artwork/../../roam.db"))
        assertEquals(Route.NotFound, get("/api/artwork/A3F9C1B2D4E5F607"))
        assertEquals(Route.NotFound, get("/api/artwork/short"))
        assertEquals(Route.NotFound, get("/api/artwork/not-hex-at-all-xyz"))
    }

    @Test
    fun `a size is taken only when it is a positive number`() {
        val sized = get("/api/artwork/a3f9c1b2d4e5f607", mapOf("size" to "320")) as Route.Artwork
        assertEquals(320, sized.size)

        val negative = get("/api/artwork/a3f9c1b2d4e5f607", mapOf("size" to "-1")) as Route.Artwork
        assertEquals(null, negative.size)
    }

    /** The gate has to be reachable without having been through the gate. */
    @Test
    fun `only the page, its files and the pin are public`() {
        assertTrue(WebRoutes.isPublic(Route.Index))
        assertTrue(WebRoutes.isPublic(Route.Asset("app.js")))
        assertTrue(WebRoutes.isPublic(Route.Pin))

        assertFalse(WebRoutes.isPublic(Route.Counts))
        assertFalse(WebRoutes.isPublic(Route.Job(QueueJob.NO_YEAR, 50, 0)))
        assertFalse(WebRoutes.isPublic(Route.Artwork("a3f9c1b2d4e5f607", null)))
    }

    @Test
    fun `slugs are stable names, not positions`() {
        // A constant inserted in the middle must not renumber anyone's URL.
        assertEquals(QueueJob.NEEDS_LOOK, QueueJob.bySlug("needs-look"))
        assertEquals(QueueJob.NO_COVER, QueueJob.bySlug("no-cover"))
        assertEquals(null, QueueJob.bySlug("NEEDS_LOOK"))
        assertEquals(null, QueueJob.bySlug("0"))
    }

    @Test
    fun `the library's tabs page and sort`() {
        assertEquals(Route.Library(LibraryList.ARTISTS, 50, 0), get("/api/artists"))
        assertEquals(
            Route.Library(LibraryList.ALBUMS, 100, 200, albumSort = AlbumSort.YEAR),
            get("/api/albums", mapOf("limit" to "100", "offset" to "200", "sort" to "year")),
        )
        // A sort is SQL. Anything not ours is the default, never passed on.
        assertEquals(
            Route.Library(LibraryList.ALBUMS, 50, 0),
            get("/api/albums", mapOf("sort" to "1; DROP TABLE tracks")),
        )
    }

    @Test
    fun `ids are signed 64-bit, and nothing else is an id`() {
        assertEquals(Route.Album(-8646911284551352321), get("/api/album/-8646911284551352321"))
        assertEquals(Route.Stream(7), get("/api/stream/7"))
        assertEquals(Route.Queue(QueueFrom.ARTIST, 7), get("/api/play/artist/7"))
        assertEquals(Route.NotFound, get("/api/album/abc"))
        assertEquals(Route.NotFound, get("/api/stream/../7"))
    }

    @Test
    fun `hearts and plays are posts, and nothing in the library is public`() {
        assertEquals(Route.Love(7), WebRoutes.parse("POST", "/api/track/7/loved"))
        assertEquals(Route.Left(7), WebRoutes.parse("POST", "/api/track/7/left"))
        assertEquals(Route.NotFound, get("/api/track/7/loved"))
        assertFalse(WebRoutes.isPublic(Route.Stream(7)))
        assertFalse(WebRoutes.isPublic(Route.Love(7)))
        assertFalse(WebRoutes.isPublic(Route.Library(LibraryList.SONGS, 50, 0)))
    }

    @Test
    fun `an empty search is not one`() {
        assertEquals(Route.Search("oasis"), get("/api/search", mapOf("q" to " oasis ")))
        assertEquals(Route.NotFound, get("/api/search", mapOf("q" to " ")))
    }
}

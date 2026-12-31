package app.roam.data.catalog.share

import app.roam.core.database.IndexAlbumRow
import app.roam.core.database.IndexArtistRow
import app.roam.core.database.IndexTrackRow
import org.json.JSONObject
import java.io.Writer

/**
 * The library as one JSON document, for a Roam that is not on this phone.
 * The shape is docs/DESKTOP.md's, "The index".
 *
 * Written a batch at a time straight to [out], because ten thousand tracks as
 * one JSONObject tree is memory the phone may not have.
 *
 * No date inside: the same library must give the same bytes, or every sync
 * uploads a file nothing changed in.
 */
class LibraryIndex(private val out: Writer) {

    fun begin(artists: List<IndexArtistRow>, albums: List<IndexAlbumRow>) {
        out.write("{\"version\":$VERSION,\n\"artists\":[")
        rows(artists, ::artist)
        out.write("],\n\"albums\":[")
        rows(albums, ::album)
        out.write("],\n\"tracks\":[")
        first = true
    }

    /** Call as often as there are batches. */
    fun tracks(batch: List<IndexTrackRow>) {
        rows(batch, ::track, first)
        if (batch.isNotEmpty()) first = false
    }

    fun end() {
        out.write("]}\n")
        out.flush()
    }

    private var first = true

    private fun <T> rows(rows: List<T>, json: (T) -> JSONObject, start: Boolean = true) {
        rows.forEachIndexed { i, row ->
            out.write(if (start && i == 0) "\n" else ",\n")
            out.write(json(row).toString())
        }
    }

    // Ids are strings: 64-bit hashes, and JavaScript is exact to 53 bits.
    // Whatever is unset or false is left out, which is most of a track.

    private fun artist(a: IndexArtistRow): JSONObject = JSONObject()
        .put("id", a.id.toString())
        .put("name", a.name)
        .put("sort", a.sortName)
        .some("group", a.groupArtistId?.toString())
        .some("art", a.artworkId)
        .some("logo", a.logoArtworkId)
        .some("banner", a.bannerArtworkId)
        .some("preferLogo", a.preferLogo)

    private fun album(a: IndexAlbumRow): JSONObject = JSONObject()
        .put("id", a.id.toString())
        .put("title", a.title)
        .put("sort", a.sortTitle)
        .put("artist", a.artistId.toString())
        .some("compilation", a.compilation)
        .some("year", a.year)
        .some("art", a.artworkId)
        .put("addedAt", a.addedAt)

    private fun track(t: IndexTrackRow): JSONObject = JSONObject()
        .put("id", t.id.toString())
        .put("file", t.remoteId)
        .put("title", t.title)
        .put("artist", t.artistId.toString())
        .put("album", t.albumId.toString())
        .some("track", t.trackNo)
        .some("disc", t.discNo)
        .some("year", t.year)
        .some("originalYear", t.originalYear)
        .some("genre", t.genre)
        .put("durationMs", t.durationMs)
        .put("size", t.sizeBytes)
        .some("name", t.fileName)
        .some("folder", t.folderPath)
        .some("art", t.artworkId)
        .some("startMs", t.startMs)
        .some("endMs", t.endMs)
        .some("volume", t.volumePercent.takeIf { it != 0 })
        // Rounded: a float printed as a double is sixteen digits of nothing.
        .some("lufs", t.loudnessLufs?.takeIf { it.isFinite() }?.let { Math.round(it * 100) / 100.0 })
        .some("hidden", t.hidden)
        .some("guess", t.guess)
        .some("edited", t.edited)
        .some("loved", t.loved)
        .some("lovedAt", t.lovedAt)
        .some("plays", t.playCount.takeIf { it != 0 })
        .some("skips", t.skipCount.takeIf { it != 0 })
        .some("lastPlayedAt", t.lastPlayedAt)
        .put("addedAt", t.addedAt)

    private fun JSONObject.some(key: String, value: Any?): JSONObject =
        if (value == null || value == false) this else put(key, value)

    companion object {
        /** Raised only for a change an older desktop would read WRONGLY. */
        const val VERSION = 1
        const val FILE = "library.json.gz"
        const val COVERS = "covers"
    }
}

package app.roam.data.source

import androidx.media3.datasource.DataSource
import kotlinx.coroutines.flow.Flow
import java.io.File

/**
 * What a crawled file is FOR, so one flow can carry both without either being
 * mistaken for the other.
 *
 * The crawl already lists every file in every folder and throws away everything
 * that is not audio -- which is how `album.json` gets discovered for free, in
 * the same response as the tracks it describes. Fetching it separately would be
 * one extra request per album for information already in hand.
 */
enum class FileKind {
    /** A track. The only kind that becomes a row in `tracks`. */
    AUDIO,

    /** A metadata document sitting beside the music. See docs/ALBUM_JSON.md. */
    DOCUMENT,

    /**
     * A cover image sitting in an album folder.
     *
     * Carried for the same reason as DOCUMENT: the crawl already lists every
     * file in every folder, so recognising one costs nothing, and asking for it
     * later would be a round-trip per album -- which is the entire cost of a
     * crawl.
     */
    ARTWORK,
}

/** A file discovered on a remote source. Cheap -- no tags read yet. */
data class RemoteFile(
    val remoteId: String,
    val name: String,
    /** Path segments below the configured root, e.g. ["Artist", "Album"]. */
    val pathSegments: List<String>,
    val sizeBytes: Long,
    val mimeType: String,
    /** md5 / etag / mtime+size. Unchanged => nothing to re-read. */
    val revision: String?,
    val modifiedAt: Long,
    /**
     * Defaulted to AUDIO because that is what every existing caller means, and
     * a forgotten argument should keep today's behaviour rather than quietly
     * turning a track into something that is never played.
     */
    val kind: FileKind = FileKind.AUDIO,
) {
    /** Path below the root, forward slashes. What a document's entries name. */
    val path: String get() = (pathSegments + name).joinToString("/")

    /** The folder this file sits in, below the root. Empty at the top level. */
    val folderPath: String get() = pathSegments.joinToString("/")
}

/** The document names the crawl carries out. */
object DocNames {
    /**
     * The album index -- the only document read to browse, so the only one
     * worth streaming out of the crawl. `artist.json` and the per-track files
     * are read on demand by whatever needs them.
     */
    const val ALBUM = "album.json"

    /**
     * The artist index. NOT carried out of the crawl -- nothing reads it while
     * browsing, so streaming one per artist would be listings nobody uses. It
     * is named here because the writer patches it in place.
     */
    const val ARTIST = "artist.json"
}

/**
 * Where Roam keeps what it shares between its own copies: the library index
 * and the pictures it names (docs/DESKTOP.md). In the music folder's root.
 *
 * Not music, so no source may crawl it or offer it as a folder to file an
 * album in. There is a band called Roam, and with the punctuation looked past,
 * this would answer to their name.
 */
object RoamFolder {
    const val NAME = ".roam"
}

/**
 * Album cover filenames the crawl recognises.
 *
 * Lives here rather than in `:data:catalog` because the crawl needs it and the
 * dependency runs the other way. `ArtworkFiles.ALBUM_NAMES` delegates to this,
 * so the automatic pass and the manual one cannot disagree about what counts
 * as a cover -- which they would, silently, the first time one list gained an
 * extension the other did not.
 *
 * Numbered archives (cover1.jpg) are deliberately absent: exactly one file
 * answers to "the cover", and invariant 6d depends on that staying true.
 */
object CoverNames {
    val ALBUM = listOf(
        "cover.jpg", "cover.jpeg", "cover.png",
        "folder.jpg", "folder.jpeg", "folder.png",
        "front.jpg", "album.jpg",
    )

    private val LOOKUP = ALBUM.toSet()

    fun isCover(name: String): Boolean = name.lowercase() in LOOKUP
}

data class ChangeSet(
    val upserted: List<RemoteFile>,
    val removedIds: List<String>,
    val nextToken: String?,
)

enum class Capability { DELTA_SYNC, RANDOM_ACCESS, WRITE }

/**
 * One contract for Drive, SMB and WebDAV. Adding a source type later means
 * one new module and nothing else changes.
 */
interface SourceProvider {

    val sourceId: String
    val capabilities: Set<Capability>

    /** Full recursive crawl. Emits as it goes so the UI can show progress. */
    fun listAll(root: String): Flow<RemoteFile>

    /**
     * Delta since [token]. Drive implements this with changes.list, which is
     * the single biggest performance win in the sync engine. Sources without
     * DELTA_SYNC fall back to listAll + local diff.
     */
    suspend fun listChanges(token: String?): ChangeSet

    /** Factory for ExoPlayer. Must attach fresh auth on EVERY request. */
    fun dataSourceFactory(): DataSource.Factory

    /**
     * Ranged read used by tag extraction. Reading the first ~1 MB gets the
     * ID3/FLAC header and the embedded cover without pulling the whole file.
     */
    suspend fun readRange(remoteId: String, offset: Long, length: Long): ByteArray

    /** Whole-file read. Small assets only -- artwork, never audio. */
    suspend fun read(remoteId: String): ByteArray

    /**
     * Resolve a folder path below [root], optionally creating missing levels.
     * Returns null when a level is absent and [create] is false.
     *
     * Implementations are expected to cache: this is called once per artist
     * and the same ids are then reused for the write.
     */
    suspend fun resolveFolder(root: String, pathSegments: List<String>, create: Boolean = false): String?

    /**
     * Every child FOLDER of [folderId], by name.
     *
     * For deciding whether an album already has a home under some other
     * spelling. Roam cannot ask "is there a folder like this one" -- it has to
     * see them all and judge, because the difference it is looking past is
     * punctuation and the difference it must not look past is a digit.
     */
    suspend fun listFolders(parentId: String): List<String>

    /**
     * The file in [folderId] called any of [names], whatever kind it is.
     * Earlier names win, and of several with one name, the newest.
     */
    suspend fun findInFolder(folderId: String, names: List<String>): RemoteFile?

    /**
     * Every image in [folderId]. Used to work out the next archive number and
     * to list the covers a folder has held before.
     */
    suspend fun listImages(folderId: String): List<RemoteFile>

    /**
     * Every file -- not folder -- directly in [folderId], whatever it is.
     * For a change that has to see the whole folder: the name a kept original
     * takes must not clash with anything already there.
     */
    suspend fun listFiles(folderId: String): List<RemoteFile>

    /**
     * A copy of [remoteId] beside it as [newName], made by the source itself
     * rather than by downloading and uploading. The original is not touched.
     * How a file is kept before Roam changes what is in it. Returns the copy's id.
     */
    suspend fun copy(remoteId: String, newName: String): String

    /**
     * The whole file, streamed into [into]. For audio, where [read]'s byte
     * array would hold an album's worth of a FLAC in memory at once.
     */
    suspend fun download(remoteId: String, into: File)

    /** Create folders as needed and upload. Returns the new remote id. */
    suspend fun write(root: String, pathSegments: List<String>, fileName: String, file: File): String

    /**
     * Replace the contents of an existing file, keeping its id.
     *
     * Needed because most sources allow two files with the same name in one
     * folder -- uploading a second artist.jpg would leave the folder with two
     * of them and which one wins would be luck.
     */
    suspend fun overwrite(remoteId: String, file: File)

    /**
     * Rename in place, keeping the file and its contents.
     *
     * How artwork is replaced without destroying anything: the old image is
     * renamed out of the way rather than overwritten, so every cover, photo and
     * logo Roam has ever put on the source stays there.
     */
    suspend fun rename(remoteId: String, newName: String)
}

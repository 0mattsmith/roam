package app.roam.data.acquire

/**
 * A search term that is not words: a link to a page yt-dlp can read, or one of
 * the catalogues' own ids (docs/SEARCH.md, "Links and ids").
 *
 * Pure string handling, like [YoutubeLink], because the awkward part is the
 * zoo of URL shapes and that is worth testing on the JVM.
 */
sealed interface ManualQuery {

    /**
     * Whether the term means nothing AS words, so searching the library and
     * the catalogues for it would only cost requests and print "nothing
     * matches https". A bare number is the exception: it could be a Discogs
     * id, and it could be "1989".
     */
    val replacesSearch: Boolean

    /** A page to read: one track, or an album or a playlist of them, on any site yt-dlp knows. */
    data class Link(val url: String) : ManualQuery {
        override val replacesSearch: Boolean get() = true

        /** "SoundCloud", "Bandcamp" -- or the host itself for a site Roam has no name for. */
        val site: String get() = siteName(url)
    }

    /** A MusicBrainz id. [kind] is null for a bare id, which could name any of them. */
    data class MusicBrainzId(val mbid: String, val kind: Kind?) : ManualQuery {
        enum class Kind { RELEASE, RELEASE_GROUP, RECORDING, ARTIST }
        override val replacesSearch: Boolean get() = true
    }

    /** A Discogs id. [kind] is null for a bare number, which could be either a release or a master. */
    data class DiscogsId(val id: String, val kind: Kind?) : ManualQuery {
        enum class Kind { RELEASE, MASTER, ARTIST }
        override val replacesSearch: Boolean get() = kind != null
    }

    companion object {

        private const val UUID = "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}"

        /** release-group before release, which is a prefix of it. */
        private val MUSICBRAINZ_URL =
            Regex("""musicbrainz\.org/(release-group|release|recording|artist)/($UUID)""", RegexOption.IGNORE_CASE)

        /**
         * Every shape Discogs has used: /release/1-Title, /de/release/1, the
         * older /Artist-Title/release/1, /sell/release/1, and the API's
         * plurals.
         */
        private val DISCOGS_URL =
            Regex("""discogs\.com/(?:\S*?/)?(release|master|artist)s?/(\d+)""", RegexOption.IGNORE_CASE)

        private val BARE_UUID = Regex("""^$UUID$""")

        /**
         * Discogs' own shorthand, as its forums and notes write ids: [r123],
         * [m456], [a789] -- or the bare form with an id's worth of digits.
         * Never "m83" or "a1": those are bands, and this would stop them being
         * searched for at all.
         */
        private val DISCOGS_SHORTHAND =
            Regex("""^(?:\[([rma])(\d+)]|([rma])(\d{5,}))$""", RegexOption.IGNORE_CASE)

        /**
         * A number long enough to be worth asking Discogs about. Five digits,
         * so a year -- "1989", "1999", "2112" -- and "21" or "808" are left to
         * be the titles they usually are. A shorter id still works as [r123],
         * or as its link.
         */
        private val BARE_NUMBER = Regex("""^\d{5,10}$""")

        private val WEB_LINK = Regex("""https?://\S+""", RegexOption.IGNORE_CASE)

        /** A link pasted without its scheme: "soundcloud.com/act/track", "youtu.be/id". */
        private val SCHEMELESS = Regex("""^(?:[a-z0-9-]+\.)+[a-z]{2,}/\S+$""", RegexOption.IGNORE_CASE)

        /**
         * What [text] is, or null when it is ordinary words.
         *
         * A catalogue's own address is read as its id rather than as a page:
         * yt-dlp cannot read a Discogs page, and the catalogue can answer
         * exactly.
         */
        fun parse(text: String?): ManualQuery? {
            val term = text?.trim().orEmpty()
            if (term.isEmpty()) return null

            MUSICBRAINZ_URL.find(term)?.let { found ->
                val kind = when (found.groupValues[1].lowercase()) {
                    "release-group" -> MusicBrainzId.Kind.RELEASE_GROUP
                    "recording" -> MusicBrainzId.Kind.RECORDING
                    "artist" -> MusicBrainzId.Kind.ARTIST
                    else -> MusicBrainzId.Kind.RELEASE
                }
                return MusicBrainzId(found.groupValues[2].lowercase(), kind)
            }

            DISCOGS_URL.find(term)?.let { found ->
                return DiscogsId(found.groupValues[2], discogsKind(found.groupValues[1]))
            }

            if (BARE_UUID.matches(term)) return MusicBrainzId(term.lowercase(), kind = null)

            DISCOGS_SHORTHAND.find(term)?.let { found ->
                val (letter, digits) = found.groupValues.drop(1).filter { it.isNotEmpty() }
                return DiscogsId(digits, discogsKind(letter))
            }

            if (BARE_NUMBER.matches(term)) return DiscogsId(term, kind = null)

            return linkIn(term)?.let(::Link)
        }

        /**
         * The first web link in [text], or null. Share text wraps links in
         * words -- "Listen to this https://..." -- and sentence punctuation
         * sticks to their ends.
         */
        fun linkIn(text: String?): String? {
            val term = text?.trim().orEmpty()
            if (term.isEmpty()) return null
            val found = WEB_LINK.find(term)?.value
                ?: term.takeIf { ' ' !in it && SCHEMELESS.matches(it) }?.let { "https://$it" }
                ?: return null
            return found.trimEnd('.', ',', ')', ']', '"', '\'', '!', '?', ';', ':')
        }

        private fun discogsKind(word: String): DiscogsId.Kind = when (word.lowercase()) {
            "master", "m" -> DiscogsId.Kind.MASTER
            "artist", "a" -> DiscogsId.Kind.ARTIST
            else -> DiscogsId.Kind.RELEASE
        }

        private val SITES = listOf(
            "music.youtube.com" to "YouTube Music",
            "youtube.com" to "YouTube",
            "youtu.be" to "YouTube",
            "soundcloud.com" to "SoundCloud",
            "bandcamp.com" to "Bandcamp",
            "archive.org" to "the Internet Archive",
            "mixcloud.com" to "Mixcloud",
            "vimeo.com" to "Vimeo",
            "audius.co" to "Audius",
            "jamendo.com" to "Jamendo",
        )

        /** The site's own name, so a heading reads "From SoundCloud" rather than a host. */
        fun siteName(url: String): String {
            val host = url.substringAfter("://").substringBefore('/').substringBefore('?')
                .substringBefore(':').lowercase()
            SITES.firstOrNull { (domain, _) -> host == domain || host.endsWith(".$domain") }
                ?.let { return it.second }
            return host.removePrefix("www.").removePrefix("m.").ifEmpty { "the link" }
        }
    }
}

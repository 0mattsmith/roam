package app.roam.core.model

/**
 * What music is added to the library as.
 *
 * [ORIGINAL] is the default because it is the only one that loses nothing: a
 * file is kept as it arrived. The other two convert what is not already in that
 * format and leave alone what is. There is no FLAC: nearly everything arrives
 * lossy, and a FLAC of a lossy file is several times the size and no better.
 */
enum class DownloadFormat { ORIGINAL, M4A, MP3 }

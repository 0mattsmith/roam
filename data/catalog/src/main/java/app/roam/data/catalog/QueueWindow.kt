package app.roam.data.catalog

/**
 * The part of a list that becomes the play queue when a song on it is tapped.
 *
 * A queue crosses Binder, so a whole library cannot be one. Taking the first
 * few hundred of the list instead left every song below them unable to start:
 * the tapped one was not in the queue, and the top of the list played in its
 * place. So the window is cut around the song, wherever it is.
 */
data class QueueWindow(val ids: List<Long>, val index: Int) {
    companion object {
        /** Songs kept behind the tapped one, for Previous to have somewhere to go. */
        private const val BEFORE = 100

        /** Null when [id] is not on the list: something else must decide then, never the top of it. */
        fun around(list: List<Long>, id: Long, size: Int): QueueWindow? {
            val at = list.indexOf(id)
            if (at < 0) return null
            val from = (at - minOf(BEFORE, size - 1)).coerceAtLeast(0)
            return QueueWindow(list.subList(from, minOf(list.size, from + size)).toList(), at - from)
        }
    }
}

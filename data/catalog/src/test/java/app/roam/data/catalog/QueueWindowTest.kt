package app.roam.data.catalog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QueueWindowTest {
    private val library = (1L..3324L).toList()

    /** The bug: everything past the five hundredth song played the first one. */
    @Test fun `any song in a big library starts itself`() {
        for (id in library) {
            val window = QueueWindow.around(library, id, 500)
            assertEquals(id, window?.ids?.get(window.index))
            assertTrue((window?.ids?.size ?: 0) <= 500)
        }
    }

    @Test fun `what follows on the list follows in the queue, and there is some behind`() {
        val window = QueueWindow.around(library, 1000L, 500)
        assertEquals(100, window?.index)
        assertEquals((900L..1399L).toList(), window?.ids)
    }

    @Test fun `a short list is the whole queue`() {
        assertEquals(QueueWindow(listOf(1, 2, 3), 2), QueueWindow.around(listOf(1, 2, 3), 3, 500))
    }

    @Test fun `a song that is not on the list is not swapped for one that is`() {
        assertNull(QueueWindow.around(library, 9999L, 500))
    }
}

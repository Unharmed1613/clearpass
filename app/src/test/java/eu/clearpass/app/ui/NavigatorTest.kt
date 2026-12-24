package eu.clearpass.app.ui

import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NavigatorTest {
    private val folder = UUID.randomUUID()
    private val entry = UUID.randomUUID()
    private val navigator = Navigator()

    @Test fun backReturnsToFolderAndEndsAtRoot() {
        assertEquals(Screen.Folder(null), navigator.current)
        navigator.open(Screen.Folder(folder))
        navigator.open(Screen.Entry(entry))
        assertTrue(navigator.back())
        assertEquals(Screen.Folder(folder), navigator.current)
        assertTrue(navigator.back())
        assertFalse(navigator.back())
        assertEquals(Screen.Folder(null), navigator.current)
    }

    @Test fun vanishedEntryIsLeft() {
        navigator.open(Screen.Folder(folder))
        navigator.open(Screen.Entry(entry))
        navigator.open(Screen.History(entry))
        navigator.keepOnly { it != Screen.Entry(entry) && it != Screen.History(entry) }
        assertEquals(Screen.Folder(folder), navigator.current)
        navigator.keepOnly { false }
        assertEquals(Screen.Folder(null), navigator.current)
    }

    @Test fun doubleTapOpensOnce() {
        repeat(2) { navigator.open(Screen.Entry(entry)) }
        navigator.back()
        assertEquals(Screen.Folder(null), navigator.current)
    }

    @Test fun resetStartsOver() {
        navigator.open(Screen.Settings)
        navigator.reset()
        assertFalse(navigator.back())
    }
}

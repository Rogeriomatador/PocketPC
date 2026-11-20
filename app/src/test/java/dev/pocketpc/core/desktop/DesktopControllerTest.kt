package dev.pocketpc.core.desktop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DesktopControllerTest {
    @Test
    fun openingSameAppRestoresExistingWindowInsteadOfDuplicating() {
        val controller = DesktopController()

        controller.open(DesktopApp.FILES)
        val id = controller.windows.single().id
        controller.minimize(id)
        assertTrue(controller.windows.single().minimized)

        controller.open(DesktopApp.FILES)

        assertEquals(1, controller.windows.size)
        assertFalse(controller.windows.single().minimized)
        assertEquals(id, controller.windows.single().id)
    }

    @Test
    fun focusRaisesWindowAbovePreviouslyFocusedWindow() {
        val controller = DesktopController()

        controller.open(DesktopApp.FILES)
        controller.open(DesktopApp.TERMINAL)
        val files = controller.windows.first { it.app == DesktopApp.FILES }
        val terminalBefore = controller.windows.first { it.app == DesktopApp.TERMINAL }

        controller.focus(files.id)

        val filesAfter = controller.windows.first { it.app == DesktopApp.FILES }
        assertTrue(filesAfter.zIndex > terminalBefore.zIndex)
    }

    @Test
    fun maximizeAlsoRestoresMinimizedWindow() {
        val controller = DesktopController()
        controller.open(DesktopApp.PERFORMANCE)
        val id = controller.windows.single().id
        controller.minimize(id)

        controller.toggleMaximize(id)

        val window = controller.windows.single()
        assertTrue(window.maximized)
        assertFalse(window.minimized)
    }

    @Test
    fun closeRemovesWindow() {
        val controller = DesktopController()
        controller.open(DesktopApp.SYSTEM)
        val id = controller.windows.single().id

        controller.close(id)

        assertTrue(controller.windows.isEmpty())
    }

    @Test
    fun pinnedAppsCanBeToggled() {
        val controller = DesktopController()

        assertTrue(DesktopApp.BROWSER in controller.pinnedApps)
        controller.togglePin(DesktopApp.BROWSER)
        assertFalse(DesktopApp.BROWSER in controller.pinnedApps)
        controller.togglePin(DesktopApp.BROWSER)
        assertTrue(DesktopApp.BROWSER in controller.pinnedApps)
    }

    @Test
    fun minimizeAllKeepsWindowsButHidesThem() {
        val controller = DesktopController()
        controller.open(DesktopApp.BROWSER)
        controller.open(DesktopApp.TERMINAL)

        controller.minimizeAll()

        assertEquals(2, controller.windows.size)
        assertTrue(controller.windows.all { it.minimized })
    }

    @Test
    fun closeActiveClosesHighestZWindow() {
        val controller = DesktopController()
        controller.open(DesktopApp.FILES)
        controller.open(DesktopApp.BROWSER)

        assertEquals(DesktopApp.BROWSER, controller.activeWindow?.app)

        controller.closeActive()

        assertEquals(1, controller.windows.size)
        assertEquals(DesktopApp.FILES, controller.windows.single().app)
    }

    @Test
    fun snapActiveLeftAndRightMovesActiveWindowBetweenHalves() {
        val controller = DesktopController()
        controller.open(DesktopApp.BROWSER)

        controller.snapActiveLeft()
        assertEquals(WindowSnap.LEFT, controller.windows.single().snap)
        assertFalse(controller.windows.single().maximized)

        controller.snapActiveRight()
        assertEquals(WindowSnap.RIGHT, controller.windows.single().snap)
        assertFalse(controller.windows.single().maximized)
    }

    @Test
    fun maximizeClearsWindowSnap() {
        val controller = DesktopController()
        controller.open(DesktopApp.FILES)
        val id = controller.windows.single().id
        controller.snapActiveLeft()

        controller.toggleMaximize(id)

        val window = controller.windows.single()
        assertTrue(window.maximized)
        assertEquals(WindowSnap.NONE, window.snap)
    }

    @Test
    fun restoreSnapReturnsWindowToFreeform() {
        val controller = DesktopController()
        controller.open(DesktopApp.TERMINAL)
        val id = controller.windows.single().id
        controller.snapActiveRight()

        controller.restoreSnap(id)

        val window = controller.windows.single()
        assertEquals(WindowSnap.NONE, window.snap)
        assertFalse(window.maximized)
        assertFalse(window.minimized)
    }

    @Test
    fun pinChangesInvokePersistenceCallbackInCurrentOrder() {
        var saved = emptyList<DesktopApp>()
        val controller = DesktopController(
            initialPinnedApps = listOf(
                DesktopApp.FILES,
                DesktopApp.BROWSER,
            ),
            onPinnedAppsChanged = { saved = it },
        )

        controller.togglePin(DesktopApp.FILES)
        assertEquals(listOf(DesktopApp.BROWSER), saved)

        controller.togglePin(DesktopApp.TERMINAL)
        assertEquals(
            listOf(DesktopApp.BROWSER, DesktopApp.TERMINAL),
            saved,
        )
    }

    @Test
    fun eachDocumentOpensInItsOwnWindowAndReopeningFocusesIt() {
        val controller = DesktopController()
        val a = DesktopDocument(uri = "content://a", name = "a.txt")
        val b = DesktopDocument(uri = "content://b", name = "b.txt")

        controller.openDocument(DesktopApp.NOTEPAD, a)
        controller.openDocument(DesktopApp.NOTEPAD, b)
        assertEquals(2, controller.windows.size)
        assertEquals("a.txt — Bloco de Notas", controller.windows.first().title)

        val first = controller.windows.first { it.document == a }
        controller.minimize(first.id)
        controller.openDocument(DesktopApp.NOTEPAD, a)

        assertEquals(2, controller.windows.size)
        val reopened = controller.windows.first { it.id == first.id }
        assertFalse(reopened.minimized)
        assertEquals(reopened.id, controller.activeWindow?.id)
    }

    @Test
    fun replacingADocumentRetitlesTheWindow() {
        val controller = DesktopController()
        controller.openNewWindow(DesktopApp.NOTEPAD)
        val id = controller.windows.single().id
        assertEquals(null, controller.windows.single().document)

        controller.replaceDocument(
            id,
            DesktopDocument(uri = "content://n", name = "nota.md"),
        )

        assertEquals("nota.md — Bloco de Notas", controller.windows.single().title)
        assertTrue(DesktopApp.NOTEPAD.isDocumentApp)
        assertFalse(DesktopApp.FILES.isDocumentApp)
    }

    @Test
    fun taskbarActivationCyclesThroughTheWindowsOfOneApp() {
        val controller = DesktopController()
        controller.openDocument(DesktopApp.PHOTOS, DesktopDocument("content://1", "1.png"))
        controller.openDocument(DesktopApp.PHOTOS, DesktopDocument("content://2", "2.png"))
        val second = controller.activeWindow!!

        controller.activateApp(DesktopApp.PHOTOS)
        val afterFirstClick = controller.activeWindow!!
        assertTrue(afterFirstClick.id != second.id)

        controller.activateApp(DesktopApp.PHOTOS)
        assertEquals(second.id, controller.activeWindow?.id)

        controller.activateApp(DesktopApp.TERMINAL)
        assertEquals(DesktopApp.TERMINAL, controller.activeWindow?.app)
    }
}

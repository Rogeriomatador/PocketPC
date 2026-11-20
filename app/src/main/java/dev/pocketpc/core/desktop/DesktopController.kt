package dev.pocketpc.core.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

class DesktopController(
    initialPinnedApps: List<DesktopApp> = defaultDesktopPins(),
    private val onPinnedAppsChanged: ((List<DesktopApp>) -> Unit)? = null,
) {
    val windows = mutableStateListOf<DesktopWindow>()
    val pinnedApps = mutableStateListOf<DesktopApp>().apply {
        addAll(initialPinnedApps.distinct())
    }

    var startMenuOpen by mutableStateOf(false)
        private set
    var contextMenuOpen by mutableStateOf(false)
        private set
    var contextMenuTarget by mutableStateOf<DesktopApp?>(null)
        private set

    private var nextZ = 1
    private var nextWindowId = 1L

    val activeWindow: DesktopWindow?
        get() = windows
            .filterNot { it.minimized }
            .maxByOrNull { it.zIndex }

    fun toggleStartMenu() {
        startMenuOpen = !startMenuOpen
        if (startMenuOpen) closeContextMenu()
    }

    fun closeStartMenu() {
        startMenuOpen = false
    }

    fun openContextMenu(app: DesktopApp? = null) {
        contextMenuTarget = app
        contextMenuOpen = true
        startMenuOpen = false
    }

    fun closeContextMenu() {
        contextMenuOpen = false
        contextMenuTarget = null
    }

    fun open(app: DesktopApp) {
        val existing = windows.indexOfFirst { it.app == app }
        if (existing >= 0) {
            val current = windows[existing]
            windows[existing] = current.copy(minimized = false, zIndex = allocateZ())
        } else {
            windows += DesktopWindow(
                id = "${app.name.lowercase()}-${nextWindowId++}",
                title = app.label,
                app = app,
                zIndex = allocateZ(),
            )
        }
        closeStartMenu()
        closeContextMenu()
    }

    /**
     * Opens [document] in a window of [app]. Like a desktop OS, every file
     * gets its own window; reopening an already open file focuses it.
     */
    fun openDocument(app: DesktopApp, document: DesktopDocument) {
        val existing =
            windows.indexOfFirst {
                it.app == app && it.document?.uri == document.uri
            }
        if (existing >= 0) {
            val current = windows[existing]
            windows[existing] =
                current.copy(minimized = false, zIndex = allocateZ())
        } else {
            windows += DesktopWindow(
                id = "${app.name.lowercase()}-${nextWindowId++}",
                title = documentWindowTitle(app, document),
                app = app,
                zIndex = allocateZ(),
                document = document,
            )
        }
        closeStartMenu()
        closeContextMenu()
    }

    /** Opens an additional, empty window of a document program. */
    fun openNewWindow(app: DesktopApp) {
        windows += DesktopWindow(
            id = "${app.name.lowercase()}-${nextWindowId++}",
            title = app.label,
            app = app,
            zIndex = allocateZ(),
        )
        closeStartMenu()
        closeContextMenu()
    }

    /** Replaces the file shown in an existing window (Open / Save as). */
    fun replaceDocument(id: String, document: DesktopDocument) {
        mutate(id) {
            it.copy(
                document = document,
                title = documentWindowTitle(it.app, document),
            )
        }
    }

    fun setTitle(id: String, title: String) {
        mutate(id) { if (it.title == title) it else it.copy(title = title) }
    }

    /**
     * Taskbar click: opens the app when it has no window, restores its most
     * recent window, or cycles through its windows when one is already active.
     */
    fun activateApp(app: DesktopApp) {
        val appWindows = windows.filter { it.app == app }
        if (appWindows.isEmpty()) {
            open(app)
            return
        }
        val active = activeWindow
        val target =
            if (active != null && active.app == app && appWindows.size > 1) {
                val ordered = appWindows.sortedBy { it.zIndex }
                ordered.first { it.id != active.id }
            } else {
                appWindows.maxBy { it.zIndex }
            }
        restore(target.id)
        closeStartMenu()
        closeContextMenu()
    }

    fun restore(id: String) {
        mutate(id) { it.copy(minimized = false, zIndex = allocateZ()) }
    }

    fun focus(id: String) {
        mutate(id) { it.copy(zIndex = allocateZ()) }
    }

    fun close(id: String) {
        windows.removeAll { it.id == id }
    }

    fun closeActive() {
        activeWindow?.let { close(it.id) }
    }

    fun minimize(id: String) {
        mutate(id) { it.copy(minimized = true) }
    }

    fun minimizeAll() {
        windows.indices.forEach { index ->
            windows[index] = windows[index].copy(minimized = true)
        }
        closeStartMenu()
        closeContextMenu()
    }

    fun cycleWindows() {
        val candidates = windows.filterNot { it.minimized }
        if (candidates.isEmpty()) {
            windows.maxByOrNull { it.zIndex }?.let { restore(it.id) }
            return
        }
        val active = activeWindow ?: return
        val ordered = candidates.sortedBy { it.zIndex }
        val index = ordered.indexOfFirst { it.id == active.id }
        val next = ordered[(index + 1).mod(ordered.size)]
        focus(next.id)
    }

    fun toggleMaximize(id: String) {
        mutate(id) { window ->
            window.copy(
                maximized = !window.maximized,
                minimized = false,
                snap = WindowSnap.NONE,
                zIndex = allocateZ(),
            )
        }
    }

    fun snapActiveLeft() {
        activeWindow?.let { snapLeft(it.id) }
    }

    fun snapActiveRight() {
        activeWindow?.let { snapRight(it.id) }
    }

    fun snapLeft(id: String) {
        snap(id, WindowSnap.LEFT)
    }

    fun snapRight(id: String) {
        snap(id, WindowSnap.RIGHT)
    }

    fun restoreActiveSnap() {
        activeWindow?.let { window -> restoreSnap(window.id) }
    }

    fun restoreSnap(id: String) {
        mutate(id) {
            it.copy(
                snap = WindowSnap.NONE,
                maximized = false,
                minimized = false,
                zIndex = allocateZ(),
            )
        }
    }

    private fun snap(id: String, snap: WindowSnap) {
        mutate(id) {
            it.copy(
                snap = snap,
                maximized = false,
                minimized = false,
                zIndex = allocateZ(),
            )
        }
    }

    fun togglePin(app: DesktopApp) {
        if (app in pinnedApps) {
            pinnedApps.remove(app)
        } else {
            pinnedApps.add(app)
        }
        onPinnedAppsChanged?.invoke(pinnedApps.toList())
    }

    private fun mutate(id: String, transform: (DesktopWindow) -> DesktopWindow) {
        val index = windows.indexOfFirst { it.id == id }
        if (index >= 0) windows[index] = transform(windows[index])
    }

    private fun allocateZ(): Int = nextZ++
}

fun documentWindowTitle(app: DesktopApp, document: DesktopDocument): String =
    "${document.name} — ${app.label}"

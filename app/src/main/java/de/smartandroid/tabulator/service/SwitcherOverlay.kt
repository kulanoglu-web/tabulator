package de.smartandroid.tabulator.service

import android.graphics.PixelFormat
import android.view.Gravity
import android.view.KeyEvent
import android.widget.FrameLayout
import android.view.WindowManager
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import de.smartandroid.tabulator.TabulatorApp
import de.smartandroid.tabulator.apps.AppCategory
import de.smartandroid.tabulator.ui.SwitcherEntry
import de.smartandroid.tabulator.ui.SwitcherScreen

/**
 * Der App-Wechsler als Vollbild-Overlay über der aktuellen App.
 * TYPE_ACCESSIBILITY_OVERLAY braucht keine "Über anderen Apps einblenden"-Berechtigung
 * (die auf vielen TVs gar nicht erteilt werden kann).
 */
class SwitcherOverlay(private val service: TabulatorAccessibilityService) {

    private val wm = service.getSystemService(WindowManager::class.java)
    private var view: FrameLayout? = null
    private var owner: OverlayOwner? = null

    val isShowing: Boolean get() = view != null

    fun show() {
        if (isShowing) return
        val app = TabulatorApp.instance
        val owner = OverlayOwner().also { it.start() }
        val current = service.currentPackage

        // Zurück schließt den Wechsler immer – auch wenn in Compose (noch) nichts fokussiert ist
        val root = object : FrameLayout(service) {
            override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                if (event.keyCode == KeyEvent.KEYCODE_BACK || event.keyCode == KeyEvent.KEYCODE_ESCAPE) {
                    if (event.action == KeyEvent.ACTION_UP) hide()
                    return true
                }
                return super.dispatchKeyEvent(event)
            }
        }
        root.setViewTreeLifecycleOwner(owner)
        root.setViewTreeSavedStateRegistryOwner(owner)

        val compose = ComposeView(service).apply {
            setContent {
                SwitcherScreen(
                    loadEntries = { loadEntries(current) },
                    adbConnected = app.adb.isConnected,
                    onOpen = { pkg -> hide(); app.controller.switchTo(pkg) },
                    onClose = { pkg -> service.closeApp(pkg) },
                    onDismiss = ::hide,
                )
            }
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_DIM_BEHIND,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.CENTER
            dimAmount = 0.7f
        }

        root.addView(compose)
        wm.addView(root, params)
        view = root
        this.owner = owner
    }

    fun hide() {
        view?.let { runCatching { wm.removeView(it) } }
        owner?.stop()
        view = null
        owner = null
    }

    /**
     * Mit ADB: nur wirklich laufende Apps, sortiert nach "zuletzt benutzt".
     * Ohne ADB: die zuletzt benutzten Apps (ob sie noch laufen, ist dann nicht feststellbar).
     */
    private suspend fun loadEntries(current: String?): List<SwitcherEntry> {
        val app = TabulatorApp.instance
        val running = app.controller.runningPackages()
        val launcher = app.apps.defaultLauncher()
        val ordered = buildList {
            // Aktuelle App zuerst, damit man sie direkt schließen kann
            current?.let(::add)
            addAll(app.recents.ordered())
        }.distinct()

        return ordered
            .asSequence()
            .filter { it != service.packageName && it != launcher }
            .filter { app.apps.hasLaunchIntent(it) }
            .filter { running == null || it in running }
            .take(MAX_ENTRIES)
            .map { pkg ->
                val category = app.apps.category(pkg)
                SwitcherEntry(
                    packageName = pkg,
                    label = app.apps.label(pkg),
                    icon = app.apps.icon(pkg),
                    isRunning = running?.contains(pkg),
                    canClose = category != AppCategory.CRITICAL,
                    isCurrent = pkg == current,
                )
            }
            .toList()
    }

    /** Minimaler Lifecycle, damit Compose außerhalb einer Activity laufen kann. */
    private class OverlayOwner : LifecycleOwner, SavedStateRegistryOwner {
        private val registry = LifecycleRegistry(this)
        private val savedState = SavedStateRegistryController.create(this)

        override val lifecycle: Lifecycle get() = registry
        override val savedStateRegistry: SavedStateRegistry get() = savedState.savedStateRegistry

        fun start() {
            savedState.performAttach()
            savedState.performRestore(null)
            registry.currentState = Lifecycle.State.RESUMED
        }

        fun stop() {
            registry.currentState = Lifecycle.State.DESTROYED
        }
    }

    private companion object {
        const val MAX_ENTRIES = 12
    }
}

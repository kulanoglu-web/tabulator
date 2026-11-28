package de.smartandroid.tabulator.service

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import android.widget.Toast
import de.smartandroid.tabulator.TabulatorApp
import de.smartandroid.tabulator.apps.CloseResult
import de.smartandroid.tabulator.keys.KeyAction
import de.smartandroid.tabulator.keys.KeyEventProcessor
import de.smartandroid.tabulator.ui.MainActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Läuft dauerhaft, sobald die Bedienungshilfe aktiv ist (startet auch nach dem Booten
 * automatisch). Aufgaben:
 *  - Tasten abfangen und neu belegen
 *  - aktuelle Vordergrund-App + "zuletzt benutzt" verfolgen
 *  - App-Wechsler als Overlay anzeigen
 *  - ADB-Verbindung nach dem Booten wiederherstellen
 *  - Kopplungscode von "Kabelloses Debugging" automatisch übernehmen
 */
class TabulatorAccessibilityService : AccessibilityService() {

    private val scope = MainScope()
    private val app get() = TabulatorApp.instance

    private lateinit var processor: KeyEventProcessor
    private lateinit var switcher: SwitcherOverlay
    private lateinit var pairingAssistant: PairingAssistant

    /** Paket der App, die gerade im Vordergrund ist. */
    var currentPackage: String? = null
        private set

    override fun onServiceConnected() {
        super.onServiceConnected()
        switcher = SwitcherOverlay(this)
        pairingAssistant = PairingAssistant(this, app.adb, scope)
        processor = KeyEventProcessor(
            scope = scope,
            store = app.keyMap,
            execute = ::execute,
            reinject = ::reinjectKey,
            bypass = { switcher.isShowing || currentPackage == packageName },
        )
        instance = this
        _running.value = true

        // Nach dem Booten: eigene ADB-Verbindung wieder aufbauen. Klappt das bei einem
        // bereits eingerichteten Gerät nicht, verständlich Bescheid geben.
        scope.launch {
            val ok = runCatching { withContext(Dispatchers.IO) { app.adb.connectWithRetry() } }
                .onFailure { android.util.Log.e("Tabulator", "ADB-Reconnect fehlgeschlagen", it) }
                .getOrDefault(false)
            if (!ok && app.adb.wasEverConnected) {
                toast("Tabulator: Apps können gerade nicht vollständig geschlossen werden. Öffne Tabulator → Einrichtung → „Verbinden“.")
            }
        }
    }

    override fun onKeyEvent(event: KeyEvent): Boolean =
        if (::processor.isInitialized) processor.onKeyEvent(event) else false

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        val pkg = event.packageName?.toString() ?: return

        if (pairingAssistant.isArmed) pairingAssistant.onEvent(pkg, rootInActiveWindow)

        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        if (pkg == "com.android.systemui") return
        if (pkg == packageName && switcher.isShowing) return
        // Anderes Fenster kam nach vorne (z. B. Home-Taste) → Wechsler schließen
        if (switcher.isShowing) switcher.hide()
        currentPackage = pkg
        if (pkg != packageName && app.apps.hasLaunchIntent(pkg)) app.recents.touch(pkg)
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        instance = null
        _running.value = false
        if (::switcher.isInitialized) switcher.hide()
        scope.cancel()
        super.onDestroy()
    }

    // ---- Aktionen -----------------------------------------------------------------

    fun execute(action: KeyAction) {
        when (action) {
            KeyAction.OpenSwitcher -> switcher.show()
            KeyAction.PreviousApp -> app.recents.previous(currentPackage)?.let { app.controller.switchTo(it) }
            KeyAction.CloseCurrent -> currentPackage?.let { closeApp(it) }
            KeyAction.Back -> performGlobalAction(GLOBAL_ACTION_BACK)
            KeyAction.Home -> performGlobalAction(GLOBAL_ACTION_HOME)
            KeyAction.Recents -> performGlobalAction(GLOBAL_ACTION_RECENTS)
            KeyAction.Notifications -> performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
            KeyAction.OpenSettings -> startActivity(
                Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            KeyAction.DoNothing -> Unit
            is KeyAction.LaunchApp -> if (!app.controller.switchTo(action.pkg)) toast("App nicht gefunden")
        }
    }

    /** Schließt eine App; ist sie im Vordergrund, geht es vorher zum Startbildschirm. */
    fun closeApp(pkg: String) {
        scope.launch {
            if (pkg == currentPackage) {
                performGlobalAction(GLOBAL_ACTION_HOME)
                delay(400)
            }
            val label = app.apps.label(pkg)
            when (val r = app.controller.close(pkg)) {
                is CloseResult.Closed ->
                    toast(if (r.keptClosed) "$label geschlossen (bleibt geschlossen)" else "$label beendet")
                CloseResult.SoftClosed -> toast("$label im Hintergrund beendet – ohne ADB kann sie neu starten")
                CloseResult.Protected -> toast("$label ist eine geschützte Systemkomponente")
                is CloseResult.Failed -> toast("Schließen fehlgeschlagen: ${r.reason}")
            }
        }
    }

    private fun reinjectKey(keyCode: Int): Boolean {
        if (app.adb.isConnected) {
            scope.launch(Dispatchers.IO) { app.adb.exec("input keyevent $keyCode") }
            return true
        }
        // Ohne ADB lassen sich nur einige Tasten über globale Aktionen nachbilden
        val global = when (keyCode) {
            KeyEvent.KEYCODE_BACK -> GLOBAL_ACTION_BACK
            KeyEvent.KEYCODE_HOME -> GLOBAL_ACTION_HOME
            KeyEvent.KEYCODE_APP_SWITCH -> GLOBAL_ACTION_RECENTS
            else -> return false
        }
        performGlobalAction(global)
        return false // nicht als "nachgesendet" markieren – es kommt kein KeyEvent zurück
    }

    fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()

    // ---- Schnittstelle für die Einstellungs-Activity --------------------------------

    fun startLearning(callback: (Int) -> Unit) = processor.startLearning(callback)
    fun cancelLearning() = processor.cancelLearning()
    fun armPairingAssistant() = pairingAssistant.arm()
    fun showSwitcher() = switcher.show()

    companion object {
        @Volatile var instance: TabulatorAccessibilityService? = null
            private set

        private val _running = MutableStateFlow(false)
        val running: StateFlow<Boolean> = _running.asStateFlow()
    }
}

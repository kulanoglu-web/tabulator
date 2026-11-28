package de.smartandroid.tabulator.keys

import android.view.KeyEvent

enum class PressType(val label: String) {
    SHORT("Kurz drücken"),
    LONG("Lang drücken"),
    DOUBLE("Doppelt drücken"),
}

/** Was eine Taste auslöst. Wird als String gespeichert ([encode]/[decode]). */
sealed class KeyAction(val id: String, val label: String) {
    data object OpenSwitcher : KeyAction("switcher", "App-Wechsler öffnen")
    data object PreviousApp : KeyAction("previous", "Zur vorherigen App")
    data object CloseCurrent : KeyAction("close_current", "Aktuelle App schließen")
    data object Back : KeyAction("back", "Zurück")
    data object Home : KeyAction("home", "Startbildschirm")
    data object Recents : KeyAction("recents", "System-Übersicht (Recents)")
    data object Notifications : KeyAction("notifications", "Benachrichtigungen")
    data object OpenSettings : KeyAction("tabulator", "Tabulator-Einstellungen")
    data object DoNothing : KeyAction("none", "Nichts (Taste sperren)")
    data class LaunchApp(val pkg: String) : KeyAction("launch:$pkg", "App starten")

    fun encode(): String = id

    companion object {
        // lazy: verhindert null-Einträge durch die Initialisierungsreihenfolge von sealed class + object
        val simple: List<KeyAction> by lazy {
            listOf(OpenSwitcher, PreviousApp, CloseCurrent, Back, Home, Recents, Notifications, OpenSettings, DoNothing)
        }

        fun decode(s: String): KeyAction? =
            if (s.startsWith("launch:")) LaunchApp(s.removePrefix("launch:"))
            else simple.firstOrNull { it.id == s }
    }
}

data class KeyBinding(val keyCode: Int, val press: PressType, val action: KeyAction)

/** "KEYCODE_DPAD_CENTER" → "DPAD CENTER" */
fun keyName(keyCode: Int): String =
    KeyEvent.keyCodeToString(keyCode).removePrefix("KEYCODE_").replace('_', ' ')

package de.smartandroid.tabulator.service

import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import de.smartandroid.tabulator.adb.AdbManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Koppelt "Kabelloses Debugging" ohne Abtippen: Solange der Assistent scharf ist und
 * in den Einstellungen der Dialog "Mit Kopplungscode koppeln" offen ist, liest er
 * Code sowie IP:Port vom Bildschirm und koppelt im Hintergrund. Der Dialog bleibt
 * dabei offen – das ist wichtig, denn beim Schließen verfällt der Code.
 *
 * Gerade auf dem TV ist das nötig: dort kann man nicht wie am Handy den Code in eine
 * Benachrichtigung tippen, während der Dialog offen bleibt.
 */
class PairingAssistant(
    private val service: TabulatorAccessibilityService,
    private val adb: AdbManager,
    private val scope: CoroutineScope,
) {
    private var armedUntil = 0L
    private var busy = false

    val isArmed: Boolean get() = SystemClock.uptimeMillis() < armedUntil

    /** Für 3 Minuten scharf schalten. */
    fun arm() {
        armedUntil = SystemClock.uptimeMillis() + 3 * 60_000L
        service.toast("Öffne jetzt: Entwickleroptionen → Kabelloses Debugging → Mit Kopplungscode koppeln")
    }

    fun onEvent(pkg: String, root: AccessibilityNodeInfo?) {
        if (busy || root == null || pkg !in SETTINGS_PACKAGES) return

        val texts = mutableListOf<String>()
        collectTexts(root, texts, depth = 0)

        val code = texts.firstOrNull { CODE.matches(it.trim()) }?.trim() ?: return
        val endpoint = texts.firstNotNullOfOrNull { ENDPOINT.find(it) }
        val host = endpoint?.groupValues?.get(1)
        val port = endpoint?.groupValues?.get(2)?.toIntOrNull()

        busy = true
        scope.launch {
            // Ohne gelesenen Port sucht AdbManager selbst per mDNS
            val result = adb.pair(code, port, host)
            busy = false
            if (result.isSuccess) {
                armedUntil = 0
                service.toast("Gekoppelt – Tabulator ist jetzt mit ADB verbunden")
            } else {
                service.toast("Kopplung fehlgeschlagen: ${result.exceptionOrNull()?.message}")
            }
        }
    }

    private fun collectTexts(node: AccessibilityNodeInfo, out: MutableList<String>, depth: Int) {
        if (depth > 25) return
        node.text?.toString()?.takeIf { it.isNotBlank() }?.let(out::add)
        for (i in 0 until node.childCount) {
            node.getChild(i)?.let { collectTexts(it, out, depth + 1) }
        }
    }

    private companion object {
        val SETTINGS_PACKAGES = setOf("com.android.settings", "com.android.tv.settings")
        val CODE = Regex("^\\d{6}$")
        val ENDPOINT = Regex("(\\d{1,3}(?:\\.\\d{1,3}){3}):(\\d{2,5})")
    }
}

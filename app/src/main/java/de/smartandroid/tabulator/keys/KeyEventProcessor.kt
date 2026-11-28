package de.smartandroid.tabulator.keys

import android.os.SystemClock
import android.view.KeyEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Entscheidet für jeden Tastendruck: durchlassen (System-Standard) oder selbst behandeln.
 * Läuft auf dem Main-Thread (AccessibilityService.onKeyEvent).
 *
 * Kurz / lang / doppelt:
 *  - Hat eine Taste nur eine Kurz-Belegung, wird beim Loslassen ausgelöst.
 *  - Hat sie eine Lang-Belegung, startet beim Drücken ein Timer.
 *  - Hat sie eine Doppel-Belegung, wartet ein kurzer Tipp auf einen zweiten.
 *  - Ist für die tatsächlich erkannte Drückart nichts belegt, wird die Taste über ADB
 *    nachgesendet ([reinject]), damit ihre normale Funktion erhalten bleibt.
 */
class KeyEventProcessor(
    private val scope: CoroutineScope,
    private val store: KeyMapStore,
    private val execute: (KeyAction) -> Unit,
    /** Taste nachsenden. Gibt false zurück, wenn das nicht möglich ist (kein ADB). */
    private val reinject: (keyCode: Int) -> Boolean,
    /** true = alles durchlassen (Wechsler offen oder eigene Einstellungen im Vordergrund). */
    private val bypass: () -> Boolean,
) {
    private class KeyState {
        var longJob: Job? = null
        var longFired = false
        var waitingForSecondTap = false
        var doubleJob: Job? = null
    }

    private val states = HashMap<Int, KeyState>()

    /** Von uns nachgesendete Tasten: keyCode → bis wann sie durchgelassen werden. */
    private val injected = HashMap<Int, Long>()

    private var learnCallback: ((Int) -> Unit)? = null
    private var learnSawDown = false

    /** Lernmodus: die nächste gedrückte Taste wird gemeldet statt ausgeführt. */
    fun startLearning(callback: (Int) -> Unit) {
        learnCallback = callback
        learnSawDown = false
    }

    fun cancelLearning() {
        learnCallback = null
    }

    val isLearning: Boolean get() = learnCallback != null

    fun onKeyEvent(event: KeyEvent): Boolean {
        val code = event.keyCode

        learnCallback?.let { cb ->
            if (event.action == KeyEvent.ACTION_DOWN) learnSawDown = true
            else if (event.action == KeyEvent.ACTION_UP && learnSawDown) {
                learnCallback = null
                cb(code)
            }
            return true
        }

        injected[code]?.let { until ->
            if (SystemClock.uptimeMillis() < until) {
                if (event.action == KeyEvent.ACTION_UP) injected.remove(code)
                return false
            }
            injected.remove(code)
        }

        if (bypass() || !store.hasAny(code)) return false

        val short = store.get(code, PressType.SHORT)
        val long = store.get(code, PressType.LONG)
        val double = store.get(code, PressType.DOUBLE)
        val st = states.getOrPut(code) { KeyState() }

        when (event.action) {
            KeyEvent.ACTION_DOWN -> {
                if (event.repeatCount > 0) return true // Wiederholungen schlucken, Lang-Druck läuft per Timer
                st.longFired = false
                st.longJob?.cancel()
                if (long != null) {
                    st.longJob = scope.launch {
                        delay(LONG_PRESS_MS)
                        st.longFired = true
                        st.waitingForSecondTap = false
                        st.doubleJob?.cancel()
                        execute(long)
                    }
                }
            }

            KeyEvent.ACTION_UP -> {
                st.longJob?.cancel()
                if (st.longFired) return true
                if (double != null) {
                    if (st.waitingForSecondTap) {
                        st.waitingForSecondTap = false
                        st.doubleJob?.cancel()
                        execute(double)
                    } else {
                        st.waitingForSecondTap = true
                        st.doubleJob = scope.launch {
                            delay(DOUBLE_TAP_MS)
                            st.waitingForSecondTap = false
                            resolveShort(code, short)
                        }
                    }
                } else {
                    resolveShort(code, short)
                }
            }
        }
        return true
    }

    private fun resolveShort(code: Int, short: KeyAction?) {
        if (short != null) {
            execute(short)
            return
        }
        // Kurz-Druck ist nicht belegt → normale Funktion der Taste erhalten
        injected[code] = SystemClock.uptimeMillis() + INJECT_WINDOW_MS
        if (!reinject(code)) injected.remove(code)
    }

    private companion object {
        const val LONG_PRESS_MS = 550L
        const val DOUBLE_TAP_MS = 300L
        const val INJECT_WINDOW_MS = 1_500L
    }
}

package de.smartandroid.tabulator.adb

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.util.Log
import de.smartandroid.tabulator.service.TabulatorAccessibilityService
import io.github.muntashirakon.adb.AdbPairingRequiredException
import io.github.muntashirakon.adb.android.AdbMdns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.net.InetAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * Eigene ADB-Verbindung der App zum eigenen Gerät.
 *
 * Reihenfolge beim Verbinden:
 *  1. Klassisches "ADB über Netzwerk" auf 127.0.0.1:5555 (viele TVs, Fire TV).
 *     Beim ersten Mal erscheint der Systemdialog "USB-Debugging zulassen?" –
 *     mit der Fernbedienung "Immer zulassen" + OK wählen.
 *  2. "Kabelloses Debugging" (Android 11+), Port per mDNS gefunden. Erfordert
 *     einmalige Kopplung mit Code (siehe [pair]).
 *
 * Nach erfolgreicher Verbindung erteilt sich die App selbst die Rechte, die sie
 * dauerhaft braucht (siehe [grantSelfPermissions]). Mit WRITE_SECURE_SETTINGS kann
 * sie nach einem Neustart "Kabelloses Debugging" selbst wieder einschalten.
 */
class AdbManager(private val context: Context) {

    enum class Status { DISCONNECTED, CONNECTING, CONNECTED, PAIRING_REQUIRED, FAILED }

    data class State(val status: Status, val message: String? = null)

    private val _state = MutableStateFlow(State(Status.DISCONNECTED))
    val state: StateFlow<State> = _state.asStateFlow()

    private val mutex = Mutex()
    private val prefs = context.getSharedPreferences("adb", Context.MODE_PRIVATE)

    /** War schon einmal verbunden → nach Neustart soll die Verbindung wiederkommen. */
    val wasEverConnected: Boolean get() = prefs.getBoolean("was_connected", false)
    private val manager by lazy { TabulatorAdbConnectionManager.get(context) }

    val isConnected: Boolean
        get() = runCatching { manager.isConnected }.getOrDefault(false)

    /** Ein Verbindungsversuch über alle Wege. */
    suspend fun connect(): Boolean = withContext(Dispatchers.IO) {
        mutex.withLock { doConnect() }
    }

    /**
     * Für den Start nach dem Booten / nach WLAN-Verlust: mehrere Versuche mit
     * wachsendem Abstand. Schaltet "Kabelloses Debugging" selbst ein, falls erlaubt.
     */
    suspend fun connectWithRetry(maxAttempts: Int = 6): Boolean {
        var wait = 3_000L
        repeat(maxAttempts) {
            ensureWirelessDebuggingEnabled()
            if (connect()) return true
            if (_state.value.status == Status.PAIRING_REQUIRED) return false
            delay(wait)
            wait = (wait * 2).coerceAtMost(60_000L)
        }
        return false
    }

    private suspend fun doConnect(): Boolean {
        if (isConnected) {
            _state.value = State(Status.CONNECTED)
            return true
        }
        _state.value = State(Status.CONNECTING, "Verbinde …")

        // 1) Klassisches ADB über TCP (Port 5555)
        try {
            if (manager.connect("127.0.0.1", 5555)) return onConnected("ADB über Netzwerk (5555)")
        } catch (e: Exception) {
            Log.d(TAG, "TCP 5555 nicht erreichbar: ${e.message}")
        }

        // 2) Kabelloses Debugging (TLS), Port per mDNS
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                if (manager.connectTls(context, 8_000)) return onConnected("Kabelloses Debugging")
            } catch (e: AdbPairingRequiredException) {
                _state.value = State(Status.PAIRING_REQUIRED, "Kopplung nötig: Kabelloses Debugging → „Gerät mit Kopplungscode koppeln“")
                return false
            } catch (e: Exception) {
                Log.d(TAG, "TLS-Verbindung fehlgeschlagen: ${e.message}")
            }
        }

        _state.value = State(
            Status.FAILED,
            "Kein ADB gefunden. In den Entwickleroptionen „ADB über Netzwerk“ bzw. „Kabelloses Debugging“ einschalten."
        )
        return false
    }

    private suspend fun onConnected(via: String): Boolean {
        _state.value = State(Status.CONNECTED, "Verbunden über $via")
        prefs.edit().putBoolean("was_connected", true).apply()
        grantSelfPermissions()
        return true
    }

    /**
     * Kopplung mit "Kabelloses Debugging". Der Port wird automatisch per mDNS gesucht,
     * wenn er nicht angegeben ist – der Kopplungsdialog muss dabei offen sein.
     */
    suspend fun pair(code: String, port: Int? = null, host: String? = null): Result<Unit> =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                runCatching {
                    require(code.matches(Regex("\\d{6}"))) { "Der Kopplungscode hat 6 Ziffern." }
                    val (h, p) = if (port != null) (host ?: "127.0.0.1") to port
                    else discover(AdbMdns.SERVICE_TYPE_TLS_PAIRING, 10_000)
                        ?: error("Kopplungsdienst nicht gefunden – ist der Dialog „Mit Kopplungscode koppeln“ offen?")
                    check(manager.pair(h, p, code)) { "Kopplung abgelehnt" }
                }
            }.onSuccess {
                // Nach der Kopplung direkt verbinden
                connect()
            }.onFailure {
                _state.value = State(Status.PAIRING_REQUIRED, "Kopplung fehlgeschlagen: ${it.message}")
            }
        }

    /**
     * Führt einen Shell-Befehl als Benutzer "shell" aus und liefert stdout+stderr.
     * Versucht bei getrennter Verbindung einmal neu zu verbinden.
     */
    suspend fun exec(command: String): Result<String> = withContext(Dispatchers.IO) {
        if (!isConnected && !connect()) {
            return@withContext Result.failure(IllegalStateException("ADB nicht verbunden"))
        }
        runCatching {
            manager.openStream("shell:$command 2>&1").use { stream ->
                stream.openInputStream().bufferedReader().readText()
            }
        }.onFailure {
            Log.w(TAG, "exec fehlgeschlagen: $command", it)
            if (!isConnected) _state.value = State(Status.DISCONNECTED, "Verbindung verloren")
        }
    }

    /**
     * Rechte, die die App über ADB sich selbst erteilt. Danach funktionieren
     * Wechsler und Tasten auch dann vollständig, wenn ADB später fehlt.
     */
    private suspend fun grantSelfPermissions() {
        val pkg = context.packageName
        exec("pm grant $pkg android.permission.WRITE_SECURE_SETTINGS")
        exec("appops set $pkg GET_USAGE_STATS allow")
        // Android 13+: Sperre "Eingeschränkte Einstellung" für nicht aus dem Play Store installierte Apps aufheben
        if (Build.VERSION.SDK_INT >= 33) exec("appops set $pkg ACCESS_RESTRICTED_SETTINGS allow")

        // Bedienungshilfe aktivieren – auf vielen TVs ist das Menü dafür versteckt.
        val component = "$pkg/${TabulatorAccessibilityService::class.java.name}"
        val current = exec("settings get secure enabled_accessibility_services").getOrNull()?.trim().orEmpty()
        if (!current.split(':').contains(component)) {
            val updated = if (current.isBlank() || current == "null") component else "$current:$component"
            exec("settings put secure enabled_accessibility_services '$updated'")
            exec("settings put secure accessibility_enabled 1")
        }
    }

    /** Nach einem Neustart ist "Kabelloses Debugging" aus – mit WRITE_SECURE_SETTINGS selbst einschalten. */
    private fun ensureWirelessDebuggingEnabled() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        if (!hasWriteSecureSettings()) return
        runCatching {
            val cr = context.contentResolver
            if (Settings.Global.getInt(cr, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0) == 1 &&
                Settings.Global.getInt(cr, "adb_wifi_enabled", 0) == 0
            ) {
                Settings.Global.putInt(cr, "adb_wifi_enabled", 1)
            }
        }.onFailure { Log.w(TAG, "adb_wifi_enabled konnte nicht gesetzt werden", it) }
    }

    fun hasWriteSecureSettings(): Boolean =
        context.checkSelfPermission(android.Manifest.permission.WRITE_SECURE_SETTINGS) ==
            PackageManager.PERMISSION_GRANTED

    private fun discover(serviceType: String, timeoutMs: Long): Pair<String, Int>? {
        val latch = CountDownLatch(1)
        val host = AtomicReference<InetAddress?>()
        val port = AtomicInteger(-1)
        val mdns = AdbMdns(context, serviceType) { address, p ->
            if (address != null && p > 0) {
                host.set(address); port.set(p); latch.countDown()
            }
        }
        mdns.start()
        try {
            if (!latch.await(timeoutMs, TimeUnit.MILLISECONDS)) return null
        } finally {
            mdns.stop()
        }
        return host.get()!!.hostAddress!! to port.get()
    }

    companion object {
        private const val TAG = "AdbManager"
    }
}

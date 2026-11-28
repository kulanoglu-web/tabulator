package de.smartandroid.tabulator.apps

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.os.Build
import de.smartandroid.tabulator.adb.AdbManager

sealed interface CloseResult {
    /** Beendet und – bei normalen Apps – im Hintergrund gesperrt. */
    data class Closed(val keptClosed: Boolean) : CloseResult
    /** Ohne ADB: nur Hintergrundprozesse beendet, App kann von selbst wieder starten. */
    data object SoftClosed : CloseResult
    /** Geschützte Systemkomponente – wird nicht angefasst. */
    data object Protected : CloseResult
    data class Failed(val reason: String) : CloseResult
}

class AppController(
    private val context: Context,
    private val apps: AppRepository,
    private val adb: AdbManager,
    private val closedApps: ClosedAppsStore,
) {

    /** Zur App wechseln. Läuft sie schon, holt Android ihren Task nach vorne. */
    fun switchTo(pkg: String): Boolean {
        val intent = apps.launchIntent(pkg) ?: return false
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        return runCatching { context.startActivity(intent) }.isSuccess
    }

    /**
     * App schließen. Mit ADB: "Beenden erzwingen" + Hintergrundsperre, damit sie
     * nicht von selbst neu startet. Systemapps werden nur beendet, nicht gesperrt.
     * Öffnet der Nutzer die App später selbst, funktioniert sie im Vordergrund normal.
     */
    suspend fun close(pkg: String): CloseResult {
        val category = apps.category(pkg)
        if (category == AppCategory.CRITICAL) return CloseResult.Protected

        if (!adb.isConnected && !adb.connect()) {
            val am = context.getSystemService(ActivityManager::class.java)
            am?.killBackgroundProcesses(pkg)
            return CloseResult.SoftClosed
        }

        adb.exec("am force-stop $pkg").onFailure { return CloseResult.Failed(it.message ?: "force-stop fehlgeschlagen") }

        return if (category == AppCategory.USER) {
            restrictBackground(pkg)
            closedApps.add(pkg)
            CloseResult.Closed(keptClosed = true)
        } else {
            CloseResult.Closed(keptClosed = false)
        }
    }

    /** Hintergrundsperre wieder aufheben ("Freigeben"). */
    suspend fun release(pkg: String) {
        if (adb.isConnected || adb.connect()) {
            adb.exec("cmd appops set $pkg RUN_IN_BACKGROUND allow")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) adb.exec("cmd appops set $pkg RUN_ANY_IN_BACKGROUND allow")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) adb.exec("am set-standby-bucket $pkg active")
            adb.exec("pm unsuspend $pkg")
        }
        closedApps.remove(pkg)
    }

    /**
     * Harte Sperre: App ist ausgegraut und lässt sich auch vom Nutzer nicht öffnen,
     * bis sie in Tabulator freigegeben wird. Optional – nur für normale Apps.
     */
    suspend fun block(pkg: String): Boolean {
        if (apps.category(pkg) != AppCategory.USER) return false
        if (close(pkg) !is CloseResult.Closed) return false
        return adb.exec("pm suspend $pkg").isSuccess
    }

    /** Läuft die App gerade? Nur mit ADB zuverlässig ermittelbar, sonst null. */
    suspend fun runningPackages(): Set<String>? {
        if (!adb.isConnected) return null
        val out = adb.exec("ps -A -o NAME").getOrNull() ?: return null
        return out.lineSequence()
            .map { it.trim().substringBefore(':') }
            .filter { it.contains('.') }
            .toSet()
    }

    private suspend fun restrictBackground(pkg: String) {
        // Android 8+: keine Hintergrunddienste
        adb.exec("cmd appops set $pkg RUN_IN_BACKGROUND ignore")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            // "Hintergrundaktivität eingeschränkt": keine Jobs, Alarme, Dienste im Hintergrund
            adb.exec("cmd appops set $pkg RUN_ANY_IN_BACKGROUND ignore")
            // Standby-Bucket: "restricted" ab Android 12, darunter "rare"
            val bucket = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) "restricted" else "rare"
            adb.exec("am set-standby-bucket $pkg $bucket")
        }
    }
}

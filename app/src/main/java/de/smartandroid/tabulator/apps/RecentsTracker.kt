package de.smartandroid.tabulator.apps

import android.app.AppOpsManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Process
import java.util.concurrent.TimeUnit

/**
 * Reihenfolge "zuletzt benutzt". Hauptquelle sind die Fensterwechsel, die der
 * Accessibility-Service meldet ([touch]). Beim Start wird – falls erlaubt – mit
 * UsageStats vorbefüllt, damit die Liste nach einem Neustart nicht leer ist.
 */
class RecentsTracker(private val context: Context, private val apps: AppRepository) {

    private val prefs = context.getSharedPreferences("recents", Context.MODE_PRIVATE)
    private val order = ArrayDeque<String>()

    init {
        prefs.getString(KEY, null)?.split(',')?.filter { it.isNotBlank() }?.let { order.addAll(it) }
        if (order.isEmpty()) seedFromUsageStats()
    }

    @Synchronized
    fun touch(pkg: String) {
        if (order.firstOrNull() == pkg) return
        order.remove(pkg)
        order.addFirst(pkg)
        while (order.size > MAX) order.removeLast()
        prefs.edit().putString(KEY, order.joinToString(",")).apply()
    }

    @Synchronized
    fun remove(pkg: String) {
        if (order.remove(pkg)) prefs.edit().putString(KEY, order.joinToString(",")).apply()
    }

    @Synchronized
    fun ordered(): List<String> = order.toList()

    /** Die zuletzt benutzte App vor [current] – für "schnell zur vorherigen App". */
    @Synchronized
    fun previous(current: String?): String? = order.firstOrNull { it != current }

    private fun seedFromUsageStats() {
        if (!hasUsageAccess()) return
        val usm = context.getSystemService(UsageStatsManager::class.java) ?: return
        val now = System.currentTimeMillis()
        usm.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, now - TimeUnit.DAYS.toMillis(3), now)
            .orEmpty()
            .filter { it.lastTimeUsed > 0 && apps.hasLaunchIntent(it.packageName) && it.packageName != context.packageName }
            .sortedByDescending { it.lastTimeUsed }
            .map { it.packageName }
            .distinct()
            .take(MAX)
            .forEach { order.addLast(it) }
    }

    fun hasUsageAccess(): Boolean {
        val aom = context.getSystemService(AppOpsManager::class.java) ?: return false
        @Suppress("DEPRECATION")
        val mode = aom.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
        return mode == AppOpsManager.MODE_ALLOWED
    }

    private companion object {
        const val KEY = "order"
        const val MAX = 20
    }
}

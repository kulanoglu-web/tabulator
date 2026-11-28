package de.smartandroid.tabulator.apps

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.provider.Settings
import android.view.inputmethod.InputMethodManager

/**
 * Wie eine App beim Schließen behandelt wird.
 *  - CRITICAL: nie anfassen (Launcher, System-UI, Einstellungen, Tastatur, Play-Dienste, wir selbst …)
 *  - SYSTEM:   vorinstallierte App (z. B. YouTube auf vielen TVs) – darf beendet werden,
 *              wird aber NICHT dauerhaft im Hintergrund gesperrt.
 *  - USER:     normale App – wird beendet und bleibt geschlossen.
 */
enum class AppCategory { CRITICAL, SYSTEM, USER }

data class AppInfo(
    val packageName: String,
    val label: String,
    val category: AppCategory,
)

class AppRepository(private val context: Context) {

    private val pm: PackageManager = context.packageManager
    val isTv: Boolean = pm.hasSystemFeature(PackageManager.FEATURE_LEANBACK)

    /** Alle Apps, die man starten kann (TV- und Handy-Launcher-Einträge). */
    fun launchableApps(): List<AppInfo> {
        val categories = listOf(Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER)
        return categories
            .flatMap { cat ->
                pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(cat), 0)
                    .map { it.activityInfo.packageName }
            }
            .distinct()
            .filter { it != context.packageName }
            .map { AppInfo(it, label(it), category(it)) }
            .sortedBy { it.label.lowercase() }
    }

    fun hasLaunchIntent(pkg: String): Boolean = launchIntent(pkg) != null

    /** Auf dem TV den Leanback-Einstieg bevorzugen, auf dem Handy den normalen. */
    fun launchIntent(pkg: String): Intent? {
        val tv = pm.getLeanbackLaunchIntentForPackage(pkg)
        val normal = pm.getLaunchIntentForPackage(pkg)
        return if (isTv) tv ?: normal else normal ?: tv
    }

    fun label(pkg: String): String = runCatching {
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    }.getOrDefault(pkg)

    fun icon(pkg: String): Drawable? = runCatching {
        // Auf dem TV wirkt das Banner im Wechsler besser, falls vorhanden
        (if (isTv) pm.getApplicationBanner(pkg) else null) ?: pm.getApplicationIcon(pkg)
    }.getOrNull()

    fun category(pkg: String): AppCategory {
        if (pkg in criticalPackages()) return AppCategory.CRITICAL
        val info = runCatching { pm.getApplicationInfo(pkg, 0) }.getOrNull() ?: return AppCategory.CRITICAL
        val system = info.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
        // Persistente Systemprozesse (z. B. TV-Eingänge) nie anfassen
        if (info.flags and ApplicationInfo.FLAG_PERSISTENT != 0) return AppCategory.CRITICAL
        return if (system) AppCategory.SYSTEM else AppCategory.USER
    }

    /** Pakete, die nie beendet werden dürfen. Wird bei jedem Aufruf neu ermittelt (Launcher/Tastatur können wechseln). */
    fun criticalPackages(): Set<String> = buildSet {
        addAll(ALWAYS_PROTECTED)
        add(context.packageName)
        defaultLauncher()?.let(::add)
        currentKeyboard()?.let(::add)
    }

    fun defaultLauncher(): String? =
        pm.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), PackageManager.MATCH_DEFAULT_ONLY)
            ?.activityInfo?.packageName
            ?.takeIf { it != "android" } // "android" = Auswahl-Dialog, kein echter Launcher

    private fun currentKeyboard(): String? {
        Settings.Secure.getString(context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
            ?.substringBefore('/')?.let { return it }
        val imm = context.getSystemService(InputMethodManager::class.java)
        return imm?.enabledInputMethodList?.firstOrNull()?.packageName
    }

    companion object {
        val ALWAYS_PROTECTED = setOf(
            "android",
            "com.android.systemui",
            "com.android.settings",
            "com.android.tv.settings",
            "com.android.vending",
            "com.google.android.gms",
            "com.google.android.gsf",
            "com.android.phone",
            "com.android.providers.tv",
            "com.android.tv.inputs",                       // TV-Eingänge (HDMI, Tuner)
            "com.google.android.tvlauncher",               // Android-TV-Launcher
            "com.google.android.apps.tv.launcherx",        // Google-TV-Launcher
            "com.google.android.leanbacklauncher",
            "com.google.android.tv.remote.service",        // Fernbedienungsdienst
            "com.google.android.katniss",                  // Sprachsuche auf TV
            "com.amazon.tv.launcher",                      // Fire TV
            "com.amazon.tv.settings.v2",
        )
    }
}

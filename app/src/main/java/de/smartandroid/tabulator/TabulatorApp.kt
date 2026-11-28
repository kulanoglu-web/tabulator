package de.smartandroid.tabulator

import android.app.Application
import de.smartandroid.tabulator.adb.AdbManager
import de.smartandroid.tabulator.apps.AppController
import de.smartandroid.tabulator.apps.AppRepository
import de.smartandroid.tabulator.apps.ClosedAppsStore
import de.smartandroid.tabulator.apps.RecentsTracker
import de.smartandroid.tabulator.keys.KeyMapStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * Einfacher Service-Locator. Alles läuft in einem Prozess; der Accessibility-Service
 * und die Einstellungs-Activity teilen sich dieselben Instanzen.
 */
class TabulatorApp : Application() {

    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    lateinit var adb: AdbManager private set
    lateinit var apps: AppRepository private set
    lateinit var recents: RecentsTracker private set
    lateinit var closedApps: ClosedAppsStore private set
    lateinit var controller: AppController private set
    lateinit var keyMap: KeyMapStore private set

    override fun onCreate() {
        super.onCreate()
        instance = this
        adb = AdbManager(this)
        apps = AppRepository(this)
        recents = RecentsTracker(this, apps)
        closedApps = ClosedAppsStore(this)
        controller = AppController(this, apps, adb, closedApps)
        keyMap = KeyMapStore(this)
    }

    companion object {
        lateinit var instance: TabulatorApp
            private set
    }
}

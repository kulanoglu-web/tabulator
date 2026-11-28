package de.smartandroid.tabulator.apps

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Apps, die der Nutzer geschlossen hat und die im Hintergrund gesperrt bleiben sollen. */
class ClosedAppsStore(context: Context) {

    private val prefs = context.getSharedPreferences("closed_apps", Context.MODE_PRIVATE)
    private val _closed = MutableStateFlow(prefs.getStringSet(KEY, emptySet())!!.toSet())
    val closed: StateFlow<Set<String>> = _closed.asStateFlow()

    fun add(pkg: String) = update(_closed.value + pkg)
    fun remove(pkg: String) = update(_closed.value - pkg)
    operator fun contains(pkg: String) = pkg in _closed.value

    private fun update(set: Set<String>) {
        _closed.value = set
        prefs.edit().putStringSet(KEY, set).apply()
    }

    private companion object { const val KEY = "packages" }
}

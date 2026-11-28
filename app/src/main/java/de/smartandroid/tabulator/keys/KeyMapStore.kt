package de.smartandroid.tabulator.keys

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Tastenbelegungen. Eine Taste ohne Eintrag verhält sich wie vom System vorgesehen –
 * "Auf Standard zurücksetzen" heißt also einfach: Einträge löschen.
 */
class KeyMapStore(context: Context) {

    private val prefs = context.getSharedPreferences("keymap", Context.MODE_PRIVATE)
    private val _bindings = MutableStateFlow(load())
    val bindings: StateFlow<List<KeyBinding>> = _bindings.asStateFlow()

    /** Schneller Zugriff im Tasten-Pfad (läuft bei jedem Tastendruck). */
    @Volatile private var index: Map<Pair<Int, PressType>, KeyAction> = buildIndex(_bindings.value)

    fun get(keyCode: Int, press: PressType): KeyAction? = index[keyCode to press]
    fun hasAny(keyCode: Int): Boolean = PressType.entries.any { index.containsKey(keyCode to it) }

    fun set(binding: KeyBinding) {
        prefs.edit().putString(prefKey(binding.keyCode, binding.press), binding.action.encode()).apply()
        reload()
    }

    fun remove(keyCode: Int, press: PressType) {
        prefs.edit().remove(prefKey(keyCode, press)).apply()
        reload()
    }

    /** Eine Taste komplett auf Standard zurücksetzen (alle Drückarten). */
    fun resetKey(keyCode: Int) {
        prefs.edit().apply { PressType.entries.forEach { remove(prefKey(keyCode, it)) } }.apply()
        reload()
    }

    /** Alle Tasten auf Standard zurücksetzen. */
    fun resetAll() {
        prefs.edit().clear().apply()
        reload()
    }

    private fun reload() {
        val list = load()
        index = buildIndex(list)
        _bindings.value = list
    }

    private fun load(): List<KeyBinding> = prefs.all.mapNotNull { (k, v) ->
        val code = k.substringBefore(':').toIntOrNull() ?: return@mapNotNull null
        val press = runCatching { PressType.valueOf(k.substringAfter(':')) }.getOrNull() ?: return@mapNotNull null
        val action = (v as? String)?.let(KeyAction::decode) ?: return@mapNotNull null
        KeyBinding(code, press, action)
    }.sortedWith(compareBy({ it.keyCode }, { it.press.ordinal }))

    private fun buildIndex(list: List<KeyBinding>) = list.associate { (it.keyCode to it.press) to it.action }

    private fun prefKey(keyCode: Int, press: PressType) = "$keyCode:${press.name}"
}

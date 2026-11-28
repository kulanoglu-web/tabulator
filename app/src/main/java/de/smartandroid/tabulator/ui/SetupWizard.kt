package de.smartandroid.tabulator.ui

import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.smartandroid.tabulator.TabulatorApp
import de.smartandroid.tabulator.adb.AdbManager
import de.smartandroid.tabulator.keys.KeyAction
import de.smartandroid.tabulator.keys.KeyBinding
import de.smartandroid.tabulator.keys.PressType
import de.smartandroid.tabulator.keys.keyName
import de.smartandroid.tabulator.service.TabulatorAccessibilityService
import kotlinx.coroutines.delay

/** Ob der Assistent schon einmal abgeschlossen wurde. */
object SetupPrefs {
    private fun prefs(c: Context) = c.getSharedPreferences("setup", Context.MODE_PRIVATE)
    fun isDone(c: Context) = prefs(c).getBoolean("done", false)
    fun setDone(c: Context, done: Boolean) = prefs(c).edit().putBoolean("done", done).apply()
}

/** Was auf dem Gerät schon eingeschaltet ist – wird jede Sekunde neu gelesen. */
private data class DeviceStatus(
    val serviceOn: Boolean,
    val devOptionsOn: Boolean,
    val debuggingOn: Boolean,
)

private fun readStatus(c: Context): DeviceStatus {
    val cr = c.contentResolver
    val dev = Settings.Global.getInt(cr, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0) == 1
    val usb = Settings.Global.getInt(cr, Settings.Global.ADB_ENABLED, 0) == 1
    val wifi = Settings.Global.getInt(cr, "adb_wifi_enabled", 0) == 1
    return DeviceStatus(
        serviceOn = TabulatorAccessibilityService.instance != null,
        devOptionsOn = dev,
        debuggingOn = dev && (usb || wifi),
    )
}

private fun openAccessibilitySettings(c: Context) {
    val intents = buildList {
        if (Build.VERSION.SDK_INT >= 33) {
            add(
                Intent(Settings.ACTION_ACCESSIBILITY_DETAILS_SETTINGS).putExtra(
                    Intent.EXTRA_COMPONENT_NAME,
                    android.content.ComponentName(c, TabulatorAccessibilityService::class.java).flattenToString(),
                )
            )
        }
        add(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        add(Intent(Settings.ACTION_SETTINGS))
    }
    for (i in intents) {
        if (runCatching { c.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess) return
    }
}

private enum class WizardStep { WELCOME, SERVICE, SWITCHER_KEY, ADVANCED_ASK, DEV_OPTIONS, DEBUGGING, CONNECT, DONE }

@Composable
fun SetupWizard(onFinished: () -> Unit) {
    val context = LocalContext.current
    val isTv = remember { TabulatorApp.instance.apps.isTv }
    var step by remember { mutableStateOf(WizardStep.WELCOME) }
    var status by remember { mutableStateOf(readStatus(context)) }
    // true = Bedienungshilfe ließ sich nicht von Hand einschalten → über ADB einschalten lassen
    var serviceViaAdb by remember { mutableStateOf(false) }
    fun advancedStart() = when {
        !status.devOptionsOn -> WizardStep.DEV_OPTIONS
        !status.debuggingOn -> WizardStep.DEBUGGING
        else -> WizardStep.CONNECT
    }

    // Status laufend aktualisieren – der Nutzer kommt aus den Einstellungen zurück
    LaunchedEffect(Unit) {
        while (true) {
            status = readStatus(context)
            delay(1_000)
        }
    }

    fun openSettings(action: String) = runCatching {
        context.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    val progress = (step.ordinal.toFloat() / (WizardStep.entries.size - 1))

    Column(
        Modifier.fillMaxSize().padding(horizontal = 48.dp, vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(24.dp))
        Column(
            Modifier.widthIn(max = 720.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            when (step) {
                WizardStep.WELCOME -> Page(
                    title = "Willkommen bei Tabulator",
                    body = "Mit Tabulator kannst du:\n" +
                        "• schnell zwischen deinen Apps wechseln\n" +
                        "• Apps schließen, damit sie nicht im Hintergrund weiterlaufen\n" +
                        "• Tasten deiner Fernbedienung mit neuen Funktionen belegen\n\n" +
                        "Die Einrichtung dauert etwa 3 Minuten.",
                    primary = "Los geht's" to { step = WizardStep.SERVICE },
                )

                WizardStep.SERVICE -> {
                    LaunchedEffect(status.serviceOn) { if (status.serviceOn) step = WizardStep.SWITCHER_KEY }
                    Page(
                        title = "Schritt 1: Tabulator einschalten",
                        body = "Damit Tabulator auf deine Fernbedienung reagieren darf, muss es in den " +
                            "Bedienungshilfen eingeschaltet werden.\n\n" +
                            (if (isTv) "So geht's: Einstellungen öffnen → „Tabulator“ auswählen → einschalten → mit OK bestätigen.\n"
                            else "So geht's: Einstellungen öffnen → „Installierte Apps“ oder „Heruntergeladene Apps“ → „Tabulator“ → einschalten.\n") +
                            "Danach kommst du mit der Zurück-Taste hierher zurück – es geht dann automatisch weiter.\n\n" +
                            "Ist der Schalter grau oder steht dort „Eingeschränkte Einstellung“? Das ist eine Sperre von " +
                            "Android für Apps, die nicht aus dem Play Store kommen. " +
                            (if (isTv) "Wähle dann unten „Lässt sich nicht einschalten“ – Tabulator schaltet sich danach selbst ein.\n\n"
                            else "Öffne dann Einstellungen → Apps → Tabulator → ⋮ (oben rechts) → „Eingeschränkte Einstellungen zulassen“ " +
                                "und versuche es erneut – oder wähle unten „Lässt sich nicht einschalten“.\n\n") +
                            "Android zeigt dabei eine Warnung, dass die App Eingaben sehen kann. Tabulator nutzt das nur für " +
                            "Tasten und um zu erkennen, welche App gerade offen ist. Es wird nichts gespeichert oder verschickt.",
                        primary = "Einstellungen öffnen" to { openAccessibilitySettings(context) },
                        done = status.serviceOn,
                        secondary = "Lässt sich nicht einschalten" to {
                            serviceViaAdb = true
                            step = advancedStart()
                        },
                        tertiary = "Zurück" to { step = WizardStep.WELCOME },
                    )
                }

                WizardStep.SWITCHER_KEY -> SwitcherKeyPage(
                    onNext = { step = if (TabulatorApp.instance.adb.isConnected) WizardStep.DONE else WizardStep.ADVANCED_ASK },
                    onBack = { step = WizardStep.SERVICE },
                )

                WizardStep.ADVANCED_ASK -> Page(
                    title = "Apps wirklich schließen?",
                    body = "Wechseln und Tasten funktionieren jetzt schon.\n\n" +
                        "Damit Tabulator Apps vollständig beenden kann – und sie danach nicht von selbst wieder " +
                        "starten – braucht es noch eine Freigabe in den Entwickleroptionen. Das klingt technisch, " +
                        "ist aber in 2 Minuten erledigt, und wir führen dich durch jeden Schritt.\n\n" +
                        "Du kannst das auch später nachholen.",
                    primary = "Ja, einrichten" to { step = advancedStart() },
                    secondary = "Später" to { step = WizardStep.DONE },
                )

                WizardStep.DEV_OPTIONS -> {
                    LaunchedEffect(status.devOptionsOn) { if (status.devOptionsOn) step = WizardStep.DEBUGGING }
                    Page(
                        title = "Schritt 2: Entwickleroptionen freischalten",
                        body = "1. Drücke unten auf „Geräteinfo öffnen“.\n" +
                            (if (isTv) "2. Gehe zu „Info“ und dort auf „Build“ (ganz unten).\n"
                            else "2. Suche den Eintrag „Build-Nummer“ (manchmal unter „Softwareinformationen“).\n") +
                            "3. Drücke 7-mal hintereinander OK auf „Build“, bis „Du bist jetzt Entwickler“ erscheint.\n" +
                            "4. Komm mit der Zurück-Taste hierher zurück.\n\n" +
                            "Keine Sorge: Dadurch ändert sich an deinem Gerät nichts, es wird nur ein zusätzliches Menü sichtbar.",
                        primary = "Geräteinfo öffnen" to { openSettings(Settings.ACTION_DEVICE_INFO_SETTINGS) },
                        done = status.devOptionsOn,
                        secondary = "Zurück" to { step = WizardStep.ADVANCED_ASK },
                    )
                }

                WizardStep.DEBUGGING -> {
                    LaunchedEffect(status.debuggingOn) { if (status.debuggingOn) step = WizardStep.CONNECT }
                    Page(
                        title = "Schritt 3: Freigabe einschalten",
                        body = "1. Drücke unten auf „Entwickleroptionen öffnen“.\n" +
                            "2. Schalte einen dieser Einträge ein (je nach Gerät heißt er anders):\n" +
                            "   • „ADB über Netzwerk“ oder „Netzwerk-Debugging“\n" +
                            "   • „ADB-Debugging“ (Fire TV)\n" +
                            (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) "   • „Kabelloses Debugging“\n" else "") +
                            "   Falls es nur „USB-Debugging“ gibt, schalte das ein.\n" +
                            "3. Bestätige die Rückfrage mit OK und komm mit der Zurück-Taste hierher zurück.",
                        primary = "Entwickleroptionen öffnen" to { openSettings(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS) },
                        done = status.debuggingOn,
                        secondary = "Zurück" to { step = WizardStep.DEV_OPTIONS },
                    )
                }

                WizardStep.CONNECT -> ConnectPage(
                    // Wurde die Bedienungshilfe über ADB eingeschaltet, geht es mit der Wechsler-Taste weiter
                    onNext = { step = if (serviceViaAdb) WizardStep.SERVICE else WizardStep.DONE },
                    onBack = { step = WizardStep.DEBUGGING },
                    openDevSettings = { openSettings(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS) },
                )

                WizardStep.DONE -> {
                    val adbOk = TabulatorApp.instance.adb.isConnected
                    Page(
                        title = "Fertig!",
                        body = buildString {
                            append("Tabulator ist eingerichtet.\n\n")
                            val key = TabulatorApp.instance.keyMap.bindings.value
                                .firstOrNull { it.action == KeyAction.OpenSwitcher }
                            if (key != null) append("App-Wechsler öffnen: ${keyName(key.keyCode)} – ${key.press.label.lowercase()}.\n")
                            append(
                                if (adbOk) "Apps werden vollständig geschlossen und bleiben geschlossen.\n"
                                else "Apps werden nur im Hintergrund beendet. Vollständiges Schließen kannst du jederzeit unter „Einrichtung“ nachholen.\n"
                            )
                            append("\nWeitere Tasten belegen kannst du unter „Tasten“.")
                        },
                        primary = "Fertig" to {
                            SetupPrefs.setDone(context, true)
                            onFinished()
                        },
                    )
                }
            }
        }
    }
}

/** Eine Seite des Assistenten: Titel, Text, Haupt- und Nebenknopf. Der Hauptknopf bekommt den Fokus. */
@Composable
private fun Page(
    title: String,
    body: String,
    primary: Pair<String, () -> Unit>,
    secondary: Pair<String, () -> Unit>? = null,
    done: Boolean = false,
    tertiary: Pair<String, () -> Unit>? = null,
) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(title) { runCatching { focus.requestFocus() } }

    Text(title, style = MaterialTheme.typography.headlineMedium)
    if (done) Text("✓ Erledigt", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
    Text(body, style = MaterialTheme.typography.bodyLarge)
    Row {
        Button(onClick = primary.second, modifier = Modifier.focusRequester(focus)) { Text(primary.first) }
        secondary?.let {
            Spacer(Modifier.width(12.dp))
            OutlinedButton(onClick = it.second) { Text(it.first) }
        }
        tertiary?.let {
            Spacer(Modifier.width(12.dp))
            OutlinedButton(onClick = it.second) { Text(it.first) }
        }
    }
}

/** Schritt: Taste für den Wechsler festlegen (empfohlen: lang drücken). */
@Composable
private fun SwitcherKeyPage(onNext: () -> Unit, onBack: () -> Unit) {
    var learning by remember { mutableStateOf(false) }
    var learnedKey by remember { mutableIntStateOf(0) }
    var press by remember { mutableStateOf(PressType.LONG) }
    val service = TabulatorAccessibilityService.instance

    if (learning) {
        DisposableEffect(Unit) {
            service?.startLearning { code -> learnedKey = code; learning = false }
            onDispose { service?.cancelLearning() }
        }
        LaunchedEffect(Unit) { delay(15_000); learning = false }
        Text("Schritt 1b: Taste drücken …", style = MaterialTheme.typography.headlineMedium)
        Row(verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.padding(end = 16.dp))
            Text("Drücke jetzt auf der Fernbedienung die Taste, mit der du den App-Wechsler öffnen möchtest.")
        }
        return
    }

    if (learnedKey == 0) {
        Page(
            title = "Schritt 1b: Taste für den App-Wechsler",
            body = "Mit welcher Taste möchtest du zwischen deinen Apps wechseln?\n\n" +
                "Tipp: Nimm eine Taste, die du sonst selten brauchst – zum Beispiel eine Farbtaste, " +
                "die Menü-Taste oder eine App-Taste. Du kannst das später jederzeit ändern.",
            primary = "Taste festlegen" to { learning = true },
            secondary = "Überspringen" to onNext,
        )
        return
    }

    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    Text("Taste: ${keyName(learnedKey)}", style = MaterialTheme.typography.headlineMedium)
    Text(
        "Wie soll die Taste den Wechsler öffnen?\n\n" +
            "„Lang drücken“ ist empfohlen: Kurz gedrückt behält die Taste ihre normale Funktion.",
        style = MaterialTheme.typography.bodyLarge,
    )
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        PressType.entries.forEach { p ->
            val label = p.label + if (p == PressType.LONG) " (empfohlen)" else ""
            if (p == press) {
                Button(onClick = { press = p }, modifier = Modifier.fillMaxWidth()) { Text("● $label") }
            } else {
                OutlinedButton(onClick = { press = p }, modifier = Modifier.fillMaxWidth()) { Text(label) }
            }
        }
    }
    Row {
        Button(
            onClick = {
                val store = TabulatorApp.instance.keyMap
                // Bisherige Wechsler-Taste ersetzen
                store.bindings.value.filter { it.action == KeyAction.OpenSwitcher }
                    .forEach { store.remove(it.keyCode, it.press) }
                store.set(KeyBinding(learnedKey, press, KeyAction.OpenSwitcher))
                onNext()
            },
            modifier = Modifier.focusRequester(focus),
        ) { Text("Speichern und weiter") }
        Spacer(Modifier.width(12.dp))
        OutlinedButton(onClick = { learnedKey = 0 }) { Text("Andere Taste") }
        Spacer(Modifier.width(12.dp))
        TextButton(onClick = onBack) { Text("Zurück") }
    }
}

/** Schritt: Verbindung herstellen – erst Netzwerk-ADB (Rückfrage bestätigen), sonst Kopplung. */
@Composable
private fun ConnectPage(onNext: () -> Unit, onBack: () -> Unit, openDevSettings: () -> Unit) {
    val adb = TabulatorApp.instance.adb
    val state by adb.state.collectAsState()
    var attempt by remember { mutableIntStateOf(0) }

    LaunchedEffect(attempt) { adb.connect() }
    LaunchedEffect(state.status) {
        if (state.status == AdbManager.Status.CONNECTED) {
            delay(1_200)
            onNext()
        }
    }

    when (state.status) {
        AdbManager.Status.CONNECTED -> Page(
            title = "Verbunden ✓",
            body = "Tabulator kann Apps jetzt vollständig schließen.",
            primary = "Weiter" to onNext,
        )

        AdbManager.Status.CONNECTING, AdbManager.Status.DISCONNECTED -> {
            Text("Schritt 4: Verbinden …", style = MaterialTheme.typography.headlineMedium)
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.padding(end = 16.dp))
                Text(
                    "Gleich erscheint eine Frage wie „USB-Debugging zulassen?“.\n" +
                        "Wähle „Von diesem Computer immer zulassen“ und drücke dann auf „Zulassen“ bzw. OK.",
                    style = MaterialTheme.typography.bodyLarge,
                )
            }
        }

        AdbManager.Status.PAIRING_REQUIRED -> Page(
            title = "Schritt 4: Koppeln",
            body = "Dein Gerät nutzt „Kabelloses Debugging“. Das muss einmalig gekoppelt werden – Tabulator " +
                "übernimmt den Code automatisch.\n\n" +
                "1. Drücke unten auf „Koppeln starten“.\n" +
                "2. Öffne „Kabelloses Debugging“ und dort „Gerät mit Kopplungscode koppeln“.\n" +
                "3. Warte, bis „Gekoppelt“ erscheint – lass den Code-Dialog so lange offen.\n" +
                "4. Komm mit der Zurück-Taste hierher zurück.",
            primary = "Koppeln starten" to {
                TabulatorAccessibilityService.instance?.armPairingAssistant()
                openDevSettings()
            },
            secondary = "Erneut versuchen" to { attempt++ },
        )

        AdbManager.Status.FAILED -> {
            Page(
                title = "Das hat noch nicht geklappt",
                body = "Tabulator konnte keine Verbindung herstellen. Häufige Gründe:\n" +
                    "• Die Rückfrage wurde mit „Abbrechen“ beantwortet oder ist verschwunden.\n" +
                    "• Es ist nur „USB-Debugging“ an. Schau in den Entwickleroptionen, ob es „ADB über Netzwerk“, " +
                    "„Netzwerk-Debugging“ oder „Kabelloses Debugging“ gibt, und schalte es ein.\n" +
                    "• Das Gerät ist nicht mit dem WLAN/Netzwerk verbunden.",
                primary = "Erneut versuchen" to { attempt++ },
                secondary = "Entwickleroptionen öffnen" to openDevSettings,
            )
            Row {
                TextButton(onClick = onBack) { Text("Zurück") }
                TextButton(onClick = onNext) { Text("Ohne vollständiges Schließen fortfahren") }
            }
        }
    }
}

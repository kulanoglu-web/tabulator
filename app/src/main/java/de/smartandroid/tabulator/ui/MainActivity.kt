package de.smartandroid.tabulator.ui

import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import de.smartandroid.tabulator.TabulatorApp
import de.smartandroid.tabulator.adb.AdbManager
import de.smartandroid.tabulator.apps.AppCategory
import de.smartandroid.tabulator.apps.AppInfo
import de.smartandroid.tabulator.apps.CloseResult
import de.smartandroid.tabulator.keys.KeyAction
import de.smartandroid.tabulator.keys.KeyBinding
import de.smartandroid.tabulator.keys.PressType
import de.smartandroid.tabulator.keys.keyName
import de.smartandroid.tabulator.service.TabulatorAccessibilityService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Surface(Modifier.fillMaxSize()) { MainScreen() }
            }
        }
    }
}

private val app get() = TabulatorApp.instance

@Composable
private fun MainScreen() {
    val context = androidx.compose.ui.platform.LocalContext.current
    // Beim ersten Start führt der Assistent durch die Einrichtung
    var showWizard by remember { mutableStateOf(!SetupPrefs.isDone(context)) }
    if (showWizard) {
        SetupWizard(onFinished = { showWizard = false })
        return
    }
    var tab by remember { mutableIntStateOf(0) }
    val tabs = listOf("Einrichtung", "Tasten", "Apps")
    Column(Modifier.fillMaxSize().padding(horizontal = 32.dp, vertical = 16.dp)) {
        Text("Tabulator", style = MaterialTheme.typography.headlineMedium)
        Spacer(Modifier.height(8.dp))
        TabRow(selectedTabIndex = tab) {
            tabs.forEachIndexed { i, title ->
                Tab(selected = tab == i, onClick = { tab = i }, text = { Text(title) })
            }
        }
        Spacer(Modifier.height(16.dp))
        when (tab) {
            0 -> SetupTab(onStartWizard = { showWizard = true })
            1 -> KeysTab()
            2 -> AppsTab()
        }
    }
}

// ---------------------------------------------------------------------------------
// Einrichtung
// ---------------------------------------------------------------------------------

@Composable
private fun SetupTab(onStartWizard: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    val serviceRunning by TabulatorAccessibilityService.running.collectAsState()
    val adbState by app.adb.state.collectAsState()
    var code by remember { mutableStateOf("") }

    LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Button(onClick = onStartWizard) { Text("Einrichtungsassistent starten") }
        }
        item {
            StatusCard(
                title = "1. Bedienungshilfe",
                ok = serviceRunning,
                text = if (serviceRunning) "Aktiv – Tasten und Wechsler funktionieren."
                else "Nötig für Tastenbelegung und Wechsler. Wird nach der ADB-Verbindung automatisch " +
                    "aktiviert; alternativ in den Einstellungen unter Bedienungshilfen einschalten.",
            ) {
                OutlinedButton(onClick = {
                    context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }) { Text("Bedienungshilfen öffnen") }
                if (serviceRunning) {
                    Spacer(Modifier.width(8.dp))
                    OutlinedButton(onClick = { TabulatorAccessibilityService.instance?.showSwitcher() }) {
                        Text("Wechsler testen")
                    }
                }
            }
        }

        item {
            StatusCard(
                title = "2. ADB-Verbindung",
                ok = adbState.status == AdbManager.Status.CONNECTED,
                text = (adbState.message ?: "Nicht verbunden") + "\n\n" +
                    "Ermöglicht echtes Schließen und „geschlossen bleiben“. Vorher in den Entwickleroptionen " +
                    "(Einstellungen → Info → 7× auf „Build“) einschalten:\n" +
                    "• „ADB über Netzwerk“ / „Netzwerk-Debugging“ (TV, Fire TV) – dann „Verbinden“ und im " +
                    "Systemdialog „Immer zulassen“ bestätigen, oder\n" +
                    "• „Kabelloses Debugging“ (Android 11+) – dann „Automatisch koppeln“.",
            ) {
                Button(onClick = { scope.launch { app.adb.connect() } }) { Text("Verbinden") }
                Spacer(Modifier.width(8.dp))
                OutlinedButton(
                    enabled = serviceRunning,
                    onClick = {
                        TabulatorAccessibilityService.instance?.armPairingAssistant()
                        context.startActivity(
                            Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    },
                ) { Text("Automatisch koppeln") }
            }
        }

        if (adbState.status == AdbManager.Status.PAIRING_REQUIRED) {
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp)) {
                        Text("Code von Hand eingeben (Handy, geteilter Bildschirm)", fontWeight = FontWeight.Bold)
                        Text(
                            "Auf dem TV bitte „Automatisch koppeln“ nutzen: Der Kopplungscode verfällt, sobald " +
                                "der Dialog geschlossen wird.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(
                                value = code,
                                onValueChange = { code = it.filter(Char::isDigit).take(6) },
                                label = { Text("6-stelliger Code") },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                singleLine = true,
                            )
                            Spacer(Modifier.width(8.dp))
                            Button(onClick = { scope.launch { app.adb.pair(code) } }, enabled = code.length == 6) {
                                Text("Koppeln")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusCard(title: String, ok: Boolean, text: String, actions: @Composable () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text("$title  ${if (ok) "✓" else "✗"}", fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(4.dp))
            Text(text, style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(12.dp))
            Row { actions() }
        }
    }
}

// ---------------------------------------------------------------------------------
// Tasten
// ---------------------------------------------------------------------------------

@Composable
private fun KeysTab() {
    val bindings by app.keyMap.bindings.collectAsState()
    val serviceRunning by TabulatorAccessibilityService.running.collectAsState()
    var adding by remember { mutableStateOf(false) }
    var confirmResetAll by remember { mutableStateOf(false) }

    Column {
        Row {
            Button(onClick = { adding = true }, enabled = serviceRunning) { Text("Neue Belegung") }
            Spacer(Modifier.width(8.dp))
            OutlinedButton(onClick = { confirmResetAll = true }, enabled = bindings.isNotEmpty()) {
                Text("Alle auf Standard zurücksetzen")
            }
        }
        if (!serviceRunning) {
            Text("Die Bedienungshilfe ist nicht aktiv – siehe „Einrichtung“.", color = MaterialTheme.colorScheme.error)
        }
        Spacer(Modifier.height(12.dp))
        if (bindings.isEmpty()) {
            Text("Keine eigenen Belegungen – alle Tasten verhalten sich wie vom System vorgesehen.")
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(bindings.groupBy { it.keyCode }.toList(), key = { it.first }) { (keyCode, list) ->
                Card(Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(keyName(keyCode), fontWeight = FontWeight.Bold)
                            list.forEach { b -> Text("${b.press.label} → ${actionLabel(b.action)}") }
                        }
                        OutlinedButton(onClick = { app.keyMap.resetKey(keyCode) }) { Text("Standard") }
                    }
                }
            }
        }
    }

    if (adding) AddBindingDialog(onDone = { adding = false })

    if (confirmResetAll) {
        AlertDialog(
            onDismissRequest = { confirmResetAll = false },
            title = { Text("Alle Tasten zurücksetzen?") },
            text = { Text("Alle eigenen Belegungen werden gelöscht. Die Tasten verhalten sich danach wieder wie vom System vorgesehen.") },
            confirmButton = { Button(onClick = { app.keyMap.resetAll(); confirmResetAll = false }) { Text("Zurücksetzen") } },
            dismissButton = { TextButton(onClick = { confirmResetAll = false }) { Text("Abbrechen") } },
        )
    }
}

private fun actionLabel(action: KeyAction): String =
    if (action is KeyAction.LaunchApp) "Starte ${app.apps.label(action.pkg)}" else action.label

private enum class Step { LEARN, PRESS, ACTION, APP }

/** Ablauf: Taste drücken → Drückart wählen → Aktion wählen (ggf. App). */
@Composable
private fun AddBindingDialog(onDone: () -> Unit) {
    var step by remember { mutableStateOf(Step.LEARN) }
    var keyCode by remember { mutableIntStateOf(0) }
    var press by remember { mutableStateOf(PressType.SHORT) }
    val service = TabulatorAccessibilityService.instance

    fun save(action: KeyAction) {
        app.keyMap.set(KeyBinding(keyCode, press, action))
        onDone()
    }

    when (step) {
        Step.LEARN -> {
            DisposableEffect(Unit) {
                service?.startLearning { code -> keyCode = code; step = Step.PRESS }
                onDispose { service?.cancelLearning() }
            }
            LaunchedEffect(Unit) {
                delay(15_000)
                onDone() // Zeitüberschreitung
            }
            AlertDialog(
                onDismissRequest = {},
                title = { Text("Taste drücken") },
                text = { Text("Drücke jetzt auf der Fernbedienung die Taste, die du belegen möchtest.\n(Bricht nach 15 Sekunden ab.)") },
                confirmButton = {},
            )
        }

        Step.PRESS -> AlertDialog(
            onDismissRequest = onDone,
            title = { Text("Taste: ${keyName(keyCode)}") },
            text = {
                Column {
                    Text("Wie soll die Taste gedrückt werden?")
                    if (press == PressType.SHORT && keyCode in SENSITIVE_KEYS) {
                        Text(
                            "Hinweis: Wird „kurz drücken“ belegt, geht die normale Funktion dieser Taste verloren " +
                                "(in Tabulator selbst bleibt sie immer normal).",
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    PressType.entries.forEach { p ->
                        OutlinedButton(
                            onClick = { press = p; step = Step.ACTION },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text(p.label) }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { step = Step.LEARN }) { Text("Andere Taste") } },
        )

        Step.ACTION -> AlertDialog(
            onDismissRequest = onDone,
            title = { Text("${keyName(keyCode)} · ${press.label}") },
            text = {
                LazyColumn {
                    items(KeyAction.simple) { a ->
                        TextButton(onClick = { save(a) }, modifier = Modifier.fillMaxWidth()) { Text(a.label) }
                    }
                    item {
                        TextButton(onClick = { step = Step.APP }, modifier = Modifier.fillMaxWidth()) { Text("App starten …") }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = onDone) { Text("Abbrechen") } },
        )

        Step.APP -> {
            var apps by remember { mutableStateOf<List<AppInfo>>(emptyList()) }
            LaunchedEffect(Unit) { apps = withContext(Dispatchers.IO) { app.apps.launchableApps() } }
            AlertDialog(
                onDismissRequest = onDone,
                title = { Text("Welche App?") },
                text = {
                    LazyColumn {
                        items(apps, key = { it.packageName }) { a ->
                            TextButton(onClick = { save(KeyAction.LaunchApp(a.packageName)) }, modifier = Modifier.fillMaxWidth()) {
                                Text(a.label)
                            }
                        }
                    }
                },
                confirmButton = {},
                dismissButton = { TextButton(onClick = { step = Step.ACTION }) { Text("Zurück") } },
            )
        }
    }
}

private val SENSITIVE_KEYS = setOf(
    android.view.KeyEvent.KEYCODE_BACK,
    android.view.KeyEvent.KEYCODE_HOME,
    android.view.KeyEvent.KEYCODE_DPAD_CENTER,
    android.view.KeyEvent.KEYCODE_DPAD_UP,
    android.view.KeyEvent.KEYCODE_DPAD_DOWN,
    android.view.KeyEvent.KEYCODE_DPAD_LEFT,
    android.view.KeyEvent.KEYCODE_DPAD_RIGHT,
    android.view.KeyEvent.KEYCODE_ENTER,
)

// ---------------------------------------------------------------------------------
// Apps
// ---------------------------------------------------------------------------------

@Composable
private fun AppsTab() {
    val scope = rememberCoroutineScope()
    val closed by app.closedApps.closed.collectAsState()
    var all by remember { mutableStateOf<List<AppInfo>>(emptyList()) }
    var message by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) { all = withContext(Dispatchers.IO) { app.apps.launchableApps() } }

    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        message?.let { item { Text(it, color = MaterialTheme.colorScheme.primary) } }

        item { Text("Geschlossen gehalten", style = MaterialTheme.typography.titleMedium) }
        if (closed.isEmpty()) item { Text("Keine – geschlossene Apps erscheinen hier und starten nicht von selbst neu.") }
        items(closed.toList(), key = { "closed:$it" }) { pkg ->
            AppRow(title = app.apps.label(pkg), subtitle = "im Hintergrund gesperrt") {
                OutlinedButton(onClick = {
                    scope.launch { app.controller.release(pkg); message = "${app.apps.label(pkg)} freigegeben" }
                }) { Text("Freigeben") }
            }
        }

        item { Spacer(Modifier.height(12.dp)); Text("Alle Apps", style = MaterialTheme.typography.titleMedium) }
        items(all, key = { it.packageName }) { info ->
            val subtitle = when (info.category) {
                AppCategory.CRITICAL -> "geschützt – wird nie beendet"
                AppCategory.SYSTEM -> "Systemapp – wird beendet, aber nicht gesperrt"
                AppCategory.USER -> "wird beendet und bleibt geschlossen"
            }
            AppRow(title = info.label, subtitle = subtitle) {
                OutlinedButton(
                    enabled = info.category != AppCategory.CRITICAL,
                    onClick = {
                        scope.launch {
                            message = when (val r = app.controller.close(info.packageName)) {
                                is CloseResult.Closed -> "${info.label} geschlossen"
                                CloseResult.SoftClosed -> "${info.label} nur im Hintergrund beendet (ADB fehlt)"
                                CloseResult.Protected -> "${info.label} ist geschützt"
                                is CloseResult.Failed -> "Fehler: ${r.reason}"
                            }
                        }
                    },
                ) { Text("Schließen") }
            }
        }
    }
}

@Composable
private fun AppRow(title: String, subtitle: String, action: @Composable () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, fontWeight = FontWeight.Bold)
                Text(subtitle, style = MaterialTheme.typography.bodySmall)
            }
            action()
        }
    }
}

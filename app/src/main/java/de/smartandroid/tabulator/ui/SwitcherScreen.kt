package de.smartandroid.tabulator.ui

import android.graphics.drawable.Drawable
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap

data class SwitcherEntry(
    val packageName: String,
    val label: String,
    val icon: Drawable?,
    /** null = unbekannt (ohne ADB) */
    val isRunning: Boolean?,
    val canClose: Boolean,
    val isCurrent: Boolean,
)

/**
 * Wechsler-Oberfläche, mit dem Steuerkreuz bedienbar:
 *  ◀ ▶  App wählen · OK  wechseln · ▼  "Schließen" · Zurück  Wechsler zu
 */
@Composable
fun SwitcherScreen(
    loadEntries: suspend () -> List<SwitcherEntry>,
    adbConnected: Boolean,
    onOpen: (String) -> Unit,
    onClose: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val entries = remember { mutableStateListOf<SwitcherEntry>() }
    var loaded by remember { mutableStateOf(false) }
    val firstFocus = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        entries.addAll(loadEntries())
        loaded = true
    }
    LaunchedEffect(loaded) {
        if (loaded && entries.isNotEmpty()) runCatching { firstFocus.requestFocus() }
    }

    MaterialTheme(colorScheme = darkColorScheme()) {
        // "Zurück" wird im Overlay-Fenster selbst abgefangen (SwitcherOverlay)
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Apps", style = MaterialTheme.typography.headlineMedium, color = Color.White)
                Spacer(Modifier.height(24.dp))
                when {
                    !loaded -> Text("Lade …", color = Color.White)
                    entries.isEmpty() -> {
                        Text("Keine offenen Apps", color = Color.White)
                        Spacer(Modifier.height(16.dp))
                        OutlinedButton(onClick = onDismiss, modifier = Modifier.focusRequester(firstFocus)) {
                            Text("Schließen")
                        }
                        LaunchedEffect(Unit) { runCatching { firstFocus.requestFocus() } }
                    }
                    else -> LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(20.dp),
                        contentPadding = PaddingValues(horizontal = 48.dp),
                    ) {
                        items(entries, key = { it.packageName }) { entry ->
                            AppCard(
                                entry = entry,
                                modifier = if (entry == entries.first()) Modifier.focusRequester(firstFocus) else Modifier,
                                onOpen = { onOpen(entry.packageName) },
                                onClose = {
                                    onClose(entry.packageName)
                                    entries.remove(entry)
                                    if (entries.isEmpty()) onDismiss()
                                },
                            )
                        }
                    }
                }
                Spacer(Modifier.height(24.dp))
                Text(
                    if (adbConnected) "OK = wechseln · ▼ = schließen · Zurück = abbrechen"
                    else "Ohne ADB-Verbindung: Liste zeigt zuletzt benutzte Apps, Schließen nur eingeschränkt",
                    color = Color.White.copy(alpha = 0.7f),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}

@Composable
private fun AppCard(
    entry: SwitcherEntry,
    modifier: Modifier,
    onOpen: () -> Unit,
    onClose: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()

    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(200.dp)) {
        Surface(
            onClick = onOpen,
            interactionSource = interaction,
            shape = RoundedCornerShape(16.dp),
            color = if (focused) Color(0xFF2D6CDF) else Color(0xFF2A2A2E),
            border = if (focused) BorderStroke(3.dp, Color.White) else null,
            modifier = modifier.scale(if (focused) 1.08f else 1f),
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.padding(16.dp).fillMaxWidth(),
            ) {
                val bitmap = remember(entry.packageName) {
                    entry.icon?.let { d ->
                        runCatching {
                            val w = d.intrinsicWidth.takeIf { it > 0 } ?: 160
                            val h = d.intrinsicHeight.takeIf { it > 0 } ?: 160
                            d.toBitmap(w, h).asImageBitmap()
                        }.getOrNull()
                    }
                }
                Box(Modifier.size(width = 160.dp, height = 90.dp), contentAlignment = Alignment.Center) {
                    if (bitmap != null) Image(bitmap, contentDescription = null, modifier = Modifier.fillMaxSize())
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    entry.label,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                )
                val status = when {
                    entry.isCurrent -> "aktuell"
                    entry.isRunning == true -> "läuft"
                    else -> " "
                }
                Text(status, color = Color.White.copy(alpha = 0.6f), style = MaterialTheme.typography.labelSmall)
            }
        }
        Spacer(Modifier.height(10.dp))
        if (entry.canClose) {
            OutlinedButton(onClick = onClose) { Text("Schließen", color = Color.White) }
        } else {
            Text(
                "System",
                color = Color.White.copy(alpha = 0.5f),
                modifier = Modifier.background(Color.Transparent).padding(vertical = 12.dp),
            )
        }
    }
}

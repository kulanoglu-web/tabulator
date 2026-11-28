# Tabulator

App-Wechsler, App-Schließen und Tastenbelegung für Android-TV (und Handys).
Kotlin · Jetpack Compose · minSdk 26 · eigene ADB-Verbindung über `libadb-android`.

> **Stand:** Projektgerüst v0.1. Der Code wurde **noch nicht kompiliert**, weil in der
> Umgebung, in der er entstanden ist, weder das Android-SDK noch die Google-Repositories
> erreichbar waren. Erster Schritt: in Android Studio öffnen und bauen (siehe unten).

## Funktionen

| Funktion | ohne ADB | mit eigener ADB-Verbindung |
|---|---|---|
| Wechsler (Overlay, Steuerkreuz) | zuletzt benutzte Apps | nur **laufende** Apps (`ps`) |
| App schließen | nur Hintergrundprozesse, App kann neu starten | `am force-stop` |
| Geschlossen bleiben | – | Hintergrundsperre (appops + Standby-Bucket) |
| Tasten neu belegen (kurz/lang/doppelt) | ja | ja, und unbelegte Drückarten behalten ihre normale Funktion (`input keyevent`) |
| Standard wiederherstellen | pro Taste / alle | pro Taste / alle |

### Kategorien beim Schließen (`AppRepository.category`)
- **CRITICAL** – wird nie angefasst: Launcher, System-UI, Einstellungen, Tastatur, Play-Dienste, TV-Eingänge, Tabulator selbst.
- **SYSTEM** – vorinstallierte Apps (z. B. YouTube auf vielen TVs): werden beendet, aber **nicht** dauerhaft gesperrt.
- **USER** – normale Apps: werden beendet und bleiben im Hintergrund gesperrt, bis man sie unter „Apps → Freigeben“ entsperrt. Öffnet der Nutzer sie selbst, laufen sie im Vordergrund ganz normal.

## Einrichtungsassistent (für normale Nutzer)

Beim ersten Start führt `ui/SetupWizard.kt` in einfacher Sprache durch die Einrichtung. Jede Sekunde prüft er, was schon eingeschaltet ist, und geht dann selbst zum nächsten Schritt weiter:

1. **Willkommen**: Was die App kann.
2. **Tabulator einschalten** (Bedienungshilfe): Der Assistent öffnet die Einstellungen direkt und erklärt die Android-Warnung.
3. **Taste für den App-Wechsler**: Taste drücken, dann die Drückart wählen. Empfohlen ist „lang drücken“, weil die Taste dann kurz gedrückt normal funktioniert.
4. **„Apps wirklich schließen?“**: Optional, man kann auch „Später“ wählen.
   - Entwickleroptionen freischalten (der Assistent öffnet die Geräteinfo, man drückt 7× auf „Build“)
   - Freigabe einschalten (der Assistent öffnet die Entwickleroptionen)
   - Verbinden: Der Assistent erklärt die Rückfrage „USB-Debugging zulassen?“ bzw. die automatische Kopplung und zeigt Hilfe, wenn es nicht klappt.
5. **Fertig**: Zusammenfassung. Unter „Einrichtung“ lässt sich der Assistent jederzeit erneut starten.

Kommt die Verbindung nach einem Neustart nicht zurück, zeigt die App einen verständlichen Hinweis.

## Einrichtung auf dem Gerät (technisch)

1. Entwickleroptionen freischalten (Einstellungen → Info → 7× auf „Build“).
2. Einen der beiden Wege einschalten:
   - **„ADB über Netzwerk“ / „Netzwerk-Debugging“** (viele TVs, Fire TV): In Tabulator auf „Verbinden“ drücken und im Systemdialog „Immer zulassen“ bestätigen. Das ist der einfachste Weg.
   - **„Kabelloses Debugging“** (Android 11+): Zuerst die Bedienungshilfe „Tabulator“ einschalten, dann in Tabulator „Automatisch koppeln“ wählen und den Dialog „Mit Kopplungscode koppeln“ öffnen. Tabulator liest den Code vom Bildschirm und koppelt selbst. Das ist nötig, weil der Code verfällt, sobald der Dialog geschlossen wird.
3. Nach der ersten Verbindung erteilt sich die App selbst `WRITE_SECURE_SETTINGS` und Usage-Stats und aktiviert die Bedienungshilfe.
4. **Nach einem Neustart** verbindet der Dienst sich selbst neu und schaltet dabei „Kabelloses Debugging“ über `WRITE_SECURE_SETTINGS` wieder ein. Eine neue Kopplung ist nicht nötig. Bekannte Einschränkung: Unter Android 11–12 kann das System nach jedem Neustart erneut eine Bestätigung für das WLAN verlangen.

## Aufbau

```
app/src/main/java/de/smartandroid/tabulator/
├─ TabulatorApp.kt                 Service-Locator
├─ adb/
│  ├─ TabulatorAdbConnectionManager  ADB-Identität (RSA-Schlüssel + Zertifikat, dauerhaft gespeichert)
│  └─ AdbManager                     Verbinden (5555 → TLS/mDNS), Koppeln, exec(), Selbst-Rechte, Auto-Reconnect
├─ apps/
│  ├─ AppRepository                  startbare Apps, Kategorien, Schutzliste
│  ├─ AppController                  wechseln, schließen, freigeben, sperren (pm suspend), laufende Apps
│  ├─ ClosedAppsStore                Liste „geschlossen halten“
│  └─ RecentsTracker                 zuletzt benutzt (Fensterwechsel + UsageStats)
├─ keys/
│  ├─ KeyModel                       Aktionen, Drückarten, Bindings
│  ├─ KeyMapStore                    Speicher + Zurücksetzen
│  └─ KeyEventProcessor              kurz/lang/doppelt, Lernmodus, Nachsenden
├─ service/
│  ├─ TabulatorAccessibilityService  Tasten, Vordergrund-App, Aktionen, Reconnect
│  ├─ SwitcherOverlay                Wechsler als TYPE_ACCESSIBILITY_OVERLAY (Compose)
│  └─ PairingAssistant               liest den Kopplungscode aus den Einstellungen
└─ ui/
   ├─ MainActivity                   Einrichtung · Tasten · Apps
   ├─ SetupWizard                    Einrichtungsassistent (erster Start)
   └─ SwitcherScreen                 Wechsler-Oberfläche
```

## Bauen

1. Ordner in Android Studio öffnen. Android Studio legt den Gradle-Wrapper selbst an; alternativ `gradle wrapper` ausführen.
2. `./gradlew assembleDebug`, dann installieren: `adb install app/build/outputs/apk/debug/app-debug.apk`.
3. Abhängigkeiten: `libadb-android 3.1.1` (JitPack), `conscrypt-android 2.5.3` (TLS 1.3 für die Kopplung), `bcpkix 1.81` (Zertifikat).

## Bekannte Grenzen
- Nicht abfangbar sind auf vielen Geräten die Power-Taste, oft die Home-Taste, die Assistant-/Mikrofontaste und Hersteller-Tasten (Netflix, Prime …). Das hängt von der Firmware ab.
- In Tabulator selbst werden Tasten nie umgeleitet. So kann man sich nicht aussperren.
- Ein offener ADB-Zugang ist ein Sicherheitsrisiko im Netzwerk. Kabelloses Debugging braucht zwar eine Kopplung, und „ADB über Netzwerk“ fragt bei jedem neuen Schlüssel nach. Trotzdem sollten Nutzer das wissen.
- Play Store: Google prüft Apps mit `AccessibilityService` streng. Für den Anfang ist Sideload/APK einfacher.

## Nächste Schritte
- [ ] Bauen und auf echtem TV testen (Google TV, Fire TV, Philips/Sony)
- [ ] Wechsler: Animationen, `androidx.tv:tv-material` für TV-typischen Fokus-Stil
- [ ] Strings nach `strings.xml` auslagern (Mehrsprachigkeit)
- [ ] Kopplungs-Assistent an Hersteller-Einstellungen anpassen (Paketnamen, Textlayout)
- [ ] Optional: Hintergrund-Neustarts gesperrter Apps erkennen und erneut beenden

# clearpass 1.0 (MVP) – Bauplan im Überblick

Stand 24.12.2026. Grundlage: `clearpass-funktionen.md` und `clearpass-entscheidungen.md` im Projektordner, dazu [GLOSSARY.md](../../../GLOSSARY.md) und die [ADRs](../../adr).

Das MVP wird in fünf Teilen gebaut. Jeder Teil ist für sich testbar und bekommt einen eigenen genauen Plan. Der Plan für einen Teil entsteht erst, wenn der vorige fertig ist, damit er auf dem echten Code aufbaut.

| Teil | Ergebnis | Plan |
| --- | --- | --- |
| 1 Tresorkern | Öffnen, ändern, zusammenführen und sicher speichern, ohne Oberfläche, mit Tests auf dem PC | [Teil 1](2026-12-23-mvp-teil-1-tresorkern.md) |
| 2 App | Die App ist benutzbar: Tresor anlegen oder öffnen, Einträge und Ordner verwalten, sperren, kopieren. Gebaut am 24.12.2026, offen sind die Proben mit echten Cloud-Apps und Timos Test | [Teil 2](2026-12-24-mvp-teil-2-app.md) |
| 3 Ausfüllen | Autofill in Apps und Chrome, Speichern nach der Anmeldung | [Bauplan](2026-12-31-mvp-teil-3-ausfuellen.md) |
| 4 Import | Übernahme aus Bitwarden, Chrome und Firefox | [Bauplan](2026-12-31-mvp-teil-4-import.md) |
| 5 Veröffentlichung | 15 weitere Sprachen, Selbstprüfung, Play Store | folgt |

Teil 3 und 4 hängen nicht voneinander ab. Nach Teil 2 testet Timo zum ersten Mal selbst, mit einem Test-Tresor.

## Am 23.12.2026 mit Timo geklärt

- **Unbekannte Daten im Tresor:** Vor dem ersten Speichern warnen, was verloren geht. Gespeichert wird nur nach Zustimmung.
- **Sicherungskopien:** Die letzten 10 liegen immer in der App. Zusätzlich kann der Nutzer einen eigenen Ordner wählen.
- **Import:** Was 1.0 noch nicht anzeigt, wird im Eintrag mitgespeichert, mit Hinweis nach dem Import.
- **Autofill in Apps:** Beim ersten Mal ordnet der Nutzer die App selbst einem Eintrag zu. clearpass merkt sich Paketname und Signatur.

## Am 24.12.2026 mit Timo ergänzt

Nach einem Vergleich mit Bitwarden, Keepass2Android und KeePassDX kamen ins MVP: Bildschirmschutz und „Datei neu auswählen“ (Teil 2), Vorschläge in der Tastatur, „Hier nie ausfüllen“, App-Zuordnung wie bei KeePassDX und eine Einrichtungshilfe (Teil 3).

## Teil 2: App

- Einstieg: neuen Tresor anlegen (mit dem deutlichen Hinweis, dass ein vergessenes Hauptpasswort den Tresor verloren macht) oder einen vorhandenen wählen, über Androids Dateiauswahl mit dauerhaftem Zugriff.
- `SafVaultFile` setzt `VaultFile` aus Teil 1 um. **Zuerst bauen und mit Koofr und Nextcloud im Emulator prüfen:** Kommt die geschriebene Datei an? Liest die App danach den neuen Stand? Was passiert offline? Konten dafür legt Timo an oder gibt sie frei.
- Bildschirme: Entsperren, Liste mit Ordnern und Suche, Eintrag ansehen und bearbeiten, Verlauf, Papierkorb, Generator, Sicherungskopien, Einstellungen, Hinweise nach dem Zusammenführen, Lizenztexte.
- Fingerabdruck: `BiometricPrompt` mit `BIOMETRIC_STRONG` und einem Schlüssel im Android-Keystore, der bei neu angelernten Fingern ungültig wird. Hauptpasswort nach jedem Neustart und alle 14 Tage.
- Sperre: 1 Minute nach dem Verlassen, sofort bei ausgeschaltetem Bildschirm, nach 5 Minuten Nichtstun; einstellbar.
- Zwischenablage: nach 30 Sekunden leer, einstellbar; Inhalt als vertraulich markiert (`ClipDescription.EXTRA_IS_SENSITIVE`).
- Langsamer Tresor: einmaliges Angebot, ihn schneller einzustellen, mit Erklärung.
- Bildschirmschutz: keine Bildschirmfotos, keine Vorschau in der App-Übersicht (`FLAG_SECURE`).
- Verlorener Dateizugriff: Entzieht die Cloud-App den Zugriff, zeigt die App den letzten Stand vom Gerät und den Knopf „Datei neu auswählen“. Der Fingerabdruck bleibt eingerichtet, er darf also nicht an der Adresse der Datei hängen.

## Teil 3: Ausfüllen

- `AutofillService` für Benutzername und Passwort. Ist der Tresor gesperrt, erscheint zuerst das Entsperren.
- **Websites:** Die Adresse zählt nur, wenn sie von einem bekannten Browser kommt (Paketname und Signatur auf fester Liste). Ein Eintrag passt, wenn der Host gleich ist (ohne `www.`) oder eine Unterdomain davon. `bank.example.evil.com` passt nie zu `bank.example`. Unverschlüsselte Seiten (`http`) nur nach Rückfrage.
- **Apps:** Zuordnung wie oben geklärt, gespeichert im Eintrag, damit sie auf einem neuen Handy erhalten bleibt.
- App-Zuordnungen stehen im Feld `AndroidApp`, weitere in `AndroidApp_1` und so weiter, wie bei KeePassDX. Die Signatur speichert clearpass zusätzlich. Fehlt sie, zum Beispiel bei einer Zuordnung aus KeePassDX, bestätigt der Nutzer die App einmal.
- Vorschläge in der Tastatur ab Android 11, wenn die Tastatur es kann, sonst als Popup.
- „Hier nie ausfüllen“ für einzelne Apps und Websites, in den Einstellungen wieder änderbar.
- Einrichtungshilfe: prüft, ob clearpass als Autofill-Dienst aktiv ist, und führt zur nötigen Einstellung in Chrome.
- Speichern anbieten, wenn ein Passwort neu ist oder sich geändert hat.
- Prüfen: Chrome mit eingeschaltetem „Autofill mit einem anderen Dienst“, Firefox (nicht belegt, ob es geht), drei Apps und eine Test-App mit gleichem Namen, aber anderer Signatur.
- Bei jedem neuen Browser auf der Liste die Signatur aus dem Play Store nachprüfen.

## Teil 4: Import

- Bitwarden (JSON, unverschlüsselt), Chrome (CSV), Firefox (CSV). Vorschau mit Anzahl vor dem Übernehmen.
- Einmalcodes kommen als Feld `otp` in den Eintrag, wie bei KeePassXC. Karten, Ausweise und eigene Felder werden zu Feldern.
- Doppelte (gleiche Adresse, gleicher Benutzername, gleiches Passwort) werden erkannt und nur einmal übernommen.
- Danach daran erinnern, die unverschlüsselte Exportdatei zu löschen.

## Teil 5: Veröffentlichung

- 15 weitere Sprachen, sobald die Texte feststehen; Arabisch von rechts nach links prüfen.
- Selbstprüfung nach OWASP MASVS und Code-Scan. Texte dürfen nicht „unabhängig geprüft“ sagen.
- Im gebauten Paket prüfen, dass `android.permission.INTERNET` fehlt.
- Play Store, Datenschutzerklärung, Seite `clearapps.eu/clearpass`.

## Nicht im MVP

Alles aus der Prio-Liste in `clearpass-funktionen.md`, vor allem Einmalcodes anzeigen, Schlüsseldatei, Passkeys und mehrere Tresore. Verlangt ein Tresor eine Schlüsseldatei, lässt er sich in 1.0 nicht öffnen. Die Fehlermeldung nennt das als möglichen Grund.

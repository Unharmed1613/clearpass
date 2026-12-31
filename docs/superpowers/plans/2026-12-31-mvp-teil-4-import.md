# clearpass MVP Teil 4 (Import) – Umsetzungsplan

**Ziel:** Einträge aus den Exportdateien von Bitwarden (JSON, unverschlüsselt), Chrome (CSV) und Firefox (CSV) übernehmen, ohne dass etwas verloren geht.

**Aufbau:** Einlesen, Doppelte erkennen und Übernehmen sind reine Funktionen im Paket `importing` und laufen im Test auf dem PC. `ImportScreen` wählt die Datei, zeigt die Vorschau und erinnert ans Löschen.

**Spec:** Teil 4 im [Überblick](2026-12-23-mvp-ueberblick.md).

## In diesem Plan festgelegt (Timo kann widersprechen)

| Frage | Festlegung | Grund |
| --- | --- | --- |
| Ordner | Bitwarden-Ordner werden übernommen („A/B“ wird B in A), vorhandene gleichen Namens genutzt. Alles andere kommt nach ganz oben. | So liegt es auch in Bitwarden |
| Doppelte | Gleicher Host, Benutzername und gleiches Passwort. Hat der neue Eintrag aber Notizen oder Felder, die im Tresor fehlen, wird er übernommen. | Einmalcodes und Notizen gehen nicht verloren |
| Weitere Adressen | Felder `KP2A_URL`, `KP2A_URL_1` … Auch sie zählen beim Ausfüllen. | So machen es KeePassXC und Keepass2Android |
| Apps | `androidapp://` und `android://` werden verknüpfte Apps ohne Signatur. Beim ersten Ausfüllen wird gefragt. | Regel aus Teil 3 |
| Alte Passwörter | Kommen in den Verlauf des Eintrags | Nichts geht verloren |
| Passkeys | Als verdecktes Feld aufbewahrt, noch nicht nutzbar | Wie andere Daten, die 1.0 nicht anzeigt |
| Papierkorb von Bitwarden | Wird nicht übernommen | Ist gelöscht |
| JSON | `kotlinx.serialization` (Apache 2.0), dessen Kern schon in der App ist | Kein eigener Parser |

## Sicherheitsregeln

1. Der Inhalt der Datei bleibt nur im Arbeitsspeicher und ist nach dem Sperren oder Verlassen des Bildschirms weg.
2. Passwörter, Einmalcodes, Kartennummern, Prüfziffern, Ausweisnummern, Schlüssel und versteckte Felder werden im Tresor als geschützt markiert.
3. Fehlermeldungen enthalten nie Inhalte der Datei.
4. Felder aus der Datei können keine App-Verknüpfung vortäuschen.

## Aufgaben

- [x] 1 Exportdateien einlesen (PC-Tests)
- [x] 2 Doppelte erkennen, übernehmen (PC-Tests)
- [x] 3 Bildschirm mit Auswahl, Vorschau, Ergebnis (Gerätetests)
- [x] 4 Prüfen auf `emulator-5582` mit erfundenen Dateien, hell und dunkel

# clearpass MVP Backup – Umsetzungsplan

**Ziel:** Geht das Handy oder die Tresordatei verloren, gibt es eine Kopie, die sich ohne Umwege wiederherstellen lässt.

**Spec:** `clearpass-backup-entwurf.md` vom 24.12.2026, von Timo freigegeben. Cloud-Code nach dem Vorbild von clearhabits (`cloud-backup`).

## In diesem Plan festgelegt (Timo kann widersprechen)

| Frage | Festlegung | Grund |
| --- | --- | --- |
| Welcher Stand | Der zuletzt in der Tresordatei bestätigte Stand, nicht die Sicherungskopien auf dem Gerät | Die Kopien halten den Stand **vor** dem Speichern fest, es fehlte immer die letzte Änderung |
| Export | Der neueste Stand auf dem Gerät, auch wenn er die Tresordatei noch nicht erreicht hat | Ein Export soll nichts auslassen |
| Wiederherstellen | Die Bytes der Kopie werden unverändert in die neue Datei geschrieben | So bleibt auch erhalten, was clearpass nicht kennt |
| Zeitplan | JobScheduler wie in clearhabits, nicht WorkManager | Keine weitere Bibliothek, dort mit echten Konten erprobt |
| Dateiname | `clearpass-backup-<Zeit>-<Kennung>.kdbx`, Kennung je Tresor und Installation | Ein zweites Gerät löscht nie die Kopien des ersten |
| Google Drive | `drive.file`, sichtbarer Ordner „clearpass“ | Entwurf |
| Google-Backup | Kein eigener `BackupAgent`, anders als im Entwurf: Die Regeln lassen nur einen Ordner zu, und die Datei darin gibt es nur bei eingeschaltetem Schalter | Gleiche Wirkung, weniger Code, der versagen kann |
| Dienst ohne Registrierung | Erscheint nicht in der App | Regel aus der Vorlage |

## Sicherheitsregeln

1. Nur verschlüsselte Tresordateien verlassen das Gerät. Es gibt keinen Weg, auf dem ein entschlüsselter Tresor zum Netzcode kommt.
2. `HttpsTransport` ist der einzige Weg ins Netz und erlaubt nur die Adressen der drei Dienste. Ohne verbundenen Dienst gibt es keine Verbindung.
3. Zugangsdaten liegen verschlüsselt mit einem Schlüssel aus dem Keystore, außerhalb jedes Backups, und stehen in keiner Meldung und keinem Protokoll.
4. Wiederherstellen schreibt immer in eine neue, leere Datei.
5. „Gesichert“ steht erst da, wenn der Dienst Größe und, wo möglich, Prüfsumme bestätigt hat. Erst dann werden alte Kopien gelöscht, und nur eigene.
6. Ein Fehler beim Hochladen hält das Speichern nie auf.

## Aufgaben

- [x] 1 Export als Datei
- [x] 2 Wiederherstellen aus einer Datei beim Einrichten
- [x] 3 Google-Backup von Android, ab Werk aus
- [x] 4 Gemeinsame Cloud-Schnittstelle und drei Dienste gegen nachgebaute Antworten
- [x] 5 Verbinden, Sichern, Wiederherstellen und Trennen in der App
- [x] 6 ADR 0005 ersetzt ADR 0002, Texte „keine Internet-Berechtigung“ anpassen
- [x] 7 Prüfen auf `emulator-5582`, auch Androids Backup und Rückholung mit dem lokalen Transport
- [ ] 8 Echte Anmeldung (braucht Timos Registrierungen und Testkonten)

Offen für die Gesamtprüfung: `SecretClipboardTest`. Der Emulator teilt sich die Zwischenablage mit dem PC, deshalb stören sich beide. Nur auf einem Gerät ohne diese Verbindung laufen lassen.

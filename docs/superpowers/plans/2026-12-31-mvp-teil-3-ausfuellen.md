# clearpass MVP Teil 3 (Ausfüllen) – Umsetzungsplan

**Ziel:** clearpass füllt Benutzername und Passwort in Apps und in Browsern aus und bietet an, neue oder geänderte Passwörter zu speichern.

**Aufbau:** Alle Entscheidungen (Welches Feld ist was? Wer fragt? Welcher Eintrag passt?) sind reine Funktionen im Paket `autofill` ohne Android-Klassen und laufen im Test auf dem PC. `ClearPassAutofillService` übersetzt nur zwischen Android und diesen Funktionen. Entsperren, Auswählen, Nachfragen und Speichern passieren in einer eigenen `AutofillActivity`, die dieselbe `VaultSession` nutzt wie die App.

**Spec:** Teil 3 im [Überblick](2026-12-23-mvp-ueberblick.md). Alle Vorgaben aus [Teil 1](2026-12-23-mvp-teil-1-tresorkern.md) und [Teil 2](2026-12-24-mvp-teil-2-app.md) gelten weiter.

## Sicherheitsregeln

1. Der Paketname kommt aus `AssistStructure.activityComponent` (von Android geprüft), die Signatur vom `PackageManager`. Ist die Signatur nicht lesbar, wird nichts angeboten.
2. Eine Webadresse zählt nur, wenn Paketname **und** Signatur auf der festen Browserliste stehen. Jede andere App mit Webadresse gilt als App.
3. Es zählt die Adresse der Felder selbst (Rahmen in Seiten), und alle gefüllten Felder haben dieselbe.
4. Eine App bekommt nur etwas, wenn Paketname und Signatur im Eintrag stehen. Steht dort eine andere Signatur, wird gewarnt und nichts gefüllt, auch nicht nach Auswahl von Hand.
5. `http` oder unbekanntes Schema: immer erst nachfragen.
6. Passwörter stehen nie in Intents, Protokollen oder gespeichertem Zustand. Einzige Ausnahme ist das Ergebnis `EXTRA_AUTHENTICATION_RESULT`, das über die auszufüllende App an Android zurückgeht. Es enthält deshalb nur, was diese App bekommen darf. Zu speichernde Eingaben liegen nur im Arbeitsspeicher und werden nach dem Speichern oder Abbrechen vergessen.
7. Vor jedem Zugriff prüft der Dienst mit `autoLock.check()`, ob die Sperrzeit abgelaufen ist.
8. Aufträge an die `AutofillActivity` sind unveränderbar (`FLAG_IMMUTABLE`): Android reicht sie an die auszufüllende App weiter, die sonst eine Website vortäuschen könnte. Vorschläge enthalten nie das Passwort selbst.
9. Unter Adressen, wo jeder eine Seite bekommt (`github.io`, `co.uk`, Public Suffix List), passt nur derselbe Host. Beim Speichern ersetzt eine Unterdomain nie ungefragt ein Passwort.
10. clearpass füllt sich nie selbst aus. Keine Berechtigung `INTERNET`, keine `QUERY_ALL_PACKAGES`, keine Bedienungshilfen.

## In diesem Plan festgelegt (Timo kann widersprechen)

| Frage | Festlegung | Grund |
| --- | --- | --- |
| Tresor gesperrt | Ein Vorschlag „clearpass entsperren“. Danach wird bei genau einem passenden Eintrag sofort gefüllt. | Ein Tipp weniger |
| Kein Eintrag passt | Vorschlag „In clearpass suchen“. Bei Websites wird nach Rückfrage einmal gefüllt und nichts gemerkt, bei Apps wird die Zuordnung gespeichert. | Schutz vor nachgemachten Seiten |
| Signatur im Eintrag | Feld `AndroidApp Signature` (`_1` …), SHA-256 mit Doppelpunkten, mehrere mit `##SIG##` getrennt | So schreibt es KeePassDX, die Zuordnung gilt dann in beiden Apps |
| Browserliste | Aus Googles Liste vertrauenswürdiger Browser (`gstatic.com/gpm-passkeys-privileged-apps/apps.json`, Stand 31.12.2026) | Amtliche Quelle; Chrome wird zusätzlich im Emulator verglichen |
| Speichern | Android fragt. Gleicher Benutzername beim passenden Eintrag: Passwort ersetzen, alte Fassung im Verlauf. Sonst neuer Eintrag. Mehrdeutig: auswählen. | Nichts geht verloren |
| Alter Chrome (vor 135) | Nicht unterstützt | Der Kompatibilitätsmodus liest die Adresszeile und ist abgeschafft |

## Dateien

| Datei | Aufgabe |
| --- | --- |
| `autofill/WebHost.kt` | Host aus einer Adresse, Vergleich |
| `autofill/KnownBrowsers.kt` | Feste Liste, Paketname und Signatur |
| `autofill/AppLinks.kt` | Felder `AndroidApp*` lesen, schreiben, entfernen |
| `autofill/FillTarget.kt` | Wer fragt (Website oder App), passende Einträge |
| `autofill/LoginForm.kt` | Felder erkennen |
| `autofill/SaveLogin.kt` | Was beim Speichern passiert |
| `autofill/ClearPassAutofillService.kt`, `Suggestions.kt` | Android-Dienst, Vorschläge im Popup und in der Tastatur |
| `autofill/AutofillActivity.kt`, `ui/autofill/*` | Entsperren, Auswählen, Nachfragen, Speichern |
| `ui/settings/AutofillScreen.kt` | Einrichtungshilfe, Liste „Hier nie ausfüllen“ |
| `fillprobe/` | Kleine Test-App mit Anmeldefeldern, nie Teil der Veröffentlichung |

## Aufgaben

- [x] 1 Zuordnung: Host, Browserliste, App-Felder, passende Einträge (PC-Tests)
- [x] 2 Felderkennung und Speicherregeln (PC-Tests)
- [x] 3 Einstellung `neverFill`, Dienst, Vorschläge
- [x] 4 `AutofillActivity`: entsperren, auswählen, nachfragen, speichern
- [x] 5 Einrichtungshilfe, Liste „nie ausfüllen“, verknüpfte Apps im Eintrag
- [x] 6 Geprüft auf `emulator-5582`: Chrome, Test-App (Views), clearmail (Compose), gefälschte App mit gleichem Namen und anderer Signatur, Popup und Vorschläge in der Tastatur. Am 02.01.2027 in einem eigenen Emulator nachgeholt: Firefox 162 und Chrome 159 (ausfüllen, neue Anmeldung speichern), Hinweis bei zu altem Chrome, `SecretClipboardTest`. Eine fremde dritte App ist nicht geprüft.

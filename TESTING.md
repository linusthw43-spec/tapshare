# TESTING – Prüfung auf echten Geräten

Die CI prüft nur, dass die App **kompiliert** und eine APK entsteht. NFC-Handshake und
Nearby-Übertragung lassen sich nur mit zwei echten Handys testen. Testgeräte: **Samsung Galaxy S26**
und **Samsung Galaxy S23 Ultra**.

Ergebnisse bitte pro Version in der Tabelle am Ende eintragen (✅ / ❌ + Notiz).

## Vorbereitung

1. Neueste APK aus dem Release auf **beide** Handys laden und installieren
   (Einstellungen → „Installation unbekannter Apps“ für Browser/Dateien erlauben).
2. Auf beiden Handys: **NFC an**, **Bluetooth an**, **WLAN an** (WLAN muss nicht verbunden sein).
3. TapShare auf beiden Handys öffnen und alle Berechtigungen („Geräte in der Nähe“, Standort) erlauben.
4. Optional für Logs: USB-Debugging an, `adb logcat -s TapShare NearbyConnections`.

## 1. Basis (v0.1.0)

| # | Schritt | Erwartung |
| --- | --- | --- |
| 1.1 | App auf beiden Handys öffnen, Bildschirm entsperrt lassen | Statuskarte „Halte die Rückseite …“ |
| 1.2 | Auf Handy A eine kleine Datei (Foto, < 5 MB) hinzufügen | Datei erscheint unter „Zu senden“ |
| 1.3 | Rückseiten aneinanderhalten (NFC-Antennen liegen beim Galaxy etwa in der Mitte der Rückseite) | Innerhalb von ~2 s: Vibration und „Verbinde mit …“ mit dem Gerätenamen des anderen Handys, auf **beiden** Geräten |
| 1.4 | Auf beiden Handys denselben Code prüfen und „Code stimmt“ tippen (siehe 4.x) | Beide zeigen „Verbunden mit …“; auf B erscheint der Annehmen/Ablehnen-Dialog (siehe 2.x) → „Annehmen“ |
| 1.5 | Übertragung beenden lassen | A: „gesendet“; B: „gespeichert“, Datei liegt in `Download/TapShare` (App „Eigene Dateien“) |
| 1.6 | Auf B den Eintrag antippen | Datei öffnet sich |
| 1.7 | Große Datei (Video > 500 MB) senden, Zeit stoppen | Fortschrittsbalken läuft; Tempo deutlich über Bluetooth-Niveau (Ziel: > 10 MB/s) – gemessene Zeit notieren |
| 1.8 | Beide Richtungen: B hat ebenfalls Dateien in der Liste, dann verbinden | Beide senden gleichzeitig, beide speichern |
| 1.9 | „Trennen“ tippen, Handys noch 3 s aneinander lassen | Kein sofortiges Neuverbinden (3 s Sperre), danach wieder möglich |
| 1.10 | Während Übertragung ein Handy weit weg tragen bzw. App schließen | Anderes Handy meldet „Verbindung abgebrochen …“, Eintrag „fehlgeschlagen“ |
| 1.11 | Nur auf **einem** Handy TapShare öffnen, an das andere (gesperrt oder App zu) halten | Keine Verbindung, kein Absturz; anderes Handy zeigt höchstens Samsungs NFC-Hinweis |
| 1.12 | Handshake-Rollen: Versuch 1.3 zehnmal wiederholen | Klappt jedes Mal in < 3 s (Anzahl Fehlversuche notieren) |
| 1.13 | Samsung Wallet / Google Wallet als Standard-Zahl-App aktiv lassen | TapShare-Handshake funktioniert trotzdem (AID-Kategorie „other“) |

### Bekannte Risiken, auf die besonders zu achten ist

- **Reader-Mode-Wechsel:** Samsung-Geräte könnten beim schnellen Ein-/Ausschalten des Reader-Modus
  ruckeln oder Töne/Toasts zeigen. Falls ja: Notiz, welches Gerät.
- **HCE-Routing:** Wenn das Lesen nie klappt, in *Einstellungen → Verbindungen → NFC und kontaktlose
  Zahlungen → Andere* prüfen, ob TapShare auftaucht.
- **Berechtigungen:** Falls Nearby mit „Berechtigung fehlt“ abbricht, obwohl alles erlaubt ist,
  Fehlermeldung (Code in Klammern) notieren.

## 2. Annehmen / Ablehnen

| # | Schritt | Erwartung |
| --- | --- | --- |
| 2.1 | A sendet 3 Dateien an B | B zeigt Bottom-Sheet mit allen 3 Namen und Größen sowie Gesamtgröße |
| 2.2 | B tippt „Ablehnen“ | Nichts wird gespeichert; A zeigt bei allen „abgelehnt“ |
| 2.3 | Auf A die Dateien erneut hinzufügen und senden, B tippt „Annehmen“ | Übertragung startet erst jetzt; Dateien landen in `Download/TapShare` |
| 2.4 | Bottom-Sheet per Wischen nach unten schließen | Wird wie „Ablehnen“ behandelt |

## 3. Teilen-Menü

| # | Schritt | Erwartung |
| --- | --- | --- |
| 3.1 | Galerie → Foto → Teilen | „Teilen mit TapShare“ erscheint in der Liste |
| 3.2 | Auswählen | TapShare öffnet sich, Foto steht in „Zu senden“ |
| 3.3 | Galerie → mehrere Fotos markieren → Teilen → TapShare | Alle Fotos in der Liste |
| 3.4 | Eigene Dateien → PDF → Teilen → TapShare, während TapShare schon offen ist | Bestehendes TapShare-Fenster kommt nach vorn, Datei wird zur Liste hinzugefügt (Toast „1 Datei hinzugefügt“) |
| 3.5 | Danach normale Übertragung wie 1.3–1.5 | Klappt (Leserecht auf geteilte Datei bleibt erhalten) |
| 3.6 | Aus einer Notizen-App reinen Text teilen → TapShare | Hinweis „TapShare kann nur Dateien senden …“, kein Absturz |

## 4. Verbindungs-PIN

| # | Schritt | Erwartung |
| --- | --- | --- |
| 4.1 | Handys verbinden | Beide zeigen denselben 4-stelligen Code und die Buttons „Code stimmt“ / „Abbrechen“ |
| 4.2 | Auf nur einem Handy „Code stimmt“ | Dieses Handy zeigt „Warte auf Bestätigung …“ bis das andere bestätigt |
| 4.3 | Auf beiden bestätigen | Verbindung steht, Übertragung startet |
| 4.4 | Auf einem Handy „Abbrechen“ | Beide Handys zeigen eine verständliche Meldung, keine Verbindung |
| 4.5 | Nach dem Verbinden 60 s nichts tippen | Beide melden „Der Code wurde nicht rechtzeitig bestätigt …“ |
| 4.6 | Verbunden: Statuskarte ansehen | „Verbindungs-Code 1234“ (gleicher Code) auf beiden Handys |

## 5. Fehlermeldungen

| # | Schritt | Erwartung |
| --- | --- | --- |
| 5.1 | NFC ausschalten, App öffnen | Hinweis „NFC ist ausgeschaltet …“ mit Button „NFC einschalten“, der direkt zu den NFC-Einstellungen führt |
| 5.2 | NFC dort einschalten, zurück zur App (oder per Schnelleinstellung bei offener App) | Hinweis verschwindet ohne Neustart |
| 5.3 | Berechtigung „Geräte in der Nähe“ in den App-Einstellungen entziehen, App öffnen | Hinweis „Berechtigung fehlt: Geräte in der Nähe …“, Button „Erlauben“ zeigt den System-Dialog |
| 5.4 | Den System-Dialog zweimal ablehnen, App neu öffnen | Button heißt „Einstellungen“ und öffnet die App-Info von TapShare |
| 5.5 | Mit fehlender Berechtigung Handys aneinanderhalten | Dieses Handy: „TapShare fehlt die Berechtigung …“; anderes Handy: „Das andere Handy ist nicht bereit …“ |
| 5.6 | Bluetooth per Schnelleinstellung ausschalten | Hinweis „Bluetooth ist ausgeschaltet …“ erscheint sofort; Button öffnet Bluetooth-Einstellungen |
| 5.7 | Mit Bluetooth aus Handys aneinanderhalten | Dieses Handy: Bluetooth-Meldung; anderes Handy: „Das andere Handy ist nicht bereit …“ |
| 5.8 | WLAN ausschalten | Blauer Info-Hinweis „WLAN ist aus … sehr langsam“ mit Button zum WLAN-Panel |
| 5.9 | TapShare nur auf einem Handy offen, anderes Handy entsperrt mit geschlossener App | „Das andere Handy ist nicht bereit …“ (nicht öfter als alle 4 s) |
| 5.10 | Handy an eine Bankkarte oder an ein Handy ohne TapShare halten | „Kein TapShare-Gerät erkannt …“ |
| 5.11 | Handshake machen, dann sofort auf einem Handy die App schließen | Das andere zeigt nach ~20 s „Das andere Handy wurde nicht gefunden. Prüfe dort …“ |
| 5.12 | Während einer großen Übertragung Bluetooth und WLAN auf einem Handy ausschalten | „Die Verbindung ist abgebrochen, bevor alles übertragen war …“ |

## 6. Animationen

| # | Schritt | Erwartung |
| --- | --- | --- |
| 6.1 | App öffnen, nichts tun | Handy-Symbol mit ruhig pulsierenden Ringen, Text „Bereit“; flüssig, kein Ruckeln |
| 6.2 | Handys aneinanderhalten | Heller Schein läuft vom oberen Bildschirmrand nach unten; zweites Handy gleitet ins Bild, Ringe pulsieren schneller |
| 6.3 | PIN-Abfrage | Ziffern ploppen nacheinander auf; nach „Code stimmt“ wird der Text weich überblendet |
| 6.4 | Verbunden | Ringe verschwinden, grüner/farbiger Kreis mit gezeichnetem Haken erscheint, Karte wechselt sanft die Farbe |
| 6.5 | Große Datei senden | Fortschrittsbalken läuft gleichmäßig (keine Sprünge); bei Fertig erscheint ein Haken neben „gesendet“/„gespeichert“ |
| 6.6 | Dateien hinzufügen/entfernen, „Liste leeren“ | Einträge gleiten ein/aus statt zu springen |
| 6.7 | Einstellungen → Eingabehilfe → „Animationen entfernen“ an | App bleibt bedienbar, keine hängenden Zustände |
| 6.8 | Dunkelmodus an | Farben der Animation gut sichtbar |

## Ergebnisse

| Version | Test | S26 → S23U | S23U → S26 | Notiz |
| --- | --- | --- | --- | --- |
| v0.1.0 | 1.1–1.13 | | | |
| v0.2.0 | 2.1–2.4 | | | |
| v0.2.0 | 3.1–3.6 | | | |
| v0.2.0 | 4.1–4.6 | | | |
| v0.2.0 | 5.1–5.12 | | | |
| v0.3.0 | 6.1–6.8 | | | |

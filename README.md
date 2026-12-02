# TapShare

Android-App (Kotlin + Jetpack Compose) zum Teilen von Dateien zwischen zwei Handys – ähnlich wie
iPhone NameDrop: Handys mit den Rückseiten aneinanderhalten, NFC übernimmt den Handshake, die
eigentlichen Daten laufen über **Google Nearby Connections** (Bluetooth + WLAN-Direct, Quick-Share-Tempo).

Zielgeräte: Samsung Galaxy (getestet werden soll mit S26 und S23 Ultra), Android 10+ (minSdk 29).

## Download

Die neueste APK hängt am jeweils neuesten [Release](../../releases/latest).
Jeder Push baut außerdem eine Debug-APK als Artifact im [Actions-Tab](../../actions).

## So funktioniert es

```
 Handy A (TapShare offen)                      Handy B (TapShare offen)
 ─────────────────────────                     ─────────────────────────
 wechselt zufällig alle 250–750 ms             wechselt zufällig alle 250–750 ms
 Reader-Mode  <->  Karten-Emulation (HCE)      Reader-Mode  <->  Karten-Emulation (HCE)

        ── Handys berühren sich: einer ist gerade Reader, der andere Karte ──

 Reader:  SELECT AID F0 'TAPSHARE'  ───────────▶  TapHceService: 90 00
 Reader:  EXCHANGE [Token A, Name A] ──────────▶  TapHceService: [Token B, Name B] 90 00

        ── beide kennen jetzt beide Session-Tokens ──

 größerer Token  → startAdvertising(Name = eigener Token)
 kleinerer Token → startDiscovery() → requestConnection() an Endpoint mit Name = Token des Partners

        ── Nearby-Verbindung (P2P_POINT_TO_POINT) ──

 Sender:    OFFER  [id, Name, Größe, MIME]   ─────▶
                                             ◀─────  REPLY  [akzeptiert / abgelehnt]
 Sender:    FILE-HEADER + FILE-Payload       ─────▶  Speichern in Download/TapShare
```

## Projektstruktur

| Datei | Aufgabe |
| --- | --- |
| `app/src/main/java/de/tapshare/MainActivity.kt` | Compose-UI-Host, Reader-Mode-Wechsel, NFC-Reader-Rolle |
| `app/src/main/java/de/tapshare/nfc/TapHceService.kt` | Karten-Rolle (Host Card Emulation) |
| `app/src/main/java/de/tapshare/nfc/HandshakeProtocol.kt` | APDU-Format für den Token-Austausch |
| `app/src/main/java/de/tapshare/nearby/NearbyEngine.kt` | Nearby Connections, Verbindungsaufbau, Dateiübertragung |
| `app/src/main/java/de/tapshare/nearby/TransferProtocol.kt` | Steuer-Nachrichten (Offer/Reply/Header) als JSON |
| `app/src/main/java/de/tapshare/nearby/FileStore.kt` | Dateimetadaten lesen, Empfangenes nach `Download/TapShare` speichern |
| `app/src/main/java/de/tapshare/ui/TapShareScreen.kt` | Compose-Oberfläche |

## Bauen

```bash
./gradlew assembleDebug
# APK: app/build/outputs/apk/debug/app-debug.apk
```

Benötigt JDK 17 und das Android SDK (Plattform 35). CI: `.github/workflows/build.yml`.

## Release erstellen

Variante A – im Browser/Handy: **Actions → Build → Run workflow**, Branch `main`, bei
„Release-Tag“ z.B. `v0.1.0` eintragen → Run. Der Workflow baut die APK, legt den Tag an und
erstellt das Release mit der APK.

Variante B – per Git:

```bash
git tag v0.x.y && git push origin v0.x.y
```

In beiden Fällen hängt die APK danach am GitHub-Release.
Die APK ist mit dem Debug-Schlüssel signiert (kein Keystore im Repo).

## Testen

Viele Teile (NFC, Nearby) lassen sich nur auf echten Geräten prüfen – siehe [TESTING.md](TESTING.md).

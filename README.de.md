<p align="center">
  <img src="docs/icon.png" width="112" alt="App-Symbol von PDF → OCR">
</p>

<h1 align="center">PDF → OCR</h1>

<p align="center">
  <b>Macht aus eingescannten PDFs durchsuchbare PDFs – komplett offline auf dem Handy.</b><br>
  Tesseract 5 · 10 Sprachen · Stapelverarbeitung · Ohne Internet
</p>

<p align="center">
  <a href="LICENSE"><img alt="License: Apache-2.0" src="https://img.shields.io/badge/License-Apache--2.0-blue"></a>
  <img alt="Android 10+" src="https://img.shields.io/badge/Android-10%2B-3DDC84">
  <a href="../../releases/latest"><img alt="Version 3.0.0" src="https://img.shields.io/badge/Version-3.0.0-success"></a>
  <img alt="No internet permission" src="https://img.shields.io/badge/Internet-not%20required-lightgrey">
</p>

<p align="center">
  <a href="README.md">English</a> ·
  <a href="README.fr.md">Français</a> ·
  <b>Deutsch</b>
</p>

---

PDF → OCR legt über reine Bild-PDFs eine unsichtbare Textebene, sodass sich ihr Text durchsuchen, markieren und kopieren lässt. PDFs mit altem oder schlechtem OCR werden von ihrer bisherigen Textebene befreit und neu erkannt. Alles läuft auf dem Gerät: Die App hat keine Internet-Berechtigung, und alle Sprachmodelle sind eingebaut.

**Download:** Die APK liegt auf der [Releases-Seite](../../releases/latest). Benötigt Android 10 oder neuer (64-Bit-ARM).

<table>
  <tr>
    <td align="center" width="25%"><img src="docs/screenshots/de/1_main.png" width="200" alt="Eingabedateien"><br><sub>Eingabedateien</sub></td>
    <td align="center" width="25%"><img src="docs/screenshots/de/2_progress.png" width="200" alt="Fortschritt und Ergebnisse"><br><sub>Fortschritt und Ergebnisse</sub></td>
    <td align="center" width="25%"><img src="docs/screenshots/de/3_settings.png" width="200" alt="Einstellungen"><br><sub>Einstellungen</sub></td>
    <td align="center" width="25%"><img src="docs/screenshots/de/4_language.png" width="200" alt="Sprache beim ersten Start"><br><sub>Sprache beim ersten Start</sub></td>
  </tr>
</table>

## Funktionen
- **Hochwertige Texterkennung:** Tesseract 5.5 (LSTM) mit den `tessdata_best`-Modellen für Deutsch, Französisch, Luxemburgisch, Englisch, Italienisch, Spanisch, Portugiesisch, Niederländisch, Latein und Deutsch (Fraktur). Hauptsprache und weitere Sprachen in den Einstellungen wählbar.
- **Originalbild bleibt unverändert** (wie bei OCRmyPDF): Die Seiten werden nur für die Erkennung mit 300–450 dpi gerendert; die sichtbare Seite bleibt gleich.
- **Gründlicher Modus:** erkennt kopfüber oder seitlich eingescannte Seiten und senkrechte Zeilen und macht bei schwachen Seiten einen zweiten Durchgang mit adaptiver Binarisierung. Mehrere Seiten werden gleichzeitig erkannt.
- **Vorhandener Text:** automatisch je Seite – alte OCR-Ebenen werden entfernt, echter Text bleibt, keine doppelten Wörter – oder „immer ersetzen“ für Sonderfälle.
- **Saubere Ausgabe:** eingebettete Schrift mit Unicode-Zuordnung, echte Leerzeichen, Lesereihenfolge, einheitliche Schriftgröße je Absatz, Filter für Erkennungsmüll, Tagged PDF. Lesezeichen, Links, Anmerkungen und Formulare bleiben erhalten.
- **Übergroße Bildseiten** (manche JPEG→PDF-Programme speichern 1 Pixel als 1 pt) werden verlustfrei auf ihre echte Papiergröße gebracht.
- **Stapelverarbeitung:** eine Datei, mehrere Dateien, ein ganzer Ordner (wahlweise mit Unterordnern) oder „Teilen“ / „Öffnen mit“. Ausgabe neben das Original oder in einen festen Ordner; das Original wird nie überschrieben.
- **Fortschritt** mit Prozent, vergangener Zeit und geschätzter Restzeit – in der App und in der Benachrichtigung.
- **Arbeitet im Hintergrund** als Vordergrunddienst; Abbrechen direkt aus der Benachrichtigung.
- Knöpfe **Zurücksetzen** und **Beenden**.
- **Sprache der Oberfläche:** Englisch, Französisch oder Deutsch. Beim ersten Start erscheint ein Sprachwahl-Bildschirm; später lässt sich die Sprache in den Einstellungen ändern (unter Android 13+ auch in den App-Einstellungen des Systems).
- **Debug-Protokoll** (Menü ⋮ → Debug-Protokoll) als `.txt`-Datei pro Sitzung: aktiv in den ersten 24 Stunden nach der Installation, danach in der ersten Minute nach jedem App-Start. In den Einstellungen sofort einschaltbar, auf beliebig viele Minuten oder dauerhaft einstellbar. Die Protokolle bleiben auf dem Gerät, bis du sie teilst.

## Datenschutz
Keine Internet-Berechtigung, keine Statistik, keine Werbung, kein Konto. App-Sicherungen sind ausgeschaltet, damit Protokolle nie in Cloud-Backups landen. Dateien werden nur über die Android-Dateiauswahl geöffnet.

## Bauen
Voraussetzungen: JDK 17+, Android SDK (Plattform 36), `local.properties` mit `sdk.dir=…`.

```
./gradlew assembleGithubRelease        # app/build/outputs/apk/github/release/
./gradlew testGithubDebugUnitTest      # Unit-Tests (Robolectric)
```

Ohne Signatur-Konfiguration wird die Release-Version mit dem lokalen Debug-Schlüssel signiert. Für einen eigenen Schlüssel `Signaturschluessel/github.properties` anlegen (von git ignoriert) mit `storeFile`, `storePassword`, `keyAlias` und `keyPassword`.

Das Projekt enthält eine zweite Variante (`privat`) für die persönliche Ausgabe des Entwicklers. Sie liest eine nicht veröffentlichte `private-flavor.properties` und kann ignoriert werden.

Ende-zu-Ende-Tests mit echter Texterkennung (Linux mit `tesseract`, `pdftoppm`, `qpdf`, Python mit Pillow, reportlab, pikepdf und img2pdf):
```
python3 tools/make_fixtures.py /tmp/fix
FIXTURES_DIR=/tmp/fix TESSDATA_DIR=app/src/main/assets/tessdata TEST_OUT_DIR=/tmp/out \
  ./gradlew testGithubDebugUnitTest --tests '*HostPipelineTest*'
python3 tools/verify.py /tmp/fix /tmp/out
```

Die Oberflächentexte aller drei Sprachen werden aus `tools/strings_table.py` erzeugt.

## Projektaufbau
- `core/` – plattformunabhängige Verarbeitung: Inhaltsanalyse und Entfernen alter OCR-Ebenen, Seitennormalisierung, Müllfilter, Erkennungsdurchgänge, hOCR-Leser, Textebene und Strukturbaum, Ablauf je Datei
- `engine/` – Anbindung von Tesseract und Android-PdfRenderer, Einrichten der Modelle
- `io/` – Eingabeliste und Ausgabeordner (Storage Access Framework, MediaStore)
- `ui/` – Hauptbildschirm, Einstellungen, Protokollansicht, Sprachwahl beim ersten Start

## Lizenzen
- Diese App: Apache License 2.0 (siehe [LICENSE](LICENSE))
- Tesseract / Tesseract4Android und die `tessdata_best`-Modelle: Apache License 2.0
- PdfBox-Android: Apache License 2.0
- Schrift DejaVu Sans: freie Lizenz (Bitstream Vera / DejaVu, siehe `app/src/main/assets/fonts/LICENSE-DejaVu.txt`)

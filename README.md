<p align="center">
  <img src="docs/icon.png" width="112" alt="PDF → OCR app icon">
</p>

<h1 align="center">PDF → OCR</h1>

<p align="center">
  <b>Turns scanned PDFs into searchable PDFs – fully offline on your phone.</b><br>
  Tesseract 5 · 10 languages · Batch processing · No internet
</p>

<p align="center">
  <a href="LICENSE"><img alt="License: Apache-2.0" src="https://img.shields.io/badge/License-Apache--2.0-blue"></a>
  <img alt="Android 10+" src="https://img.shields.io/badge/Android-10%2B-3DDC84">
  <a href="../../releases/latest"><img alt="Version 3.0.0" src="https://img.shields.io/badge/Version-3.0.0-success"></a>
  <img alt="No internet permission" src="https://img.shields.io/badge/Internet-not%20required-lightgrey">
</p>

<p align="center">
  <b>English</b> ·
  <a href="README.fr.md">Français</a> ·
  <a href="README.de.md">Deutsch</a>
</p>

---

PDF → OCR adds an invisible text layer to image-only PDFs, so you can search, select and copy their text. PDFs with old or poor OCR are cleaned of their previous text layer and recognized again. Everything runs on the device: the app has no internet permission and all language models are built in.

**Download:** the APK is on the [Releases page](../../releases/latest). Requires Android 10 or later (64-bit ARM).

<table>
  <tr>
    <td align="center" width="25%"><img src="docs/screenshots/en/1_main.png" width="200" alt="Input files"><br><sub>Input files</sub></td>
    <td align="center" width="25%"><img src="docs/screenshots/en/2_progress.png" width="200" alt="Progress and results"><br><sub>Progress and results</sub></td>
    <td align="center" width="25%"><img src="docs/screenshots/en/3_settings.png" width="200" alt="Settings"><br><sub>Settings</sub></td>
    <td align="center" width="25%"><img src="docs/screenshots/en/4_language.png" width="200" alt="Language on first start"><br><sub>Language on first start</sub></td>
  </tr>
</table>

## Features
- **High-quality OCR:** Tesseract 5.5 (LSTM) with the `tessdata_best` models for German, French, Luxembourgish, English, Italian, Spanish, Portuguese, Dutch, Latin and German Fraktur. Choose a main language and further languages in the settings.
- **Original image untouched** (like OCRmyPDF): pages are only rendered at 300–450 dpi for recognition; the visible page stays the same.
- **Thorough mode:** detects pages scanned upside down or sideways and vertical text lines, and runs a second pass with adaptive binarization on weak pages. Several pages are recognized in parallel.
- **Existing text:** automatic per page – old OCR layers are removed, real text is kept, no duplicate words – or "always replace" for special cases.
- **Clean output:** embedded font with Unicode mapping, real spaces, reading order, consistent font size per paragraph, OCR junk filter, tagged PDF. Bookmarks, links, annotations and forms are preserved.
- **Oversized image pages** (some JPEG→PDF tools store 1 pixel as 1 pt) are brought losslessly to their real paper size.
- **Batch input:** one file, several files, a whole folder (optionally with subfolders) or "Share" / "Open with". Output next to the original or into a fixed folder; the original is never overwritten.
- **Progress** with percentage, elapsed time and estimated time left – in the app and in the notification.
- **Runs in the background** as a foreground service; can be cancelled from the notification.
- **Reset** and **Exit** buttons.
- **App language:** English, French or German. A language screen appears on first start; you can change the language later in the settings (and on Android 13+ in the system app settings).
- **Debug log** (menu ⋮ → Debug log) as a `.txt` file per session: active during the first 24 hours after installation, afterwards during the first minute after each app start. It can be switched on immediately, set to any number of minutes or made permanent in the settings. Logs stay on the device until you share them.

## Privacy
No internet permission, no analytics, no ads, no account. App backups are disabled so that logs never end up in cloud backups. Files are accessed only through the Android file picker.

## Build
Requirements: JDK 17+, Android SDK (platform 36), `local.properties` with `sdk.dir=…`.

```
./gradlew assembleGithubRelease        # app/build/outputs/apk/github/release/
./gradlew testGithubDebugUnitTest      # unit tests (Robolectric)
```

Without a signing configuration the release build is signed with the local debug key. To use your own key, create `Signaturschluessel/github.properties` (ignored by git) with `storeFile`, `storePassword`, `keyAlias` and `keyPassword`.

The project contains a second product flavor (`privat`) used for the maintainer's personal build. It reads an unpublished `private-flavor.properties` and can be ignored.

End-to-end tests with real OCR (Linux with `tesseract`, `pdftoppm`, `qpdf`, Python with Pillow, reportlab, pikepdf and img2pdf):
```
python3 tools/make_fixtures.py /tmp/fix
FIXTURES_DIR=/tmp/fix TESSDATA_DIR=app/src/main/assets/tessdata TEST_OUT_DIR=/tmp/out \
  ./gradlew testGithubDebugUnitTest --tests '*HostPipelineTest*'
python3 tools/verify.py /tmp/fix /tmp/out
```

The UI texts in all three languages are generated from `tools/strings_table.py`.

## Project structure
- `core/` – platform-independent processing: content analysis and removal of old OCR layers, page normalization, junk filter, recognition passes, hOCR parser, text layer and structure tree, per-file pipeline
- `engine/` – Tesseract and Android PdfRenderer bindings, model installation
- `io/` – input list and output folder handling (Storage Access Framework, MediaStore)
- `ui/` – main screen, settings, log viewer, first-start language screen

## Licences
- This app: Apache License 2.0 (see [LICENSE](LICENSE))
- Tesseract / Tesseract4Android and the `tessdata_best` models: Apache License 2.0
- PdfBox-Android: Apache License 2.0
- DejaVu Sans font: free licence (Bitstream Vera / DejaVu, see `app/src/main/assets/fonts/LICENSE-DejaVu.txt`)

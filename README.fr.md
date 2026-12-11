<p align="center">
  <img src="docs/icon.png" width="112" alt="Icône de l’application PDF → OCR">
</p>

<h1 align="center">PDF → OCR</h1>

<p align="center">
  <b>Transforme des PDF scannés en PDF consultables – entièrement hors ligne sur votre téléphone.</b><br>
  Tesseract 5 · 10 langues · Traitement par lots · Sans Internet
</p>

<p align="center">
  <a href="LICENSE"><img alt="License: Apache-2.0" src="https://img.shields.io/badge/License-Apache--2.0-blue"></a>
  <img alt="Android 10+" src="https://img.shields.io/badge/Android-10%2B-3DDC84">
  <a href="../../releases/latest"><img alt="Version 3.0.0" src="https://img.shields.io/badge/Version-3.0.0-success"></a>
  <img alt="No internet permission" src="https://img.shields.io/badge/Internet-not%20required-lightgrey">
</p>

<p align="center">
  <a href="README.md">English</a> ·
  <b>Français</b> ·
  <a href="README.de.md">Deutsch</a>
</p>

---

PDF → OCR ajoute une couche de texte invisible aux PDF composés uniquement d’images : vous pouvez ensuite rechercher, sélectionner et copier leur texte. Les PDF dotés d’un OCR ancien ou de mauvaise qualité sont débarrassés de leur couche de texte et reconnus à nouveau. Tout se passe sur l’appareil : l’application n’a pas l’autorisation d’accès à Internet et tous les modèles de langue sont intégrés.

**Téléchargement :** l’APK se trouve sur la [page des versions](../../releases/latest). Nécessite Android 10 ou plus récent (ARM 64 bits).

<table>
  <tr>
    <td align="center" width="25%"><img src="docs/screenshots/fr/1_main.png" width="200" alt="Fichiers d’entrée"><br><sub>Fichiers d’entrée</sub></td>
    <td align="center" width="25%"><img src="docs/screenshots/fr/2_progress.png" width="200" alt="Progression et résultats"><br><sub>Progression et résultats</sub></td>
    <td align="center" width="25%"><img src="docs/screenshots/fr/3_settings.png" width="200" alt="Paramètres"><br><sub>Paramètres</sub></td>
    <td align="center" width="25%"><img src="docs/screenshots/fr/4_language.png" width="200" alt="Langue au premier démarrage"><br><sub>Langue au premier démarrage</sub></td>
  </tr>
</table>

## Fonctionnalités
- **OCR de haute qualité :** Tesseract 5.5 (LSTM) avec les modèles `tessdata_best` pour l’allemand, le français, le luxembourgeois, l’anglais, l’italien, l’espagnol, le portugais, le néerlandais, le latin et l’allemand en écriture Fraktur. Langue principale et langues supplémentaires au choix dans les paramètres.
- **Image d’origine intacte** (comme OCRmyPDF) : les pages ne sont rendues en 300–450 dpi que pour la reconnaissance ; la page visible reste identique.
- **Mode approfondi :** détecte les pages scannées à l’envers ou de côté et les lignes verticales, et effectue un second passage avec binarisation adaptative sur les pages difficiles. Plusieurs pages sont reconnues en parallèle.
- **Texte existant :** traitement automatique page par page – les anciennes couches OCR sont supprimées, le vrai texte est conservé, sans doublons – ou « toujours remplacer » pour les cas particuliers.
- **Sortie propre :** police intégrée avec correspondance Unicode, vrais espaces, ordre de lecture, taille de police homogène par paragraphe, filtre des déchets OCR, PDF balisé. Signets, liens, annotations et formulaires sont conservés.
- **Pages image surdimensionnées** (certains outils JPEG→PDF enregistrent 1 pixel = 1 pt) : ramenées sans perte à leur format réel.
- **Traitement par lots :** un fichier, plusieurs fichiers, un dossier entier (avec sous-dossiers en option) ou « Partager » / « Ouvrir avec ». Sortie à côté de l’original ou dans un dossier fixe ; l’original n’est jamais écrasé.
- **Progression** en pourcentage, avec temps écoulé et temps restant estimé – dans l’application et dans la notification.
- **Fonctionne en arrière-plan** grâce à un service de premier plan ; annulation possible depuis la notification.
- Boutons **Réinitialiser** et **Quitter**.
- **Langue de l’interface :** anglais, français ou allemand. Un écran de choix s’affiche au premier démarrage ; la langue se change ensuite dans les paramètres (et sous Android 13+ dans les paramètres système de l’application).
- **Journal de débogage** (menu ⋮ → Journal de débogage), un fichier `.txt` par session : actif pendant les 24 premières heures après l’installation, puis pendant la première minute après chaque démarrage. Activation immédiate, durée en minutes ou journalisation permanente réglables dans les paramètres. Les journaux restent sur l’appareil tant que vous ne les partagez pas.

## Confidentialité
Pas d’accès à Internet, pas de statistiques, pas de publicité, pas de compte. Les sauvegardes de l’application sont désactivées pour que les journaux ne se retrouvent jamais dans une sauvegarde cloud. Les fichiers ne sont ouverts que via le sélecteur de fichiers d’Android.

## Compilation
Prérequis : JDK 17+, Android SDK (plateforme 36), `local.properties` avec `sdk.dir=…`.

```
./gradlew assembleGithubRelease        # app/build/outputs/apk/github/release/
./gradlew testGithubDebugUnitTest      # tests unitaires (Robolectric)
```

Sans configuration de signature, la version release est signée avec la clé de débogage locale. Pour utiliser votre propre clé, créez `Signaturschluessel/github.properties` (ignoré par git) avec `storeFile`, `storePassword`, `keyAlias` et `keyPassword`.

Le projet contient une seconde variante (`privat`) réservée à la version personnelle du mainteneur. Elle lit un fichier `private-flavor.properties` non publié et peut être ignorée.

Tests de bout en bout avec un vrai OCR (Linux avec `tesseract`, `pdftoppm`, `qpdf`, Python avec Pillow, reportlab, pikepdf et img2pdf) :
```
python3 tools/make_fixtures.py /tmp/fix
FIXTURES_DIR=/tmp/fix TESSDATA_DIR=app/src/main/assets/tessdata TEST_OUT_DIR=/tmp/out \
  ./gradlew testGithubDebugUnitTest --tests '*HostPipelineTest*'
python3 tools/verify.py /tmp/fix /tmp/out
```

Les textes de l’interface dans les trois langues sont générés à partir de `tools/strings_table.py`.

## Structure du projet
- `core/` – traitement indépendant de la plateforme : analyse du contenu et suppression des anciennes couches OCR, normalisation des pages, filtre des déchets, passages de reconnaissance, lecteur hOCR, couche de texte et arborescence de structure, traitement par fichier
- `engine/` – liaison avec Tesseract et le PdfRenderer d’Android, installation des modèles
- `io/` – liste des fichiers d’entrée et dossiers de sortie (Storage Access Framework, MediaStore)
- `ui/` – écran principal, paramètres, visionneuse du journal, écran de choix de la langue

## Licences
- Cette application : Apache License 2.0 (voir [LICENSE](LICENSE))
- Tesseract / Tesseract4Android et les modèles `tessdata_best` : Apache License 2.0
- PdfBox-Android : Apache License 2.0
- Police DejaVu Sans : licence libre (Bitstream Vera / DejaVu, voir `app/src/main/assets/fonts/LICENSE-DejaVu.txt`)

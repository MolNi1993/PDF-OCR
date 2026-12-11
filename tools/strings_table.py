# Erzeugt strings.xml / arrays.xml für Deutsch (Standard), Englisch und Französisch aus einer Tabelle.
# Aufruf: python3 tools/strings_table.py app/src/main/res
import os, sys
RES = sys.argv[1]
S = [
# key, de, en, fr
("menu_settings","Einstellungen","Settings","Paramètres"),
("menu_log","Debug-Protokoll","Debug log","Journal de débogage"),
("menu_about","Info","About","À propos"),
("subtitle","Texterkennung · offline","Text recognition · offline","Reconnaissance de texte · hors ligne"),
("share_target_label","Mit OCR erkennen","Recognize with OCR","Reconnaître avec l’OCR"),
("input_title","Eingabedateien","Input files","Fichiers d’entrée"),
("input_hint","Bild-PDFs, PDFs ohne Text und PDFs mit (schlechtem) OCR. Jede weitere Auswahl wird hinzugefügt.","Image PDFs, PDFs without text and PDFs with (poor) OCR. Each new selection is added to the list.","PDF images, PDF sans texte et PDF avec un (mauvais) OCR. Chaque nouvelle sélection s’ajoute à la liste."),
("btn_single","Eine\\nDatei","One\\nfile","Un\\nfichier"),
("btn_multi","Mehrere\\nmarkieren","Select\\nseveral","Plusieurs\\nfichiers"),
("btn_folder","Ganzer\\nOrdner","Whole\\nfolder","Dossier\\nentier"),
("empty_hint","Noch keine Dateien ausgewählt.","No files selected yet.","Aucun fichier sélectionné."),
("output_title","Ausgabeordner","Output folder","Dossier de sortie"),
("btn_output_set","Festlegen","Choose","Choisir"),
("btn_output_reset","Eingabeordner","Input folder","Dossier d’origine"),
("ocr_title","Texterkennung","Text recognition","Reconnaissance de texte"),
("btn_settings","Sprachen & Einstellungen","Languages & settings","Langues et paramètres"),
("btn_start","OCR starten","Start OCR","Lancer l’OCR"),
("progress_title","Fortschritt","Progress","Progression"),
("elapsed","Vergangen","Elapsed","Écoulé"),
("remaining","Restzeit (ca.)","Time left (approx.)","Temps restant (env.)"),
("btn_cancel","Abbrechen","Cancel","Annuler"),
("results_title","Ergebnisse","Results","Résultats"),
("btn_reset","Zurücksetzen","Reset","Réinitialiser"),
("btn_exit","Beenden","Exit","Quitter"),
("btn_remove","Entfernen","Remove","Retirer"),
("btn_open","Öffnen","Open","Ouvrir"),
("btn_share","Teilen","Share","Partager"),
("btn_save","Speichern","Save","Enregistrer"),
("btn_copy","Kopieren","Copy","Copier"),
("btn_no","Nein","No","Non"),
("snack_locked","Während der Erkennung kann die Auswahl nicht geändert werden.","The selection cannot be changed while recognition is running.","La sélection ne peut pas être modifiée pendant la reconnaissance."),
("snack_reading_folder","Ordner wird gelesen …","Reading folder …","Lecture du dossier …"),
("snack_no_pdfs","In diesem Ordner wurden keine PDF-Dateien gefunden.","No PDF files were found in this folder.","Aucun fichier PDF n’a été trouvé dans ce dossier."),
("added_with_dupes","%1$d hinzugefügt, %2$d waren schon in der Liste","%1$d added, %2$d were already in the list","%1$d ajouté(s), %2$d déjà dans la liste"),
("more_files","… und %d weitere","… and %d more","… et %d de plus"),
("output_fixed","Fest: %s","Fixed: %s","Fixe : %s"),
("output_default","Ordner der jeweiligen Eingabedatei (Standard)","Folder of each input file (default)","Dossier de chaque fichier d’entrée (par défaut)"),
("languages_label","Sprachen: %s","Languages: %s","Langues : %s"),
("mode_summary","Modus: %1$s · %2$s · %3$s · %4$s","Mode: %1$s · %2$s · %3$s · %4$s","Mode : %1$s · %2$s · %3$s · %4$s"),
("mode_auto_short","automatisch","automatic","automatique"),
("mode_force_short","vorhandenen Text immer ersetzen","always replace existing text","toujours remplacer le texte existant"),
("dpi_auto_short","Auflösung automatisch","automatic resolution","résolution automatique"),
("dpi_value","%d dpi","%d dpi","%d dpi"),
("thorough_short","gründlich","thorough","approfondi"),
("fast_short","schnell","fast","rapide"),
("start_preparing_models","Sprachmodelle werden vorbereitet …","Preparing language models …","Préparation des modèles de langue …"),
("start_running","Erkennung läuft …","Recognition running …","Reconnaissance en cours …"),
("prog_preparing","Vorbereitung …","Preparing …","Préparation …"),
("prog_file","Datei %1$d von %2$d","File %1$d of %2$d","Fichier %1$d sur %2$d"),
("prog_done","Fertig – %1$d von %2$d Datei(en) erfolgreich","Done – %1$d of %2$d file(s) successful","Terminé – %1$d fichier(s) sur %2$d réussi(s)"),
("prog_cancelled","Abgebrochen","Cancelled","Annulé"),
("prog_error","Fehler","Error","Erreur"),
("eta_calculating","wird berechnet","calculating","calcul en cours"),
("grant_title","Ordner einmalig freigeben","Allow folder access once","Autoriser l’accès au dossier"),
("grant_msg","Damit die OCR-Datei neben dem Original in\\n„%s“\\ngespeichert werden kann, braucht die App einmalig Schreibzugriff auf diesen Ordner.\\n\\nIm nächsten Fenster unten auf „Diesen Ordner verwenden“ und dann „Zulassen“ tippen.","To save the OCR file next to the original in\\n“%s”\\nthe app needs one-time write access to this folder.\\n\\nIn the next window, tap “Use this folder” at the bottom and then “Allow”.","Pour enregistrer le fichier OCR à côté de l’original dans\\n« %s »\\nl’application a besoin une seule fois d’un accès en écriture à ce dossier.\\n\\nDans la fenêtre suivante, touchez « Utiliser ce dossier » en bas, puis « Autoriser »."),
("grant_ok","Ordner freigeben","Allow folder","Autoriser le dossier"),
("grant_download","Stattdessen „Download“","Use “Download” instead","Utiliser « Download »"),
("cancel_title","Abbrechen?","Cancel?","Annuler ?"),
("cancel_msg","Die laufende Texterkennung wird abgebrochen. Bereits fertige Dateien bleiben gespeichert.","The running recognition will be cancelled. Files that are already finished stay saved.","La reconnaissance en cours sera annulée. Les fichiers déjà terminés restent enregistrés."),
("cancel_no","Weiter erkennen","Keep going","Continuer"),
("open_with","PDF öffnen mit","Open PDF with","Ouvrir le PDF avec"),
("no_pdf_app","Keine App zum Öffnen von PDFs gefunden.","No app found to open PDFs.","Aucune application trouvée pour ouvrir les PDF."),
("share_pdf","PDF teilen","Share PDF","Partager le PDF"),
("reset_running_title","Erkennung läuft","Recognition running","Reconnaissance en cours"),
("reset_running_msg","Zum Zurücksetzen muss die laufende Erkennung abgebrochen werden.","To reset, the running recognition has to be cancelled.","Pour réinitialiser, la reconnaissance en cours doit être annulée."),
("reset_running_yes","Abbrechen und zurücksetzen","Cancel and reset","Annuler et réinitialiser"),
("reset_title","Zurücksetzen?","Reset?","Réinitialiser ?"),
("reset_msg","Die Liste der Eingabedateien und die Ergebnisanzeige werden geleert. Gespeicherte Ausgabedateien und Einstellungen bleiben erhalten.","The list of input files and the results are cleared. Saved output files and settings are kept.","La liste des fichiers d’entrée et les résultats sont effacés. Les fichiers créés et les paramètres sont conservés."),
("exit_title","App beenden?","Exit the app?","Quitter l’application ?"),
("exit_running_msg","Die laufende Erkennung wird abgebrochen.","The running recognition will be cancelled.","La reconnaissance en cours sera annulée."),
("about_msg","Version %1$s\\n\\nErzeugt durchsuchbare PDFs: unsichtbare Textebene über dem Originalbild, rein offline.\\n\\nTexterkennung: Tesseract 5.5 (LSTM) mit den „tessdata_best“-Modellen, in die App eingebaut.\\nPDF-Bearbeitung: PdfBox-Android. Rendern: Android PdfRenderer.\\nSchrift der Textebene: DejaVu Sans (eingebettet, mit Unicode-Zuordnung).\\n\\nLizenzen: Tesseract und Modelle – Apache 2.0; PdfBox-Android – Apache 2.0; DejaVu – freie Lizenz (Bitstream Vera).",
 "Version %1$s\\n\\nCreates searchable PDFs: an invisible text layer over the original image, fully offline.\\n\\nText recognition: Tesseract 5.5 (LSTM) with the “tessdata_best” models, built into the app.\\nPDF processing: PdfBox-Android. Rendering: Android PdfRenderer.\\nText layer font: DejaVu Sans (embedded, with Unicode mapping).\\n\\nLicences: Tesseract and models – Apache 2.0; PdfBox-Android – Apache 2.0; DejaVu – free licence (Bitstream Vera).",
 "Version %1$s\\n\\nCrée des PDF consultables : une couche de texte invisible au-dessus de l’image d’origine, entièrement hors ligne.\\n\\nReconnaissance : Tesseract 5.5 (LSTM) avec les modèles « tessdata_best », intégrés à l’application.\\nTraitement PDF : PdfBox-Android. Rendu : Android PdfRenderer.\\nPolice de la couche texte : DejaVu Sans (intégrée, avec correspondance Unicode).\\n\\nLicences : Tesseract et modèles – Apache 2.0 ; PdfBox-Android – Apache 2.0 ; DejaVu – licence libre (Bitstream Vera)."),
("job_starting","Texterkennung wird gestartet …","Starting text recognition …","Démarrage de la reconnaissance …"),
("job_reading","Datei wird gelesen …","Reading file …","Lecture du fichier …"),
("job_saving","Speichern …","Saving …","Enregistrement …"),
("stage_analyse","Analyse","Analysis","Analyse"),
("stage_ocr","Texterkennung","Text recognition","Reconnaissance"),
("stage_page","Seite %1$d/%2$d","Page %1$d/%2$d","Page %1$d/%2$d"),
("stage_textlayer","Textebene schreiben","Writing text layer","Écriture de la couche texte"),
("stage_saving","Speichern","Saving","Enregistrement"),
("stage_done","Fertig","Done","Terminé"),
("res_pages","%1$d Seite(n): %2$d erkannt","%1$d page(s): %2$d recognized","%1$d page(s) : %2$d reconnue(s)"),
("res_skipped",", %d mit echtem Text übernommen",", %d with real text kept",", %d avec texte réel conservée(s)"),
("res_stripped",", %d mit altem OCR bereinigt",", %d cleaned of old OCR",", %d nettoyée(s) de l’ancien OCR"),
("res_resized",", %d von Übergröße auf echte Papiergröße gebracht",", %d oversized page(s) brought to real paper size",", %d page(s) surdimensionnée(s) ramenée(s) au format réel"),
("res_failed",", %d fehlgeschlagen",", %d failed",", %d en échec"),
("res_words"," · %1$d Wörter · %2$s s"," · %1$d words · %2$s s"," · %1$d mots · %2$s s"),
("err_password","Die PDF-Datei ist mit einem Kennwort geschützt.","The PDF file is password-protected.","Le fichier PDF est protégé par un mot de passe."),
("err_oom","Nicht genug Arbeitsspeicher – in den Einstellungen weniger parallele Seiten wählen.","Not enough memory – choose fewer parallel pages in the settings.","Mémoire insuffisante – choisissez moins de pages en parallèle dans les paramètres."),
("err_generic","Fehler: %s","Error: %s","Erreur : %s"),
("ch_progress","OCR-Fortschritt","OCR progress","Progression de l’OCR"),
("ch_done","OCR fertig","OCR finished","OCR terminé"),
("notif_text","%1$d %% · vergangen %2$s · Rest %3$s","%1$d %% · elapsed %2$s · left %3$s","%1$d %% · écoulé %2$s · reste %3$s"),
("notif_eta_approx","ca. %s","approx. %s","env. %s"),
("notif_title_file","OCR: Datei %1$d/%2$d – %3$s","OCR: file %1$d/%2$d – %3$s","OCR : fichier %1$d/%2$d – %3$s"),
("notif_title_preparing","OCR wird vorbereitet","Preparing OCR","Préparation de l’OCR"),
("notif_done_ok","OCR fertig","OCR finished","OCR terminé"),
("notif_done_cancelled","OCR abgebrochen","OCR cancelled","OCR annulé"),
("notif_done_error","OCR mit Fehler beendet","OCR ended with an error","OCR terminé avec une erreur"),
("notif_done_text","%1$d von %2$d Datei(en) erfolgreich · %3$s","%1$d of %2$d file(s) successful · %3$s","%1$d fichier(s) sur %2$d réussi(s) · %3$s"),
("models_installing","Sprachmodelle werden eingerichtet (einmalig) …","Setting up language models (one time) …","Installation des modèles de langue (une seule fois) …"),
("models_installing_n","Sprachmodelle werden eingerichtet (einmalig): %1$d/%2$d","Setting up language models (one time): %1$d/%2$d","Installation des modèles de langue (une seule fois) : %1$d/%2$d"),
("models_error","Fehler beim Einrichten der Sprachmodelle: %s (Speicherplatz prüfen)","Error setting up the language models: %s (check free storage)","Erreur lors de l’installation des modèles de langue : %s (vérifiez l’espace libre)"),
("storage_internal","Interner Speicher","Internal storage","Stockage interne"),
("storage_sd","SD-Karte (%s)","SD card (%s)","Carte SD (%s)"),
("storage_downloads","Downloads","Downloads","Téléchargements"),
("log_current","Aktuell · ","Current · ","Actuel · "),
("log_none","Noch kein Protokoll vorhanden.","No log yet.","Aucun journal pour l’instant."),
("log_saved","Protokoll gespeichert.","Log saved.","Journal enregistré."),
("log_save_failed","Speichern fehlgeschlagen: %s","Saving failed: %s","Échec de l’enregistrement : %s"),
("log_copied","In die Zwischenablage kopiert.","Copied to the clipboard.","Copié dans le presse-papiers."),
("log_truncated","… (Anfang gekürzt, vollständig über Teilen/Speichern)","… (beginning shortened; full log via Share/Save)","… (début raccourci ; journal complet via Partager/Enregistrer)"),
("log_share_title","Protokoll teilen","Share log","Partager le journal"),
("log_share_subject","%1$s – Debug-Protokoll %2$s","%1$s – debug log %2$s","%1$s – journal de débogage %2$s"),
("pref_cat_ui_lang","Sprache der Oberfläche","App language","Langue de l’interface"),
("pref_ui_lang_collapsed","Antippen, um eine andere Sprache zu wählen ▾","Tap to choose another language ▾","Touchez pour choisir une autre langue ▾"),
("pref_ui_lang_expanded","Antippen, um die Liste einzuklappen ▴","Tap to collapse the list ▴","Touchez pour replier la liste ▴"),
("pref_cat_output","Ausgabe","Output","Sortie"),
("pref_output_folder","Standard-Ausgabeordner","Default output folder","Dossier de sortie par défaut"),
("pref_output_reset","Zurück auf „Ordner der Eingabedatei“","Back to “folder of the input file”","Revenir au « dossier du fichier d’entrée »"),
("pref_output_reset_sum","Ohne festen Ausgabeordner wird jede Datei neben das Original gespeichert.","Without a fixed output folder, each file is saved next to its original.","Sans dossier de sortie fixe, chaque fichier est enregistré à côté de l’original."),
("pref_output_none","Nicht festgelegt – Ausgabe in den Ordner der Eingabedatei","Not set – output goes to the folder of the input file","Non défini – sortie dans le dossier du fichier d’entrée"),
("pref_suffix","Zusatz im Dateinamen","File name suffix","Suffixe du nom de fichier"),
("pref_overwrite","Vorhandene Ausgabedatei ersetzen","Replace existing output file","Remplacer le fichier de sortie existant"),
("pref_overwrite_on","Eine gleichnamige frühere OCR-Ausgabe wird überschrieben (das Original nie).","An earlier OCR output with the same name is overwritten (never the original).","Une sortie OCR antérieure du même nom est écrasée (jamais l’original)."),
("pref_overwrite_off","Es wird eine neue Datei „… (2).pdf“ angelegt.","A new file “… (2).pdf” is created.","Un nouveau fichier « … (2).pdf » est créé."),
("pref_cat_ocr","Texterkennung","Text recognition","Reconnaissance de texte"),
("pref_primary_lang","Hauptsprache","Main language","Langue principale"),
("pref_languages","Weitere Sprachen im Dokument","Other languages in the document","Autres langues du document"),
("pref_languages_sum","Aktiv: %s\\nNur benötigte Sprachen wählen: jede weitere kostet Zeit.","Active: %s\\nOnly choose the languages you need: each extra one costs time.","Actives : %s\\nNe choisissez que les langues nécessaires : chacune prend du temps."),
("pref_text_mode","Umgang mit vorhandenem Text","Handling of existing text","Traitement du texte existant"),
("pref_dpi","Auflösung für die Erkennung","Resolution for recognition","Résolution pour la reconnaissance"),
("pref_thorough","Gründlicher Modus","Thorough mode","Mode approfondi"),
("pref_thorough_sum","Schwierige Seiten: Drehung (90°/180°/270°) erkennen und zweiter Durchgang mit adaptiver Binarisierung.","Difficult pages: detect rotation (90°/180°/270°) and run a second pass with adaptive binarization.","Pages difficiles : détecter la rotation (90°/180°/270°) et second passage avec binarisation adaptative."),
("pref_workers","Seiten gleichzeitig erkennen","Pages recognized at the same time","Pages reconnues simultanément"),
("pref_normalize","Übergroße Bildseiten auf echte Papiergröße bringen","Bring oversized image pages to real paper size","Ramener les pages image surdimensionnées au format réel"),
("pref_normalize_sum","Manche JPEG→PDF-Programme machen aus einem A4-Scan eine 87 × 124 cm große Seite. Die Seite wird dann verlustfrei auf ihre echte Größe gebracht (dpi-Angabe der Bilddatei, sonst A4) – wichtig für Lesemodi wie in Xodo.","Some JPEG→PDF tools turn an A4 scan into an 87 × 124 cm page. Such pages are brought losslessly to their real size (from the image’s dpi, otherwise A4) – important for reading modes such as Xodo’s.","Certains outils JPEG→PDF transforment un scan A4 en page de 87 × 124 cm. La page est alors ramenée sans perte à sa taille réelle (selon les dpi de l’image, sinon A4) – important pour les modes lecture comme celui de Xodo."),
("pref_tagging","Strukturbaum (Tagged PDF) erzeugen","Create structure tree (tagged PDF)","Créer l’arborescence de structure (PDF balisé)"),
("pref_tagging_sum","Absätze in Lesereihenfolge mit Sprache – gut für Lesemodus (Xodo), Vorlesen und Barrierefreiheit.","Paragraphs in reading order with language – good for reading mode (Xodo), read-aloud and accessibility.","Paragraphes dans l’ordre de lecture avec la langue – utile pour le mode lecture (Xodo), la lecture à voix haute et l’accessibilité."),
("pref_cat_input","Eingabe","Input","Entrée"),
("pref_subfolders","Bei Ordnerauswahl Unterordner einbeziehen","Include subfolders when choosing a folder","Inclure les sous-dossiers lors du choix d’un dossier"),
("pref_cat_log","Debug-Protokoll","Debug log","Journal de débogage"),
("pref_log_status","Status","Status","État"),
("pref_log_now","Jetzt sofort aktivieren","Activate right now","Activer immédiatement"),
("pref_log_now_sum","Protokolliert ab sofort bis zum Beenden der App – unabhängig vom eingestellten Zeitraum.","Logs from now until the app is closed – regardless of the period set below.","Journalise dès maintenant jusqu’à la fermeture de l’application – quelle que soit la durée réglée."),
("pref_log_minutes","Zeitraum nach jedem App-Start (Minuten)","Period after each app start (minutes)","Durée après chaque démarrage (minutes)"),
("pref_log_minutes_sum","%d min nach jedem Start (0 = aus) · in den ersten 24 h nach der Installation immer aktiv","%d min after each start (0 = off) · always active during the first 24 h after installation","%d min après chaque démarrage (0 = désactivé) · toujours actif pendant les 24 premières heures après l’installation"),
("pref_log_minutes_hint","0 bis 100000","0 to 100000","0 à 100000"),
("pref_log_forever","Dauerhaft protokollieren","Log permanently","Journaliser en permanence"),
("pref_log_forever_sum","Protokolliert bei jeder Nutzung ohne Zeitbegrenzung.","Logs every session without a time limit.","Journalise chaque utilisation sans limite de durée."),
("pref_log_open","Protokolle ansehen","View logs","Voir les journaux"),
("log_status_forever","Derzeit aktiv – dauerhaft","Active now – permanently","Actif – en permanence"),
("log_status_manual","Derzeit aktiv – sofort eingeschaltet (bis zum Beenden der App)","Active now – switched on manually (until the app is closed)","Actif – activé manuellement (jusqu’à la fermeture de l’application)"),
("log_status_install","Derzeit aktiv – erste 24 Stunden nach der Installation (noch %s)","Active now – first 24 hours after installation (%s left)","Actif – 24 premières heures après l’installation (encore %s)"),
("log_status_start","Derzeit aktiv – Zeitraum nach dem App-Start (noch %s)","Active now – period after app start (%s left)","Actif – durée après le démarrage (encore %s)"),
("log_status_off","Derzeit nicht aktiv","Not active now","Inactif actuellement"),
("pref_cat_info","Info","About","À propos"),
("pref_about_sum","Version %s · Tesseract 5.5 (tessdata_best) · rein offline","Version %s · Tesseract 5.5 (tessdata_best) · fully offline","Version %s · Tesseract 5.5 (tessdata_best) · entièrement hors ligne"),
("lang_pick_title","Sprache wählen","Choose your language","Choisissez votre langue"),
("lang_pick_hint","Die Sprache der Oberfläche lässt sich später jederzeit in den Einstellungen ändern.","You can change the app language at any time later in the settings.","Vous pourrez changer la langue de l’interface à tout moment dans les paramètres."),
("lang_pick_continue","Weiter","Continue","Continuer"),
]
PLURALS = [
("added_files",("%d Datei hinzugefügt","%d Dateien hinzugefügt"),("%d file added","%d files added"),("%d fichier ajouté","%d fichiers ajoutés")),
("file_count",("%d Datei","%d Dateien"),("%d file","%d files"),("%d fichier","%d fichiers")),
("workers_short",("%d Seite gleichzeitig","%d Seiten gleichzeitig"),("%d page at a time","%d pages at a time"),("%d page à la fois","%d pages à la fois")),
]
ARRAYS = {
"lang_names": (["Deutsch","Französisch","Luxemburgisch","Englisch","Italienisch","Spanisch","Portugiesisch","Niederländisch","Latein","Deutsch (Fraktur)"],
               ["German","French","Luxembourgish","English","Italian","Spanish","Portuguese","Dutch","Latin","German (Fraktur)"],
               ["Allemand","Français","Luxembourgeois","Anglais","Italien","Espagnol","Portugais","Néerlandais","Latin","Allemand (Fraktur)"]),
"mode_names": (["Automatisch (empfohlen): altes OCR entfernen, echten Text behalten","Vorhandenen Text immer ersetzen (Seiten werden als Bild neu aufgebaut)"],
               ["Automatic (recommended): remove old OCR, keep real text","Always replace existing text (pages are rebuilt as images)"],
               ["Automatique (recommandé) : supprimer l’ancien OCR, garder le vrai texte","Toujours remplacer le texte existant (pages reconstruites en image)"]),
"dpi_names": (["Automatisch (300–450 dpi je nach Quelle)","300 dpi","400 dpi","500 dpi"],
              ["Automatic (300–450 dpi depending on the source)","300 dpi","400 dpi","500 dpi"],
              ["Automatique (300–450 dpi selon la source)","300 dpi","400 dpi","500 dpi"]),
}
def esc(t):
    t = t.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;").replace("'","\\'").replace('"','\\"')
    if t[:1] in "@?": t = "\\" + t
    # Android entfernt Leerzeichen am Anfang/Ende → als \u0020 schreiben
    if t.startswith(" "): t = "\\u0020" + t[1:]
    if t.endswith(" "): t = t[:-1] + "\\u0020"
    return t
keys = [k for k,*_ in S]
assert len(keys) == len(set(keys)), [k for k in keys if keys.count(k) > 1]
for idx, folder in enumerate(["values", "values-en", "values-fr"]):
    os.makedirs(f"{RES}/{folder}", exist_ok=True)
    out = ['<?xml version="1.0" encoding="utf-8"?>', '<resources>']
    out = out[:1] + ([f"<!-- erzeugt mit tools/strings_table.py · Sprache: {['Deutsch (Standard)', 'Englisch', 'Französisch'][idx]} -->"]) + ["<resources>"]
    for row in S:
        out.append(f'    <string name="{row[0]}">{esc(row[1+idx])}</string>')
    for name, *forms in PLURALS:
        one, other = forms[idx]
        many = f'\n        <item quantity="many">{esc(other)}</item>' if folder == "values-fr" else ""
        out.append(f'    <plurals name="{name}">\n        <item quantity="one">{esc(one)}</item>{many}\n        <item quantity="other">{esc(other)}</item>\n    </plurals>')
    out.append("</resources>")
    open(f"{RES}/{folder}/strings.xml", "w").write("\n".join(out) + "\n")
    arr = ['<?xml version="1.0" encoding="utf-8"?>', "<resources>"]
    for name, langs in ARRAYS.items():
        arr.append(f'    <string-array name="{name}">' + "".join(f"<item>{esc(x)}</item>" for x in langs[idx]) + "</string-array>")
    if idx == 0:
        arr.append('    <string-array name="lang_codes" translatable="false"><item>deu</item><item>fra</item><item>ltz</item><item>eng</item><item>ita</item><item>spa</item><item>por</item><item>nld</item><item>lat</item><item>deu_latf</item></string-array>')
        arr.append('    <string-array name="mode_codes" translatable="false"><item>auto</item><item>force</item></string-array>')
        arr.append('    <string-array name="dpi_codes" translatable="false"><item>0</item><item>300</item><item>400</item><item>500</item></string-array>')
        arr.append('    <string-array name="worker_names" translatable="false"><item>1</item><item>2</item><item>3</item><item>4</item><item>5</item><item>6</item><item>8</item></string-array>')
    arr.append("</resources>")
    open(f"{RES}/{folder}/arrays.xml", "w").write("\n".join(arr) + "\n")
print(len(S), "Texte,", len(PLURALS), "Pluralformen je Sprache")

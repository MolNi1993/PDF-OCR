package app.pdfocr

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import androidx.preference.PreferenceManager
import app.pdfocr.core.OcrSettings
import app.pdfocr.core.TextMode

/** Dauerhaft gespeicherte Einstellungen. */
object Prefs {
    const val OUTPUT_TREE = "output_tree"
    const val PRIMARY_LANG = "primary_lang"
    const val LANGUAGES = "languages"
    const val TEXT_MODE = "text_mode"
    const val DPI = "dpi"
    const val THOROUGH = "thorough"
    const val WORKERS = "workers"
    const val TAGGING = "tagging"
    const val SUFFIX = "suffix"
    const val OVERWRITE = "overwrite"
    const val SUBFOLDERS = "subfolders"
    const val NORMALIZE = "normalize_pages"

    /** Eingebaute Sprachmodelle (tessdata_best), Reihenfolge wie in der Auswahlliste. */
    val OCR_CODES = listOf("deu", "fra", "ltz", "eng", "ita", "spa", "por", "nld", "lat", "deu_latf")

    fun sp(ctx: Context): SharedPreferences = PreferenceManager.getDefaultSharedPreferences(ctx)

    fun outputTree(ctx: Context): Uri? = sp(ctx).getString(OUTPUT_TREE, null)?.let { Uri.parse(it) }
    fun setOutputTree(ctx: Context, uri: Uri?) = sp(ctx).edit().apply {
        if (uri == null) remove(OUTPUT_TREE) else putString(OUTPUT_TREE, uri.toString())
    }.apply()

    /**
     * Voreinstellung der OCR-Sprachen beim ersten Start: aus der Ausgabe-Konfiguration, sonst passend zur
     * Oberflächensprache (Deutsch → deu, Französisch → fra, Englisch → eng), jeweils zusätzlich Englisch.
     */
    fun defaultOcrLanguages(uiLang: String, configured: String = BuildConfig.DEFAULT_OCR_LANGS): List<String> {
        val fromConfig = configured.split('+', ',', ' ').map { it.trim() }.filter { it in OCR_CODES }.distinct()
        if (fromConfig.isNotEmpty()) return fromConfig
        val primary = when (uiLang) { "de" -> "deu"; "fr" -> "fra"; else -> "eng" }
        return listOf(primary, "eng").distinct()
    }

    /** Schreibt die Voreinstellung, falls noch keine Sprachen gespeichert sind (oder [force]). */
    fun ensureOcrDefaults(ctx: Context, force: Boolean = false) {
        val p = sp(ctx)
        if (!force && p.contains(PRIMARY_LANG)) return
        val list = defaultOcrLanguages(L10n.current(ctx))
        p.edit().putString(PRIMARY_LANG, list.first()).putStringSet(LANGUAGES, list.toSet()).apply()
    }

    fun languages(ctx: Context): List<String> {
        val p = sp(ctx)
        val def = defaultOcrLanguages(L10n.current(ctx))
        val primary = p.getString(PRIMARY_LANG, def.first()) ?: def.first()
        val set = p.getStringSet(LANGUAGES, def.toSet()) ?: def.toSet()
        val list = ArrayList<String>()
        if (primary in OCR_CODES) list.add(primary)
        for (k in OCR_CODES) if (k in set && k != primary) list.add(k)
        if (list.isEmpty()) list.add("eng")
        return list
    }

    /** Anzeigename einer OCR-Sprache in der Oberflächensprache. */
    fun langName(ctx: Context, code: String): String {
        val c = L10n.ctx(ctx)
        val codes = c.resources.getStringArray(R.array.lang_codes)
        val names = c.resources.getStringArray(R.array.lang_names)
        return names.getOrNull(codes.indexOf(code)) ?: code
    }

    fun languageSummary(ctx: Context): String = languages(ctx).joinToString(", ") { langName(ctx, it) }

    fun workers(ctx: Context): Int {
        val def = minOf(4, maxOf(1, Runtime.getRuntime().availableProcessors() / 2))
        return sp(ctx).getString(WORKERS, null)?.toIntOrNull()?.coerceIn(1, 8) ?: def
    }

    fun suffix(ctx: Context): String {
        val s = sp(ctx).getString(SUFFIX, "_OCR")?.trim()?.replace(Regex("[\\\\/:*?\"<>|]"), "") ?: "_OCR"
        return s.ifEmpty { "_OCR" }   // nie das Original überschreiben
    }

    fun overwrite(ctx: Context) = sp(ctx).getBoolean(OVERWRITE, true)
    fun subfolders(ctx: Context) = sp(ctx).getBoolean(SUBFOLDERS, false)
    fun textMode(ctx: Context) = if (sp(ctx).getString(TEXT_MODE, "auto") == "force") TextMode.FORCE else TextMode.AUTO

    fun ocrSettings(ctx: Context): OcrSettings {
        val p = sp(ctx)
        return OcrSettings(
            languages = languages(ctx),
            textMode = textMode(ctx),
            dpi = p.getString(DPI, "0")?.toIntOrNull() ?: 0,
            thorough = p.getBoolean(THOROUGH, true),
            tagging = p.getBoolean(TAGGING, true),
            normalizePages = p.getBoolean(NORMALIZE, true)
        )
    }

    fun modeSummary(ctx: Context): String {
        val c = L10n.ctx(ctx)
        val s = ocrSettings(ctx)
        val mode = c.getString(if (s.textMode == TextMode.FORCE) R.string.mode_force_short else R.string.mode_auto_short)
        val dpi = if (s.dpi == 0) c.getString(R.string.dpi_auto_short) else c.getString(R.string.dpi_value, s.dpi)
        val speed = c.getString(if (s.thorough) R.string.thorough_short else R.string.fast_short)
        val w = workers(ctx)
        return c.getString(R.string.mode_summary, mode, dpi, speed, c.resources.getQuantityString(R.plurals.workers_short, w, w))
    }
}

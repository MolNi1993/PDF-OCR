package app.pdfocr

import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import java.util.Locale

/**
 * Sprache der Oberfläche: Deutsch (Standard der privaten Ausgabe), Englisch (Standard der GitHub-Ausgabe), Französisch.
 * Die Wahl wird in den Einstellungen gespeichert und über die Android-Funktion „Sprache pro App“ angewendet.
 */
object L10n {
    const val KEY = "ui_lang"
    /** Schlüssel: Sprachwahl-Bildschirm beim ersten Start wurde abgeschlossen (GitHub-Ausgabe). */
    const val KEY_CHOSEN = "ui_lang_chosen"
    val SUPPORTED = listOf("de", "en", "fr")
    /** Anzeigenamen jeweils in der eigenen Sprache. */
    val NAMES = linkedMapOf("de" to "Deutsch", "en" to "English", "fr" to "Français")

    private var app: Context? = null

    fun current(ctx: Context): String =
        Prefs.sp(ctx).getString(KEY, null)?.takeIf { it in SUPPORTED } ?: BuildConfig.DEFAULT_UI_LANG

    /** Beim App-Start: beim ersten Start die Standardsprache der Ausgabe setzen, sonst die gewählte Sprache anwenden. */
    fun init(ctx: Context) {
        app = ctx.applicationContext
        val sp = Prefs.sp(ctx)
        if (Build.VERSION.SDK_INT >= 33) {
            // in den Android-Einstellungen geänderte App-Sprache übernehmen
            val sys = try { ctx.getSystemService(LocaleManager::class.java)?.applicationLocales } catch (_: Throwable) { null }
            val tag = sys?.takeIf { !it.isEmpty }?.get(0)?.language
            if (tag != null && tag in SUPPORTED) {
                if (sp.getString(KEY, null) != tag) sp.edit().putString(KEY, tag).apply()
                return
            }
        }
        val tag = current(ctx)
        if (!sp.contains(KEY)) sp.edit().putString(KEY, tag).apply()
        apply(ctx, tag)
    }

    /** Neue Sprache wählen (Einstellungen, Sprachwahl-Bildschirm). Offene Bildschirme werden neu aufgebaut. */
    fun set(ctx: Context, tag: String) {
        if (tag !in SUPPORTED) return
        Prefs.sp(ctx).edit().putString(KEY, tag).commit()
        DebugLog.i("Oberflächensprache: $tag")
        apply(ctx, tag)
    }

    private fun apply(ctx: Context, tag: String) {
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                val lm = ctx.getSystemService(LocaleManager::class.java) ?: return
                if (lm.applicationLocales.toLanguageTags() != tag) lm.applicationLocales = LocaleList.forLanguageTags(tag)
            } else {
                AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(tag))
            }
        } catch (e: Throwable) {
            DebugLog.e("Sprache konnte nicht angewendet werden: $tag", e)
        }
    }

    /** Kontext in der gewählten Oberflächensprache – für Dienst, Benachrichtigungen und Texte aus dem Hintergrund. */
    fun ctx(base: Context): Context {
        val loc = Locale.forLanguageTag(current(base))
        val cur = base.resources.configuration.locales[0]
        if (cur.language == loc.language) return base
        val cfg = Configuration(base.resources.configuration)
        cfg.setLocale(loc)
        return base.createConfigurationContext(cfg)
    }

    private fun appCtx(): Context = ctx(requireNotNull(app) { "L10n.init fehlt" })

    fun str(@StringRes id: Int, vararg args: Any): String = appCtx().getString(id, *args)

    fun plural(@PluralsRes id: Int, n: Int): String = appCtx().resources.getQuantityString(id, n, n)
}

package app.pdfocr

import android.view.View
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import app.pdfocr.ui.LanguageActivity
import app.pdfocr.ui.MainActivity
import app.pdfocr.ui.SettingsActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/** Tests der V3-Neuerungen: Protokoll-Zeitsteuerung, Oberflächensprachen, Sprachwahl beim ersten Start. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class V3FeaturesTest {
    private val h = 3_600_000L
    private val min = 60_000L

    // ---------- 1.2 Debug-Protokoll ----------

    @Test
    fun logActiveFirst24HoursAfterInstall() {
        val install = 1_000_000_000L
        val p = DebugLog.Policy(install, processStart = install + 5 * h, minutesAfterStart = 1, forever = false, manual = false)
        assertEquals(DebugLog.Reason.INSTALL_WINDOW, p.reason(install + 23 * h))
        assertNull(p.reason(install + 25 * h))                       // danach nur noch in der ersten Minute nach dem Start
    }

    @Test
    fun logOnlyFirstMinuteAfterLaterStarts() {
        val install = 1_000_000_000L
        val start = install + 48 * h
        val p = DebugLog.Policy(install, start, minutesAfterStart = 1, forever = false, manual = false)
        assertEquals(DebugLog.Reason.START_WINDOW, p.reason(start + 30_000))
        assertNull(p.reason(start + 61_000))
        val p10 = p.copy(minutesAfterStart = 10)                      // eingestellter Zeitraum in Minuten
        assertEquals(DebugLog.Reason.START_WINDOW, p10.reason(start + 9 * min))
        assertNull(p10.reason(start + 11 * min))
        assertNull(p.copy(minutesAfterStart = 0).reason(start + 1000)) // 0 = aus
    }

    @Test
    fun logForeverAndManualOverrideWindow() {
        val install = 1_000_000_000L
        val start = install + 48 * h
        val off = DebugLog.Policy(install, start, 1, forever = false, manual = false)
        assertNull(off.reason(start + 10 * h))
        assertEquals(DebugLog.Reason.FOREVER, off.copy(forever = true).reason(start + 10 * h))
        assertEquals(DebugLog.Reason.MANUAL, off.copy(manual = true).reason(start + 10 * h))
    }

    @Test
    fun manualActivationWritesLog() {
        val ctx = RuntimeEnvironment.getApplication()
        DebugLog.init(ctx)
        DebugLog.setManual(true)
        DebugLog.i("Eintrag nach manueller Aktivierung")
        assertTrue(DebugLog.isActive())
        assertTrue(DebugLog.currentFile!!.readText().contains("Eintrag nach manueller Aktivierung"))
        DebugLog.setManual(false)
    }

    // ---------- 1.3 Sprachen ----------

    @Test
    fun allUiStringsTranslatedInEnglishAndFrench() {
        fun keys(folder: String, file: String, tags: List<String>): Set<String> {
            val f = File("src/main/res/$folder/$file")
            val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(f)
            val out = HashSet<String>()
            for (t in tags) {
                val nl = doc.getElementsByTagName(t)
                for (i in 0 until nl.length) {
                    val e = nl.item(i) as Element
                    if (e.getAttribute("translatable") != "false") out.add(t + ":" + e.getAttribute("name"))
                }
            }
            return out
        }
        for (file in listOf("strings.xml", "arrays.xml")) {
            val de = keys("values", file, listOf("string", "plurals", "string-array"))
            assertTrue(de.isNotEmpty())
            assertEquals("$file en", de, keys("values-en", file, listOf("string", "plurals", "string-array")))
            assertEquals("$file fr", de, keys("values-fr", file, listOf("string", "plurals", "string-array")))
        }
    }

    @Test
    fun defaultUiLanguageDependsOnEdition() {
        val ctx = RuntimeEnvironment.getApplication()
        Prefs.sp(ctx).edit().remove(L10n.KEY).commit()
        assertEquals(if (BuildConfig.FLAVOR == "github") "en" else "de", L10n.current(ctx))
        L10n.set(ctx, "fr")
        assertEquals("fr", L10n.current(ctx))
        assertEquals("Stockage interne", L10n.str(R.string.storage_internal))
        L10n.set(ctx, "en")
        assertEquals("Internal storage", L10n.str(R.string.storage_internal))
        L10n.set(ctx, "de")
        assertEquals("Interner Speicher", L10n.str(R.string.storage_internal))
    }

    @Test
    fun ocrDefaultsFollowConfigOrUiLanguage() {
        assertEquals(listOf("deu", "fra", "eng"), Prefs.defaultOcrLanguages("en", "deu+fra+eng"))
        assertEquals(listOf("deu", "eng"), Prefs.defaultOcrLanguages("de", ""))
        assertEquals(listOf("fra", "eng"), Prefs.defaultOcrLanguages("fr", ""))
        assertEquals(listOf("eng"), Prefs.defaultOcrLanguages("en", ""))
        assertEquals(listOf("eng"), Prefs.defaultOcrLanguages("en", "xyz"))
    }

    @Test
    @Config(qualifiers = "fr")
    fun mainScreenInFrench() {
        val ctx = RuntimeEnvironment.getApplication()
        Prefs.sp(ctx).edit().putBoolean(L10n.KEY_CHOSEN, true).putString(L10n.KEY, "fr").commit()
        val act = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        ShadowLooper.idleMainLooper()
        assertEquals("Réinitialiser", act.findViewById<android.widget.Button>(R.id.btnReset).text.toString())
        assertEquals("Quitter", act.findViewById<android.widget.Button>(R.id.btnExit).text.toString())
        assertEquals("Fichiers d’entrée", act.getString(R.string.input_title))
    }

    @Test
    @Config(qualifiers = "en")
    fun mainScreenInEnglishHasResetAndExit() {
        val ctx = RuntimeEnvironment.getApplication()
        Prefs.sp(ctx).edit().putBoolean(L10n.KEY_CHOSEN, true).commit()
        val act = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        assertEquals("Reset", act.findViewById<android.widget.Button>(R.id.btnReset).text.toString())
        assertEquals("Exit", act.findViewById<android.widget.Button>(R.id.btnExit).text.toString())
        assertEquals(View.VISIBLE, act.findViewById<View>(R.id.btnExit).visibility)
    }

    @Test
    fun languageListInSettingsIsCollapsedByDefault() {
        val act = Robolectric.buildActivity(SettingsActivity::class.java).setup().get()
        ShadowLooper.idleMainLooper()
        val frag = act.supportFragmentManager.findFragmentById(R.id.container) as PreferenceFragmentCompat
        for (t in L10n.SUPPORTED) assertFalse(frag.findPreference<Preference>("ui_lang_$t")!!.isVisible)
        val header = frag.findPreference<Preference>("ui_lang_header")!!
        header.performClick()
        for (t in L10n.SUPPORTED) assertTrue(frag.findPreference<Preference>("ui_lang_$t")!!.isVisible)
        assertNotNull(frag.findPreference<Preference>("log_now"))
        assertNotNull(frag.findPreference<Preference>(DebugLog.KEY_MINUTES))
        assertNotNull(frag.findPreference<Preference>(DebugLog.KEY_FOREVER))
    }

    @Test
    fun firstStartLanguageScreenOnlyInGithubEdition() {
        val ctx = RuntimeEnvironment.getApplication()
        Prefs.sp(ctx).edit().remove(L10n.KEY_CHOSEN).commit()
        val ctrl = Robolectric.buildActivity(MainActivity::class.java).create()
        val next = shadowOf(ctrl.get()).nextStartedActivity
        if (BuildConfig.FLAVOR == "github") {
            assertEquals(LanguageActivity::class.java.name, next.component!!.className)
            assertTrue(ctrl.get().isFinishing)
            // Sprachwahl abschließen → Hauptbildschirm, danach nicht mehr
            val lang = Robolectric.buildActivity(LanguageActivity::class.java, next).setup().get()
            lang.findViewById<View>(R.id.btnContinue).performClick()
            assertEquals(MainActivity::class.java.name, shadowOf(lang).nextStartedActivity.component!!.className)
            assertFalse(LanguageActivity.needed(ctx))
        } else {
            assertTrue(next == null || next.component?.className != LanguageActivity::class.java.name)
            assertFalse(ctrl.get().isFinishing)
            assertFalse(LanguageActivity.needed(ctx))
        }
    }
}

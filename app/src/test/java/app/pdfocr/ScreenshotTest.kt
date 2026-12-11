package app.pdfocr

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import app.pdfocr.io.InputItem
import app.pdfocr.ui.LanguageActivity
import app.pdfocr.ui.MainActivity
import app.pdfocr.ui.SettingsActivity
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper
import java.io.File

/** Erzeugt Bildschirmansichten (nur zur optischen Kontrolle; SCREENSHOT_DIR setzen). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScreenshotTest {
    private val dir = System.getenv("SCREENSHOT_DIR")

    private fun prepare(lang: String) {
        assumeTrue(dir != null)
        val ctx = RuntimeEnvironment.getApplication()
        Prefs.sp(ctx).edit().putBoolean(L10n.KEY_CHOSEN, true).putString(L10n.KEY, lang).commit()
    }

    private fun capture(act: Activity, name: String, h: Int) {
        ShadowLooper.idleMainLooper()
        val root = act.window.decorView
        val w = 1236
        root.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
        root.layout(0, 0, w, h)
        ShadowLooper.idleMainLooper()
        root.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
        root.layout(0, 0, w, h)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bmp))
        File(dir!!).mkdirs()
        File(dir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun main(lang: String) {
        prepare(lang)
        JobRepository.modelsReady.value = true
        JobRepository.modelsStatus.value = ""
        val st = L10n.str(R.string.storage_internal)
        JobRepository.inputs.value = listOf(
            InputItem("content://x/1", "Archive_1987.pdf", 4_812_331, "$st/Download/Scans"),
            InputItem("content://x/2", "Scan_Invoice.pdf", 912_004, "$st/Documents"),
            InputItem("content://x/3", "Annual report 2024 (poor OCR).pdf", 12_400_000, "$st/Scans")
        )
        val now = System.currentTimeMillis()
        JobRepository.update {
            JobState(Phase.RUNNING, 0.47, 83_000, 95_000, 2, 3, "Scan_Invoice.pdf", L10n.str(R.string.stage_page, 3, 5),
                listOf(ResultEntry("Archive_1987.pdf", true, "$st/Download/Scans/Archive_1987_OCR.pdf", "content://y/1",
                    L10n.str(R.string.res_pages, 12, 12) + L10n.str(R.string.res_words, 4210, "41.3"))), now - 83_000, now)
        }
        val act = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        capture(act, "main_$lang", 4300)
        JobRepository.update { JobState() }
    }

    @Test @Config(qualifiers = "+de") fun mainDe() = main("de")
    @Test @Config(qualifiers = "+en") fun mainEn() = main("en")
    @Test @Config(qualifiers = "+fr") fun mainFr() = main("fr")

    @Test
    @Config(qualifiers = "+fr")
    fun settingsFr() {
        prepare("fr")
        val act = Robolectric.buildActivity(SettingsActivity::class.java).setup().get()
        ShadowLooper.idleMainLooper()
        val frag = act.supportFragmentManager.findFragmentById(R.id.container) as PreferenceFragmentCompat
        capture(act, "settings_fr_collapsed", 2745)
        frag.findPreference<Preference>("ui_lang_header")!!.performClick()
        capture(act, "settings_fr_expanded", 9000)
    }

    @Test
    @Config(qualifiers = "+en")
    fun languageScreen() {
        prepare("en")
        val act = Robolectric.buildActivity(LanguageActivity::class.java).setup().get()
        capture(act, "language_en", 2745)
    }
}

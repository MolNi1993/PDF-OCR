package app.pdfocr

import android.net.Uri
import app.pdfocr.core.HocrParser
import app.pdfocr.core.JpegDensity
import app.pdfocr.core.JunkFilter
import app.pdfocr.core.PageRecognizer
import app.pdfocr.io.InputItem
import app.pdfocr.io.Inputs
import app.pdfocr.io.OutTarget
import app.pdfocr.io.Outputs
import app.pdfocr.ui.LogActivity
import app.pdfocr.ui.MainActivity
import app.pdfocr.ui.SettingsActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AppSmokeTest {

    @org.junit.Before
    fun skipLanguagePicker() {
        // GitHub-Ausgabe: Sprachwahl beim ersten Start überspringen (eigener Test in V3FeaturesTest)
        Prefs.sp(RuntimeEnvironment.getApplication()).edit().putBoolean(L10n.KEY_CHOSEN, true).commit()
    }

    @Test
    fun mainActivityStartsAndAddsWithoutReplacing() {
        val ctrl = Robolectric.buildActivity(MainActivity::class.java).setup()
        val act = ctrl.get()
        val a = InputItem("content://x/document/1", "a.pdf", 10, "Ordner")
        val b = InputItem("content://x/document/2", "b.pdf", 10, "Ordner")
        JobRepository.inputs.value = listOf(a)
        // zweite Auswahl ergänzt
        val m = MainActivity::class.java.getDeclaredMethod("addItems", List::class.java, String::class.java)
        m.isAccessible = true
        m.invoke(act, listOf(a, b), "Test")
        assertEquals(listOf("a.pdf", "b.pdf"), JobRepository.inputs.value.map { it.name })
        ctrl.pause().stop().destroy()
    }

    @Test
    fun settingsAndLogActivitiesStart() {
        Robolectric.buildActivity(SettingsActivity::class.java).setup().get()
        DebugLog.start(RuntimeEnvironment.getApplication())
        DebugLog.i("Test-Eintrag")
        Robolectric.buildActivity(LogActivity::class.java).setup().get()
        assertNotNull(DebugLog.currentFile)   // Singleton: Datei des ersten App-Starts im Testprozess
    }

    @Test
    fun outputResolution() {
        val ctx = RuntimeEnvironment.getApplication()
        Prefs.setOutputTree(ctx, null)
        fun item(docId: String) = InputItem(
            Uri.Builder().scheme("content").authority(Inputs.EXT_AUTH).appendPath("document").appendPath(docId).build().toString(),
            docId.substringAfterLast('/'), 1, ""
        )
        val dl = Outputs.resolve(ctx, item("primary:Download/Scans/brief.pdf"))
        assertEquals("Download/Scans/", (dl.target as OutTarget.Media).relativePath)
        val docs = Outputs.resolve(ctx, item("primary:Documents/x.pdf"))
        assertEquals("Documents/", (docs.target as OutTarget.Media).relativePath)
        val other = Outputs.resolve(ctx, item("primary:Scans/2026/x.pdf"))
        assertNull(other.target)
        assertEquals("primary:Scans/2026", other.needsGrantDocId)
        val viaOverride = Outputs.resolve(ctx, item("primary:Scans/2026/x.pdf"),
            mapOf("primary:Scans/2026" to OutTarget.Media("Download/", "DL")))
        assertNotNull(viaOverride.target)
        val folderItem = InputItem("content://t/document/1", "y.pdf", 1, "", "content://${Inputs.EXT_AUTH}/tree/primary%3AScans", "primary:Scans")
        assertTrue(Outputs.resolve(ctx, folderItem).target is OutTarget.Tree)
        assertEquals("brief_OCR.pdf", Outputs.outputName(ctx, "brief.PDF"))
        assertEquals(L10n.str(R.string.storage_internal) + "/Scans/2026", Inputs.labelForDocId(Inputs.EXT_AUTH, "primary:Scans/2026"))
    }

    @Test
    fun hocrVerticalLinesAreDetected() {
        val hocr = """<div class='ocr_page' title='bbox 0 0 1000 2000'><p class='ocr_par' lang='deu'>
            <span class='ocr_line' title="bbox 900 100 950 900; baseline 180.5 -3068.5; x_size 47; x_descenders 9; x_ascenders 9">
            <span class='ocrx_word' title='bbox 900 100 950 300; x_wconf 90'>Fir</span>
            <span class='ocrx_word' title='bbox 900 320 950 600; x_wconf 91'>Fragen&amp;Co</span></span></p></div>"""
        val page = HocrParser.parse(hocr)
        assertEquals(2, page.wordCount)
        assertEquals("Fragen&Co", page.allWords()[1].text)
        val vi = PageRecognizer.verticalInfo(page)
        assertTrue(vi.fraction > 0.99 && vi.downward)
        val placed = PageRecognizer.place(page, 0, 1000, 2000)
        val w = placed[0].lines[0].words[0]
        assertEquals(0.0, w.dx, 1e-9); assertEquals(1.0, w.dy, 1e-9)   // liest von oben nach unten
    }

    @Test
    fun jpegDensityIsRead() {
        // minimaler JFIF-Kopf: 300 dpi
        val jfif = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0, 16,
            'J'.code.toByte(), 'F'.code.toByte(), 'I'.code.toByte(), 'F'.code.toByte(), 0, 1, 1, 1, 0x01, 0x2C, 0x01, 0x2C, 0, 0,
            0xFF.toByte(), 0xDA.toByte())
        assertEquals(300.0, JpegDensity.parse(jfif, jfif.size)!!, 1e-9)
        val noUnit = jfif.copyOf().also { it[13] = 0 }
        assertNull(JpegDensity.parse(noUnit, noUnit.size))
    }

    @Test
    fun junkIsRemovedButTextKept() {
        val hocr = """<div class='ocr_page' title='bbox 0 0 2480 3508'>
            <p class='ocr_par'><span class='ocr_line' title="bbox 10 5 300 20; baseline 0 -2; x_size 15">
              <span class='ocrx_word' title='bbox 10 5 60 20; x_wconf 31'>een?</span><span class='ocrx_word' title='bbox 80 5 300 20; x_wconf 22'>egenen</span></span></p>
            <p class='ocr_par'><span class='ocr_line' title="bbox 280 1203 1300 1250; baseline 0 -9; x_size 46">
              <span class='ocrx_word' title='bbox 280 1203 400 1250; x_wconf 96'>nous</span>
              <span class='ocrx_word' title='bbox 420 1203 640 1250; x_wconf 96'>remercions.</span>
              <span class='ocrx_word' title='bbox 1290 1212 1296 1222; x_wconf 60'>’</span></span>
            <span class='ocr_line' title="bbox 280 1260 1300 1305; baseline 0 -9; x_size 46">
              <span class='ocrx_word' title='bbox 280 1260 500 1305; x_wconf 55'>schwach</span>
              <span class='ocrx_word' title='bbox 520 1260 700 1305; x_wconf 90'>erkannt</span></span></p></div>"""
        val r = JunkFilter.clean(HocrParser.parse(hocr))
        assertEquals(listOf("nous", "remercions.", "schwach", "erkannt"), r.page.allWords().map { it.text })
    }
}

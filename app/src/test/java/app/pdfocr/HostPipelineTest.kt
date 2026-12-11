package app.pdfocr

import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import app.pdfocr.core.OcrSettings
import app.pdfocr.core.PdfOcrProcessor
import app.pdfocr.core.TextMode
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Ende-zu-Ende-Test der Verarbeitung mit echten PDFs und echter Tesseract-Erkennung (auf dem Entwicklungsrechner).
 * Aufruf: FIXTURES_DIR=… TESSDATA_DIR=… TEST_OUT_DIR=… FONT_FILE=… ./gradlew testGithubDebugUnitTest --tests '*HostPipelineTest*'
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HostPipelineTest {
    private val fixtures = System.getenv("FIXTURES_DIR")?.let { File(it) }
    private val tessdata = System.getenv("TESSDATA_DIR")
    private val outDir = File(System.getenv("TEST_OUT_DIR") ?: "build/test-out")
    private val fontFile = File(System.getenv("FONT_FILE") ?: "src/main/assets/fonts/DejaVuSans.ttf")
    private val langs = (System.getenv("OCR_LANGS") ?: "deu+fra+ita+eng")

    @Before
    fun setUp() {
        PDFBoxResourceLoader.init(RuntimeEnvironment.getApplication())
    }

    private fun run(name: String, mode: TextMode = TextMode.AUTO, suffix: String = "_OCR", fixturesDir: File? = fixtures) {
        assumeTrue("FIXTURES_DIR/TESSDATA_DIR nicht gesetzt", fixturesDir != null && tessdata != null)
        val input = File(fixturesDir, "$name.pdf")
        assumeTrue("fehlt: $input", input.exists())
        outDir.mkdirs()
        val output = File(outDir, "$name$suffix.pdf")
        val logF = File(outDir, "$name$suffix.log")
        val logLines = StringBuilder()
        val log: (String) -> Unit = { s -> synchronized(logLines) { logLines.append(s).append('\n') }; println(s) }
        val settings = OcrSettings(languages = langs.split('+'), textMode = mode)
        val engines = List(2) { CliTesseract(tessdata!!, langs) }
        val t0 = System.currentTimeMillis()
        val proc = PdfOcrProcessor(settings, engines, { f -> HostRasterizer(f) }, { fontFile.inputStream() }, log, AtomicBoolean(false))
        val r = proc.process(input, output, File(outDir, "tmp-$name")) { done, total, stage -> }
        log("ERGEBNIS $name: Seiten=${r.pages} OCR=${r.pagesOcr} übersprungen=${r.pagesSkipped} bereinigt=${r.pagesStripped} " +
            "Fehler=${r.pagesFailed} vergrößert/verkleinert=${r.pagesResized} Wörter=${r.words} Tags=${r.tagged} Gliederung=${r.outlineKept} Zeit=${System.currentTimeMillis() - t0} ms")
        logF.writeText(logLines.toString())
        check(output.length() > 0)
        check(r.pagesFailed == 0) { "Seitenfehler: ${r.warnings}" }
        check(r.outlineKept)
    }

    @Test fun scan() = run("scan_de_fr")
    @Test fun badOcr() = run("bad_ocr")
    @Test fun bornDigital() = run("born_digital")
    @Test fun rotated() = run("rotated")
    @Test fun encrypted() = run("encrypted_owner")
    @Test fun uneven() = run("photo_uneven")
    @Test fun forceMode() = run("bad_ocr", TextMode.FORCE, "_FORCE")
    @Test fun bigMixed() = run("big_mixed")
    @Test fun giantPage() = run("giant_page")

    /** Alle PDFs aus EXTRA_DIR verarbeiten (eigene Dateien lokal prüfen; Ausgabe nach TEST_OUT_DIR). */
    @Test
    fun extra() {
        val dir = System.getenv("EXTRA_DIR")?.let { File(it) }
        assumeTrue(dir != null && dir.isDirectory && tessdata != null)
        for (f in dir!!.listFiles { x -> x.name.lowercase().endsWith(".pdf") }!!.sorted()) {
            run(f.nameWithoutExtension, fixturesDir = dir)
        }
    }
}

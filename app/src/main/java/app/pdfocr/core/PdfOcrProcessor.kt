package app.pdfocr.core

import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import java.io.Closeable
import java.io.File
import java.io.InputStream
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

enum class TextMode { AUTO, FORCE }

data class OcrSettings(
    val languages: List<String> = listOf("eng"),
    val textMode: TextMode = TextMode.AUTO,
    val dpi: Int = 0,                 // 0 = automatisch (300–450 dpi je nach Quelle)
    val thorough: Boolean = true,     // Drehungserkennung + zweiter Durchgang
    val maxPixels: Int = 40_000_000,
    val tagging: Boolean = true,
    val normalizePages: Boolean = true,   // übergroße Bildseiten (72-dpi-Konvertierung) auf echte Größe bringen
    val rasterJpegQuality: Int = 88
) {
    val tessLangString get() = languages.joinToString("+")
}

/** Seitenrenderer (Android: PdfRenderer, Tests: pdftoppm). Muss threadsicher sein. */
interface PageRasterizer : Closeable {
    val pageCount: Int
    fun renderGray(page: Int, widthPx: Int, heightPx: Int): GrayImage
    fun renderJpeg(page: Int, widthPx: Int, heightPx: Int, quality: Int): ByteArray
}

enum class PageAction { OCR, OCR_FILTERED, SKIP, RASTERIZE_OCR }

class FileResult(
    val pages: Int,
    val pagesOcr: Int,
    val pagesSkipped: Int,
    val pagesStripped: Int,
    val pagesFailed: Int,
    val pagesResized: Int,
    val words: Int,
    val tagged: Boolean,
    val outlineKept: Boolean,
    val warnings: List<String>
)

/** Fortschrittsstufen (sprachneutrale Schlüssel; die Oberfläche übersetzt sie). */
object Stage {
    const val ANALYSE = "analyse"
    const val OCR = "ocr"
    const val TEXT_LAYER = "textlayer"
    const val SAVE = "save"
    const val DONE = "done"
    private const val PAGE = "page:"
    fun page(no: Int, total: Int) = "$PAGE$no/$total"
    /** (Seite, Seiten) aus einem Seiten-Schlüssel, sonst null. */
    fun parsePage(s: String): Pair<Int, Int>? = if (!s.startsWith(PAGE)) null else
        s.removePrefix(PAGE).split('/').let { p -> p.getOrNull(0)?.toIntOrNull()?.let { a -> p.getOrNull(1)?.toIntOrNull()?.let { b -> a to b } } }
}

class OcrCancelledException : Exception("Abgebrochen")
class PdfPasswordException : Exception("Die PDF-Datei ist mit einem Kennwort geschützt.")

/**
 * Verarbeitet eine PDF-Datei: Analyse → alte OCR-Ebene entfernen → Seiten rendern → Tesseract (parallel)
 * → neue unsichtbare Textebene + Strukturbaum → speichern. Die Seitenobjekte bleiben erhalten, dadurch
 * bleiben Gliederung (Lesezeichen), Links, Anmerkungen, Formulare und Seitenbeschriftungen unverändert.
 */
class PdfOcrProcessor(
    private val settings: OcrSettings,
    private val engines: List<OcrEngine>,
    private val rasterizerFactory: (File) -> PageRasterizer,
    private val fontProvider: () -> InputStream,
    private val log: (String) -> Unit,
    private val cancel: AtomicBoolean
) {
    /** Fortschritt: erledigte Seiten (mit Bruchteilen), Gesamtseiten, Beschreibung. */
    fun interface Progress {
        fun update(done: Double, total: Int, stage: String)
    }

    private class Plan(val index: Int, val page: PDPage, val geom: PageGeometry, val info: PageContentInfo) {
        var action = PageAction.OCR
        var dpi = 300
        var filter: List<RectD>? = null
        var visibleChars = 0
        var widthPx = 0
        var heightPx = 0
        var result: RecognizedPage? = null
        var error: String? = null
    }

    fun process(input: File, output: File, tmpDir: File, progress: Progress): FileResult {
        val warnings = ArrayList<String>()
        tmpDir.mkdirs()
        val mem = MemoryUsageSetting.setupMixed(96L * 1024 * 1024).setTempDir(tmpDir)
        val doc = try {
            PDDocument.load(input, "", mem)
        } catch (e: InvalidPasswordException) {
            throw PdfPasswordException()
        }
        var rasterizer: PageRasterizer? = null
        try {
            if (doc.isEncrypted) {
                log("  Verschlüsselte PDF (ohne Öffnungskennwort) – Schutz wird für die Ausgabe entfernt.")
                doc.isAllSecurityToBeRemoved = true
            }
            val n = doc.numberOfPages
            log("  Seiten: $n, PDF-Version ${doc.version}")
            val hadOutline = doc.documentCatalog.documentOutline?.firstChild != null
            val hadStructure = TagCollector.hasStructure(doc)
            if (hadOutline) log("  Gliederung (Lesezeichen) vorhanden – bleibt erhalten.")
            if (hadStructure) log("  Vorhandener Strukturbaum (Tagged PDF) gefunden.")

            // 1. Analyse und Entfernen alter OCR-Ebenen
            progress.update(0.0, n, Stage.ANALYSE)
            val cp = ContentProcessor(doc, log)
            val collector = VisibleTextCollector()
            val plans = ArrayList<Plan>(n)
            var stripped = 0
            val resized = HashMap<com.tom_roush.pdfbox.cos.COSDictionary, Double>()
            for (i in 0 until n) {
                if (cancel.get()) throw OcrCancelledException()
                val page = doc.getPage(i)
                var geom = geometryOf(page)
                val strip = settings.textMode == TextMode.AUTO
                val info = cp.process(page, geom, strip)
                if (settings.normalizePages) {
                    PageNormalizer.decide(geom, info)?.let { d ->
                        val before = geom
                        PageNormalizer.apply(doc, page, d.scale)
                        geom = geometryOf(page)
                        info.largestImageDpi /= d.scale
                        resized[page.cosObject] = d.scale
                        log(
                            "  Seite ${i + 1}: übergroß ${fmt(before.displayW)}×${fmt(before.displayH)} pt (${cm(before.displayW)}×${cm(before.displayH)} cm) " +
                                "→ ${fmt(geom.displayW)}×${fmt(geom.displayH)} pt (${cm(geom.displayW)}×${cm(geom.displayH)} cm), Faktor ${"%.4f".format(d.scale)} – ${d.reason}"
                        )
                    }
                }
                val plan = Plan(i, page, geom, info)
                if (info.removedTextOps > 0) stripped++
                if (settings.textMode == TextMode.FORCE) {
                    plan.action = PageAction.RASTERIZE_OCR
                } else {
                    if (info.visibleTextOps > 0 || info.parseError != null) {
                        try {
                            collector.collect(doc, i)
                            plan.visibleChars = collector.chars
                            if (collector.chars > 0) plan.filter = ArrayList(collector.boxes)
                        } catch (e: Throwable) {
                            log("  Seite ${i + 1}: Textanalyse fehlgeschlagen (${e.message})")
                        }
                    }
                    plan.action = when {
                        plan.visibleChars == 0 -> PageAction.OCR
                        info.imageCoverage >= 0.15 -> PageAction.OCR_FILTERED
                        else -> PageAction.SKIP
                    }
                }
                plan.dpi = chooseDpi(plan)
                plan.widthPx = max(1, (geom.displayW * plan.dpi / 72.0).roundToInt())
                plan.heightPx = max(1, (geom.displayH * plan.dpi / 72.0).roundToInt())
                log(
                    "  Seite ${i + 1}: ${fmt(geom.displayW)}×${fmt(geom.displayH)} pt, /Rotate ${geom.rot}, $info" +
                        (if (plan.visibleChars > 0) ", echte Zeichen ${plan.visibleChars}" else "") +
                        " → ${actionText(plan.action)}" + (if (plan.action != PageAction.SKIP) " @ ${plan.dpi} dpi" else "")
                )
                plans.add(plan)
            }

            if (resized.isNotEmpty()) PageNormalizer.scaleDestinations(doc, resized)

            val ocrPlans = plans.filter { it.action != PageAction.SKIP }
            val skipped = n - ocrPlans.size
            progress.update(0.0, n, Stage.OCR)

            // 2. Renderer öffnen (Fallback: von PdfBox reparierte/entschlüsselte Kopie)
            if (ocrPlans.isNotEmpty()) {
                rasterizer = openRasterizer(input, doc, n, tmpDir)
            }

            // 3. Texterkennung parallel
            if (ocrPlans.isNotEmpty()) runOcr(ocrPlans, rasterizer!!, n, skipped, progress)
            if (cancel.get()) throw OcrCancelledException()

            // 4. Textebenen schreiben
            progress.update((n - 0.02 * n), n, Stage.TEXT_LAYER)
            val fresh = settings.tagging && ocrPlans.size == n && plans.all {
                it.action == PageAction.RASTERIZE_OCR || (it.action == PageAction.OCR && it.visibleChars == 0)
            }
            val docLang = OcrLayerWriter.langTag(settings.languages.firstOrNull()) ?: "de"
            val tags = if (fresh) TagCollector(docLang) else null
            if (hadStructure && (fresh || stripped > 0 || ocrPlans.isNotEmpty())) {
                TagCollector.removeStructure(doc)
                log("  Alter Strukturbaum entfernt" + (if (fresh) " und neu aufgebaut." else " (Seiten gemischt, keine neuen Tags)."))
            }
            val font = LayerFont(doc, fontProvider())
            val writer = OcrLayerWriter(doc, font)
            var words = 0
            var failed = 0
            for ((idx, p) in plans.withIndex()) {
                if (cancel.get()) throw OcrCancelledException()
                if (p.action == PageAction.SKIP) continue
                val r = p.result
                if (r == null) {
                    failed++
                    warnings.add("Seite ${idx + 1}: ${p.error ?: "keine Erkennung"}")
                    continue
                }
                if (p.action == PageAction.RASTERIZE_OCR) {
                    val rdpi = min(p.dpi, 300)
                    val w = max(1, (p.geom.displayW * rdpi / 72.0).roundToInt())
                    val h = max(1, (p.geom.displayH * rdpi / 72.0).roundToInt())
                    val jpeg = rasterizer!!.renderJpeg(idx, w, h, settings.rasterJpegQuality)
                    PageRasterReplacer.replace(doc, p.page, p.geom, jpeg, w, h)
                }
                val st = writer.write(
                    p.page, p.geom, p.widthPx, p.heightPx, r.pars,
                    if (p.action == PageAction.OCR_FILTERED) p.filter else null,
                    tags, artifactWrap = tags != null
                )
                words += st.words
                if (st.filtered > 0) log("  Seite ${idx + 1}: ${st.filtered} Wörter verworfen (bereits als echter Text vorhanden)")
            }
            font.finish()
            if (tags != null) {
                tags.build(doc, plans.map { it.page })
                log("  Strukturbaum (Tagged PDF) erstellt, Sprache $docLang.")
            }
            val catalog = doc.documentCatalog
            if (catalog.language.isNullOrBlank()) catalog.language = docLang
            if (doc.version < 1.5f) doc.version = 1.5f

            // 5. Speichern
            progress.update(n - 0.01 * n, n, Stage.SAVE)
            output.parentFile?.mkdirs()
            doc.save(output)
            val outlineKept = !hadOutline || doc.documentCatalog.documentOutline?.firstChild != null
            progress.update(n.toDouble(), n, Stage.DONE)
            return FileResult(n, ocrPlans.size - failed, skipped, stripped, failed, resized.size, words, tags != null, outlineKept, warnings)
        } finally {
            try { rasterizer?.close() } catch (_: Throwable) {}
            try { doc.close() } catch (_: Throwable) {}
        }
    }

    private fun openRasterizer(input: File, doc: PDDocument, n: Int, tmpDir: File): PageRasterizer {
        try {
            val r = rasterizerFactory(input)
            if (r.pageCount == n) return r
            log("  Renderer meldet ${r.pageCount} statt $n Seiten – verwende reparierte Kopie.")
            r.close()
        } catch (e: Throwable) {
            log("  Renderer konnte die Datei nicht öffnen (${e.javaClass.simpleName}: ${e.message}) – verwende von PdfBox gespeicherte Kopie.")
        }
        val copy = File(tmpDir, "render-copy.pdf")
        doc.save(copy)
        val r = rasterizerFactory(copy)
        if (r.pageCount != n) {
            r.close()
            throw IllegalStateException("Seitenzahl uneinheitlich (${r.pageCount} statt $n)")
        }
        return r
    }

    private fun runOcr(ocrPlans: List<Plan>, rasterizer: PageRasterizer, n: Int, skipped: Int, progress: Progress) {
        val workers = max(1, min(engines.size, ocrPlans.size))
        val queue = ConcurrentLinkedQueue(ocrPlans.indices.toList())
        val partial = DoubleArray(ocrPlans.size)
        val completed = AtomicInteger(0)
        val lock = Any()
        fun report(stage: String) {
            val sum: Double
            synchronized(lock) { sum = partial.sum() }
            progress.update(skipped + sum, n, stage)
        }
        val pool = Executors.newFixedThreadPool(workers) { r -> Thread(r, "ocr-worker").apply { priority = Thread.NORM_PRIORITY - 1 } }
        try {
            val futures = (0 until workers).map { wi ->
                pool.submit {
                    val engine = engines[wi]
                    val recognizer = PageRecognizer(engine, settings.thorough, log)
                    while (!cancel.get()) {
                        val k = queue.poll() ?: break
                        val plan = ocrPlans[k]
                        val pageNo = plan.index + 1
                        val t0 = System.currentTimeMillis()
                        try {
                            val img = rasterizer.renderGray(pageNo - 1, plan.widthPx, plan.heightPx)
                            val t1 = System.currentTimeMillis()
                            val res = recognizer.recognize(img, plan.dpi) { f ->
                                synchronized(lock) { partial[k] = f.coerceIn(0.0, 0.999) }
                                report(Stage.page(pageNo, n))
                            }
                            plan.result = res
                            log(
                                "  Seite $pageNo: ${res.words} Wörter, Konfidenz ${res.meanConf}" +
                                    (if (res.rotation != 0) ", Drehung ${res.rotation}°" else "") +
                                    " [${res.passes}] – Rendern ${t1 - t0} ms, OCR ${System.currentTimeMillis() - t1} ms (${plan.widthPx}×${plan.heightPx} px)"
                            )
                        } catch (e: Throwable) {
                            if (cancel.get()) break
                            plan.error = "${e.javaClass.simpleName}: ${e.message}"
                            log("  Seite $pageNo: FEHLER ${plan.error}")
                        } finally {
                            synchronized(lock) { partial[k] = 1.0 }
                            completed.incrementAndGet()
                            report(Stage.page(pageNo, n))
                        }
                    }
                }
            }
            for (f in futures) {
                while (true) {
                    try {
                        f.get(500, TimeUnit.MILLISECONDS); break
                    } catch (e: java.util.concurrent.TimeoutException) {
                        if (cancel.get()) engines.forEach { try { it.cancel() } catch (_: Throwable) {} }
                    } catch (e: java.util.concurrent.ExecutionException) {
                        log("  Arbeitsthread-Fehler: ${e.cause}")
                        break
                    }
                }
            }
        } finally {
            pool.shutdownNow()
        }
    }

    private fun chooseDpi(p: Plan): Int {
        val info = p.info
        var dpi = when {
            settings.dpi > 0 -> settings.dpi
            info.largestImageDpi > 0 && info.imageCoverage >= 0.3 -> info.largestImageDpi.roundToInt().coerceIn(300, 450)
            else -> 350
        }
        val area = p.geom.displayW * p.geom.displayH
        if (area > 0) {
            val px = area * (dpi / 72.0) * (dpi / 72.0)
            if (px > settings.maxPixels) dpi = max(100, floor(72.0 * sqrt(settings.maxPixels / area)).toInt())
        }
        return dpi
    }

    private fun actionText(a: PageAction) = when (a) {
        PageAction.OCR -> "OCR"
        PageAction.OCR_FILTERED -> "OCR (ohne vorhandenen echten Text)"
        PageAction.SKIP -> "übersprungen (echter Text vorhanden)"
        PageAction.RASTERIZE_OCR -> "als Bild neu aufbauen + OCR"
    }

    private fun fmt(d: Double) = "%.0f".format(d)
    private fun cm(pt: Double) = "%.1f".format(pt / 72.0 * 2.54)

    private fun geometryOf(page: PDPage): PageGeometry {
        val crop = page.cropBox
        return PageGeometry(
            crop.lowerLeftX.toDouble(), crop.lowerLeftY.toDouble(),
            crop.upperRightX.toDouble(), crop.upperRightY.toDouble(), page.rotation
        )
    }

}

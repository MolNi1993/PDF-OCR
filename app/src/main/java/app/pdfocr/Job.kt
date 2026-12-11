package app.pdfocr

import android.content.Context
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import app.pdfocr.core.OcrCancelledException
import app.pdfocr.core.OcrEngine
import app.pdfocr.core.PdfOcrProcessor
import app.pdfocr.core.PdfPasswordException
import app.pdfocr.core.Stage
import app.pdfocr.engine.AndroidRasterizer
import app.pdfocr.engine.Tessdata
import app.pdfocr.engine.TesseractEngine
import app.pdfocr.io.InputItem
import app.pdfocr.io.OutTarget
import app.pdfocr.io.Outputs
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.atomic.AtomicBoolean

class ResultEntry(
    val inputName: String,
    val ok: Boolean,
    val outputLabel: String?,
    val outputUri: String?,
    val detail: String
)

enum class Phase { IDLE, PREPARING, RUNNING, DONE, CANCELLED, ERROR }

data class JobState(
    val phase: Phase = Phase.IDLE,
    val fraction: Double = 0.0,
    val elapsedMs: Long = 0,
    val etaMs: Long = -1,
    val fileIndex: Int = 0,
    val fileCount: Int = 0,
    val fileName: String = "",
    val detail: String = "",
    val results: List<ResultEntry> = emptyList(),
    val startedAt: Long = 0,
    val updatedAt: Long = 0
) {
    /** Laufend berechnete vergangene Zeit. */
    fun elapsedNow(): Long = if (running && startedAt > 0) System.currentTimeMillis() - startedAt else elapsedMs

    /** Laufend berechnete Restzeit (−1 = noch unbekannt). */
    fun etaNow(): Long = if (!running) etaMs else if (etaMs < 0) -1 else maxOf(0L, etaMs - (System.currentTimeMillis() - updatedAt))

    val running get() = phase == Phase.PREPARING || phase == Phase.RUNNING
}

class JobRequest(val items: List<InputItem>, val targets: Map<String, OutTarget>)

/** Gemeinsamer Zustand zwischen Oberfläche und Hintergrunddienst. */
object JobRepository {
    private val _state = MutableStateFlow(JobState())
    val state: StateFlow<JobState> = _state.asStateFlow()
    val inputs = MutableStateFlow<List<InputItem>>(emptyList())
    val modelsReady = MutableStateFlow(false)
    val modelsStatus = MutableStateFlow("")

    @Volatile
    var pending: JobRequest? = null
    val cancel = AtomicBoolean(false)

    fun update(f: (JobState) -> JobState) {
        synchronized(this) { _state.value = f(_state.value) }
    }

    fun reset() {
        if (!_state.value.running) _state.value = JobState()
    }
}

/** Führt einen Auftrag aus (im Hintergrunddienst). */
class JobRunner(private val ctx: Context) {
    private val log: (String) -> Unit = { DebugLog.i(it) }

    fun run(req: JobRequest) {
        val cancel = JobRepository.cancel
        cancel.set(false)
        val t0 = System.currentTimeMillis()
        val items = req.items
        val settings = Prefs.ocrSettings(ctx)
        val workers = Prefs.workers(ctx)
        log("=== Auftrag: ${items.size} Datei(en), Sprachen ${settings.tessLangString}, Modus ${settings.textMode}, " +
            "dpi ${if (settings.dpi == 0) "auto" else settings.dpi}, gründlich ${settings.thorough}, $workers parallel, Tags ${settings.tagging}")
        JobRepository.update { JobState(Phase.PREPARING, fileCount = items.size, detail = L10n.str(R.string.job_starting), startedAt = t0, updatedAt = t0) }

        val results = ArrayList<ResultEntry>()
        val work = File(ctx.cacheDir, "job").apply { deleteRecursively(); mkdirs() }
        var engines: List<OcrEngine> = emptyList()
        var etaSmoothed = -1.0
        try {
            if (!Tessdata.isInstalled(ctx)) Tessdata.install(ctx) { _, _ -> }
            // Seitenzahlen vorab (für Gesamtfortschritt)
            val pageCounts = IntArray(items.size) { i -> countPages(Uri.parse(items[i].uri)) }
            var totalPages = pageCounts.sum().coerceAtLeast(1)
            log("Seiten insgesamt (vorab): $totalPages")

            // Tesseract-Instanzen parallel starten
            val tInit = System.currentTimeMillis()
            val dataPath = Tessdata.dataPath(ctx).absolutePath
            val pool = Executors.newFixedThreadPool(workers)
            try {
                val fs: List<Future<OcrEngine>> = (0 until workers).map { pool.submit<OcrEngine> { TesseractEngine(dataPath, settings.tessLangString) } }
                engines = fs.map { it.get() }
            } finally {
                pool.shutdown()
            }
            log("Engine: ${engines.first().description}; $workers Instanz(en) in ${System.currentTimeMillis() - tInit} ms gestartet")

            var pagesBefore = 0
            for ((i, item) in items.withIndex()) {
                if (cancel.get()) throw OcrCancelledException()
                val fStart = System.currentTimeMillis()
                JobRepository.update {
                    it.copy(phase = Phase.RUNNING, fileIndex = i + 1, fileName = item.name, detail = L10n.str(R.string.job_reading))
                }
                log("--- Datei ${i + 1}/${items.size}: ${item.name} (${item.size} Bytes) aus ${item.folderLabel}")
                val inFile = File(work, "in.pdf")
                val outFile = File(work, "out.pdf")
                val tmp = File(work, "tmp")
                try {
                    ctx.contentResolver.openInputStream(Uri.parse(item.uri)).use { inp ->
                        requireNotNull(inp) { "Datei nicht lesbar" }
                        inFile.outputStream().use { inp.copyTo(it, 1 shl 20) }
                    }
                    val proc = PdfOcrProcessor(settings, engines, { f -> AndroidRasterizer(f) }, { ctx.assets.open("fonts/DejaVuSans.ttf") }, log, cancel)
                    val r = proc.process(inFile, outFile, tmp) { done, total, stage ->
                        if (total != pageCounts[i]) {
                            totalPages += total - pageCounts[i]; pageCounts[i] = total
                        }
                        val frac = ((pagesBefore + done) / totalPages.toDouble()).coerceIn(0.0, 1.0)
                        val el = System.currentTimeMillis() - t0
                        val eta = if (frac > 0.005 && el > 2500) el * (1 - frac) / frac else -1.0
                        etaSmoothed = if (eta < 0) -1.0 else if (etaSmoothed < 0) eta else etaSmoothed * 0.8 + eta * 0.2
                        JobRepository.update {
                            it.copy(fraction = frac, elapsedMs = el, etaMs = etaSmoothed.toLong(), detail = stageText(stage), updatedAt = System.currentTimeMillis())
                        }
                    }
                    if (cancel.get()) throw OcrCancelledException()
                    JobRepository.update { it.copy(detail = L10n.str(R.string.job_saving)) }
                    val target = req.targets[item.uri] ?: Outputs.resolve(ctx, item).let { it.target ?: it.fallback }
                    val name = Outputs.outputName(ctx, item.name)
                    val written = try {
                        Outputs.write(ctx, target, name, outFile, item.uri)
                    } catch (e: Throwable) {
                        if (target is OutTarget.Media && target.relativePath == "Download/") throw e
                        DebugLog.e("Schreiben nach ${target.label} fehlgeschlagen – Ausweichziel Download", e)
                        Outputs.write(ctx, Outputs.downloadTarget(), name, outFile, item.uri)
                    }
                    val sec = (System.currentTimeMillis() - fStart) / 1000.0
                    val detail = buildString {
                        append(L10n.str(R.string.res_pages, r.pages, r.pagesOcr))
                        if (r.pagesSkipped > 0) append(L10n.str(R.string.res_skipped, r.pagesSkipped))
                        if (r.pagesStripped > 0) append(L10n.str(R.string.res_stripped, r.pagesStripped))
                        if (r.pagesResized > 0) append(L10n.str(R.string.res_resized, r.pagesResized))
                        if (r.pagesFailed > 0) append(L10n.str(R.string.res_failed, r.pagesFailed))
                        append(L10n.str(R.string.res_words, r.words, String.format(java.util.Locale.forLanguageTag(L10n.current(ctx)), "%.1f", sec)))
                    }
                    log("Gespeichert: ${written.label} (${outFile.length()} Bytes) – $detail")
                    results.add(ResultEntry(item.name, r.pagesFailed == 0, written.label, written.uri.toString(), detail))
                } catch (e: OcrCancelledException) {
                    throw e
                } catch (e: PdfPasswordException) {
                    log("Übersprungen: ${e.message}")
                    results.add(ResultEntry(item.name, false, null, null, L10n.str(R.string.err_password)))
                } catch (e: OutOfMemoryError) {
                    DebugLog.e("Speicher reicht nicht: ${item.name}", e)
                    results.add(ResultEntry(item.name, false, null, null, L10n.str(R.string.err_oom)))
                } catch (e: Throwable) {
                    DebugLog.e("Datei fehlgeschlagen: ${item.name}", e)
                    results.add(ResultEntry(item.name, false, null, null, L10n.str(R.string.err_generic, "${e.javaClass.simpleName}: ${e.message}")))
                } finally {
                    inFile.delete(); outFile.delete(); tmp.deleteRecursively()
                    pagesBefore += pageCounts[i]
                    JobRepository.update { it.copy(results = ArrayList(results)) }
                }
            }
            val el = System.currentTimeMillis() - t0
            log("=== Auftrag fertig in ${el / 1000} s: ${results.count { it.ok }}/${items.size} erfolgreich")
            JobRepository.update {
                it.copy(phase = Phase.DONE, fraction = 1.0, elapsedMs = el, etaMs = 0, detail = L10n.str(R.string.stage_done), results = ArrayList(results))
            }
        } catch (e: OcrCancelledException) {
            log("=== Auftrag abgebrochen")
            JobRepository.update {
                it.copy(phase = Phase.CANCELLED, elapsedMs = System.currentTimeMillis() - t0, etaMs = -1, detail = L10n.str(R.string.prog_cancelled), results = ArrayList(results))
            }
        } catch (e: Throwable) {
            DebugLog.e("Auftrag fehlgeschlagen", e)
            JobRepository.update {
                it.copy(phase = Phase.ERROR, elapsedMs = System.currentTimeMillis() - t0, etaMs = -1,
                    detail = L10n.str(R.string.err_generic, "${e.javaClass.simpleName}: ${e.message}"), results = ArrayList(results))
            }
        } finally {
            engines.forEach { try { it.close() } catch (_: Throwable) {} }
            work.deleteRecursively()
        }
    }

    /** Fortschrittsstufe aus dem Kern in der Oberflächensprache. */
    private fun stageText(stage: String): String {
        Stage.parsePage(stage)?.let { (p, n) -> return L10n.str(R.string.stage_page, p, n) }
        return when (stage) {
            Stage.ANALYSE -> L10n.str(R.string.stage_analyse)
            Stage.OCR -> L10n.str(R.string.stage_ocr)
            Stage.TEXT_LAYER -> L10n.str(R.string.stage_textlayer)
            Stage.SAVE -> L10n.str(R.string.stage_saving)
            Stage.DONE -> L10n.str(R.string.stage_done)
            else -> stage
        }
    }

    private fun countPages(uri: Uri): Int = try {
        ctx.contentResolver.openFileDescriptor(uri, "r")?.use { pfd -> PdfRenderer(pfd).use { it.pageCount } } ?: 1
    } catch (e: Throwable) {
        1
    }
}

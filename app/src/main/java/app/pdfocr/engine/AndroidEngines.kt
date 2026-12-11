package app.pdfocr.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.googlecode.tesseract.android.TessBaseAPI
import app.pdfocr.BuildConfig
import app.pdfocr.DebugLog
import app.pdfocr.core.GrayImage
import app.pdfocr.core.OcrEngine
import app.pdfocr.core.PageRasterizer
import java.io.ByteArrayOutputStream
import java.io.File

/** Sprachmodelle (tessdata_best) aus der APK einmalig in den App-Speicher kopieren (Tesseract braucht echte Dateien). */
object Tessdata {
    fun dataPath(ctx: Context) = File(ctx.filesDir, "tesseract")
    private fun dir(ctx: Context) = File(dataPath(ctx), "tessdata")

    fun isInstalled(ctx: Context): Boolean {
        val marker = File(dataPath(ctx), "version")
        return marker.exists() && marker.readText().trim() == BuildConfig.VERSION_CODE.toString()
    }

    /** @return Anzahl kopierter Dateien */
    fun install(ctx: Context, progress: (done: Int, total: Int) -> Unit): Int {
        val d = dir(ctx).apply { mkdirs() }
        val names = ctx.assets.list("tessdata")?.filter { it.endsWith(".traineddata") } ?: emptyList()
        var copied = 0
        for ((i, name) in names.withIndex()) {
            progress(i, names.size)
            val target = File(d, name)
            val len = try {
                ctx.assets.openFd("tessdata/$name").use { it.length }
            } catch (e: Throwable) {
                -1L
            }
            if (target.exists() && len > 0 && target.length() == len) continue
            val tmp = File(d, "$name.part")
            ctx.assets.open("tessdata/$name").use { inp -> tmp.outputStream().use { inp.copyTo(it, 1 shl 20) } }
            if (!tmp.renameTo(target)) {
                target.delete(); tmp.renameTo(target)
            }
            copied++
            DebugLog.i("Sprachmodell bereitgestellt: $name (${target.length() / 1024} KB)")
        }
        File(dataPath(ctx), "version").writeText(BuildConfig.VERSION_CODE.toString())
        progress(names.size, names.size)
        return copied
    }

    fun available(ctx: Context): List<String> =
        dir(ctx).listFiles()?.map { it.name }?.filter { it.endsWith(".traineddata") }?.map { it.removeSuffix(".traineddata") } ?: emptyList()
}

/** Tesseract 5 (LSTM, tessdata_best) über Tesseract4Android. Eine Instanz je Arbeitsthread. */
class TesseractEngine(dataPath: String, private val langs: String) : OcrEngine {
    @Volatile
    private var progressCb: ((Int) -> Unit)? = null
    private val api = TessBaseAPI { pv -> progressCb?.invoke(pv.percent) }

    init {
        if (!api.init(dataPath, langs, TessBaseAPI.OEM_LSTM_ONLY)) {
            api.recycle()
            throw IllegalStateException("Tesseract konnte nicht mit „$langs“ gestartet werden")
        }
        api.pageSegMode = TessBaseAPI.PageSegMode.PSM_AUTO
    }

    override val description: String = "Tesseract ${api.version} (${api.libraryFlavor}), $langs"

    override fun recognize(img: GrayImage, dpi: Int, thresholdMethod: Int, progress: ((Int) -> Unit)?): String {
        progressCb = progress
        try {
            api.setVariable("user_defined_dpi", dpi.toString())
            api.setVariable("thresholding_method", thresholdMethod.toString())
            api.setImage(img.data, img.width, img.height, 1, img.width)
            return api.getHOCRText(0) ?: ""
        } finally {
            progressCb = null
            api.clear()
        }
    }

    override fun cancel() {
        try { api.stop() } catch (_: Throwable) {}
    }

    override fun close() {
        try { api.recycle() } catch (_: Throwable) {}
    }
}

/** Seitenrenderer über android.graphics.pdf.PdfRenderer (pdfium): berücksichtigt CropBox und /Rotate. */
class AndroidRasterizer(file: File) : PageRasterizer {
    private val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    private val renderer: PdfRenderer = try {
        PdfRenderer(pfd)
    } catch (e: Throwable) {
        pfd.close(); throw e
    }
    override val pageCount: Int = renderer.pageCount

    private fun render(page: Int, w: Int, h: Int): Bitmap {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(Color.WHITE)
        synchronized(RenderLock) {
            val p = renderer.openPage(page)
            try {
                p.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            } finally {
                p.close()
            }
        }
        return bmp
    }

    override fun renderGray(page: Int, widthPx: Int, heightPx: Int): GrayImage {
        val bmp = render(page, widthPx, heightPx)
        try {
            val out = ByteArray(widthPx * heightPx)
            val rows = 64
            val buf = IntArray(widthPx * rows)
            var y = 0
            while (y < heightPx) {
                val n = minOf(rows, heightPx - y)
                bmp.getPixels(buf, 0, widthPx, 0, y, widthPx, n)
                for (r in 0 until n) GrayImage.argbRowToGray(buf, r * widthPx, widthPx, out, (y + r) * widthPx)
                y += n
            }
            return GrayImage(widthPx, heightPx, out)
        } finally {
            bmp.recycle()
        }
    }

    override fun renderJpeg(page: Int, widthPx: Int, heightPx: Int, quality: Int): ByteArray {
        val bmp = render(page, widthPx, heightPx)
        try {
            val bos = ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.JPEG, quality, bos)
            return bos.toByteArray()
        } finally {
            bmp.recycle()
        }
    }

    override fun close() {
        try { renderer.close() } catch (_: Throwable) {}
        try { pfd.close() } catch (_: Throwable) {}
    }

    private object RenderLock
}

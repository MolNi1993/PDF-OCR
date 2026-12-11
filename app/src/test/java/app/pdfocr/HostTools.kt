package app.pdfocr

import app.pdfocr.core.GrayImage
import app.pdfocr.core.OcrEngine
import app.pdfocr.core.PageRasterizer
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit

/** Test-Renderer über poppler (pdftoppm) – entspricht dem Android-PdfRenderer (CropBox, /Rotate). */
class HostRasterizer(private val pdf: File) : PageRasterizer {
    override val pageCount: Int = run {
        val out = exec(listOf("pdfinfo", pdf.absolutePath))
        Regex("Pages:\\s+(\\d+)").find(out)?.groupValues?.get(1)?.toInt() ?: error("pdfinfo: keine Seitenzahl")
    }

    override fun renderGray(page: Int, widthPx: Int, heightPx: Int): GrayImage {
        val dir = Files.createTempDirectory("rast").toFile()
        try {
            val base = File(dir, "p").absolutePath
            // gleichmäßig skalieren (-scale-to-x/-y verzerrt gedrehte Seiten), danach auf exakte Größe bringen
            exec(listOf("pdftoppm", "-f", "${page + 1}", "-l", "${page + 1}", "-scale-to", "${maxOf(widthPx, heightPx)}",
                "-gray", "-cropbox", "-singlefile", pdf.absolutePath, base))
            return resize(readPgm(File("$base.pgm")), widthPx, heightPx)
        } finally { dir.deleteRecursively() }
    }

    override fun renderJpeg(page: Int, widthPx: Int, heightPx: Int, quality: Int): ByteArray {
        val dir = Files.createTempDirectory("rast").toFile()
        try {
            val base = File(dir, "p").absolutePath
            exec(listOf("pdftoppm", "-f", "${page + 1}", "-l", "${page + 1}", "-scale-to", "${maxOf(widthPx, heightPx)}",
                "-jpeg", "-jpegopt", "quality=$quality", "-cropbox", "-singlefile", pdf.absolutePath, base))
            return File("$base.jpg").readBytes()
        } finally { dir.deleteRecursively() }
    }

    override fun close() {}

    companion object {
        fun readPgm(f: File): GrayImage {
            val b = f.readBytes()
            var pos = 0
            fun token(): String {
                while (pos < b.size && (b[pos].toInt().toChar().isWhitespace() || b[pos] == '#'.code.toByte())) {
                    if (b[pos] == '#'.code.toByte()) { while (pos < b.size && b[pos] != '\n'.code.toByte()) pos++ } else pos++
                }
                val s = pos
                while (pos < b.size && !b[pos].toInt().toChar().isWhitespace()) pos++
                return String(b, s, pos - s)
            }
            require(token() == "P5")
            val w = token().toInt(); val h = token().toInt(); token()
            pos++
            return GrayImage(w, h, b.copyOfRange(pos, pos + w * h))
        }

        fun resize(img: GrayImage, w: Int, h: Int): GrayImage {
            if (img.width == w && img.height == h) return img
            val out = ByteArray(w * h)
            for (y in 0 until h) {
                val sy = minOf(img.height - 1, y * img.height / h)
                for (x in 0 until w) out[y * w + x] = img.data[sy * img.width + minOf(img.width - 1, x * img.width / w)]
            }
            return GrayImage(w, h, out)
        }

        fun writePgm(img: GrayImage, f: File) {
            f.outputStream().buffered().use { o ->
                o.write("P5\n${img.width} ${img.height}\n255\n".toByteArray())
                o.write(img.data, 0, img.width * img.height)
            }
        }

        fun exec(cmd: List<String>): String {
            val p = ProcessBuilder(cmd).redirectErrorStream(true).start()
            val out = ByteArrayOutputStream()
            p.inputStream.copyTo(out)
            if (!p.waitFor(10, TimeUnit.MINUTES)) { p.destroyForcibly(); error("Zeitüberschreitung: $cmd") }
            if (p.exitValue() != 0) error("Fehler ${p.exitValue()}: ${cmd.joinToString(" ")}\n$out")
            return out.toString(Charsets.UTF_8)
        }
    }
}

/** Test-Engine: Tesseract-Kommandozeile mit denselben tessdata_best-Modellen wie in der App. */
class CliTesseract(private val tessdata: String, private val langs: String) : OcrEngine {
    override val description = "tesseract-cli $langs"
    override fun recognize(img: GrayImage, dpi: Int, thresholdMethod: Int, progress: ((Int) -> Unit)?): String {
        val dir = Files.createTempDirectory("tess").toFile()
        try {
            val inF = File(dir, "in.pgm")
            HostRasterizer.writePgm(img, inF)
            val base = File(dir, "out").absolutePath
            HostRasterizer.exec(listOf("tesseract", inF.absolutePath, base, "-l", langs, "--oem", "1", "--psm", "3",
                "--dpi", "$dpi", "--tessdata-dir", tessdata, "-c", "tessedit_create_hocr=1", "-c", "thresholding_method=$thresholdMethod"))
            progress?.invoke(100)
            return File("$base.hocr").readText()
        } finally { dir.deleteRecursively() }
    }
    override fun close() {}
}

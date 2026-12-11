package app.pdfocr.core

import java.io.Closeable
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

/** OCR-Engine (Android: Tesseract4Android, Tests: Tesseract-Kommandozeile). Eine Instanz je Thread. */
interface OcrEngine : Closeable {
    /**
     * @param thresholdMethod 0 = Otsu (Standard), 1 = adaptives Otsu (Leptonica), 2 = Sauvola
     * @return hOCR-Text
     */
    fun recognize(img: GrayImage, dpi: Int, thresholdMethod: Int, progress: ((Int) -> Unit)?): String
    fun cancel() {}
    val description: String
}

/** Ein für die Textebene platziertes Wort, Koordinaten in Anzeige-Pixeln des Seitenbildes. */
class PlacedWord(
    val text: String,
    val ox: Double, val oy: Double,      // Grundlinien-Anfangspunkt
    val dx: Double, val dy: Double,      // Leserichtung (Einheitsvektor, y nach unten)
    val sizePx: Double,                  // Schriftgröße (≈ Zeilenhöhe)
    val lengthPx: Double,                // Länge entlang der Leserichtung
    val box: RectD,                      // Wortrahmen (Anzeige-Pixel)
    val conf: Int
)

class PlacedLine(val words: List<PlacedWord>)
class PlacedPar(val lang: String?, val lines: List<PlacedLine>)

class RecognizedPage(
    val pars: List<PlacedPar>,
    val rotation: Int,
    val meanConf: Int,
    val words: Int,
    val passes: String
)

/**
 * Erkennt eine Seite in höchster Qualität:
 *  1. Erkennung mit Otsu-Binarisierung,
 *  2. bei schwacher Erkennung: Prüfung der Seitenausrichtung (0/90/180/270°) auf verkleinertem Bild,
 *  3. bei weiterhin mäßiger Konfidenz: zweiter Durchgang mit adaptiver Binarisierung (Sauvola),
 * der beste Durchgang (nach [OcrPage.score]) gewinnt.
 */
class PageRecognizer(
    private val engine: OcrEngine,
    private val thorough: Boolean,
    private val log: (String) -> Unit
) {
    fun recognize(img: GrayImage, dpi: Int, progress: ((Double) -> Unit)? = null): RecognizedPage {
        val passes = StringBuilder()
        fun run(image: GrayImage, d: Int, thr: Int, p0: Double, p1: Double): OcrPage {
            val hocr = engine.recognize(image, d, thr) { pct -> progress?.invoke(p0 + (p1 - p0) * pct / 100.0) }
            return HocrParser.parse(hocr, image.width, image.height)
        }

        var bestImg = img
        var bestRot = 0
        var best = run(img, dpi, 0, 0.0, if (thorough) 0.8 else 1.0)
        var bestScore = best.score()
        passes.append("otsu:${best.meanConf()}/${best.wordCount}")

        // Überwiegend senkrechte Zeilen (seitlich eingescannt): Bild aufrecht drehen und neu erkennen
        val vert = verticalInfo(best)
        if (vert.fraction > 0.5 && vert.words >= 5) {
            val r = if (vert.downward) 270 else 90
            val rotated = img.rotateCw(r)
            val p = run(rotated, dpi, 0, 0.8, 0.9)
            val s = p.score()
            passes.append(" senkrecht→rot$r:${p.meanConf()}/${p.wordCount}")
            if (s >= bestScore * 0.9) {
                best = p; bestScore = s; bestImg = rotated; bestRot = r
            }
        }

        if (thorough) {
            val ink = img.inkRatio()
            // 2. Ausrichtung prüfen
            if (bestRot == 0 && (best.goodWordCount() < 8 || best.meanConf() < 65) && ink > 0.004) {
                val factor = max(1, dpi / 200)
                val small = img.downscale(factor)
                val sDpi = dpi / factor
                val scores = IntArray(4)
                val rots = intArrayOf(0, 90, 180, 270)
                for ((i, r) in rots.withIndex()) {
                    val p = run(small.rotateCw(r), sDpi, 0, 0.8 + i * 0.025, 0.8 + (i + 1) * 0.025)
                    scores[i] = p.score().toInt()
                }
                passes.append(" rot[").append(scores.joinToString(",")).append("]")
                var bi = 0
                for (i in 1..3) if (scores[i] > scores[bi]) bi = i
                if (bi != 0 && scores[bi] > max(scores[0] * 1.5, scores[0] + 15.0)) {
                    val r = rots[bi]
                    val rotated = img.rotateCw(r)
                    val p = run(rotated, dpi, 0, 0.9, 0.95)
                    val s = p.score()
                    passes.append(" rot$r:${p.meanConf()}/${p.wordCount}")
                    if (s > bestScore) {
                        best = p; bestScore = s; bestImg = rotated; bestRot = r
                    }
                }
            }
            // 3. Zweiter Durchgang mit adaptiver Binarisierung
            if (best.meanConf() < 82 && (best.wordCount > 0 || ink > 0.004)) {
                val p = run(bestImg, dpi, 2, 0.95, 1.0)
                val s = p.score()
                passes.append(" sauvola:${p.meanConf()}/${p.wordCount}")
                if (s > bestScore * 1.02) {
                    best = p; bestScore = s
                    passes.append("*")
                }
            }
        }
        progress?.invoke(1.0)
        val cleaned = JunkFilter.clean(best)
        if (cleaned.droppedWords > 0) passes.append(" müll:-${cleaned.droppedWords}")
        val placed = place(cleaned.page, bestRot, img.width, img.height)
        return RecognizedPage(placed, bestRot, best.meanConf(), cleaned.page.wordCount, passes.toString())
    }

    @Suppress("unused")
    class VerticalInfo(val fraction: Double, val words: Int, val downward: Boolean)

    companion object {
        const val MAX_SNAP_SLOPE = 0.05

        /** Senkrechte Zeile? (hOCR "textangle 90/270" oder – ohne OSD – extreme Grundliniensteigung) */
        fun isVertical(line: OcrLine): Boolean =
            line.textAngle == 90 || line.textAngle == 270 ||
                (line.textAngle == 0 && line.hasBaseline && abs(line.slope) > 1.0 && line.box.h > line.box.w)

        /** Leserichtung senkrechter Zeile: true = von oben nach unten. null = unbekannt (ein Wort). */
        fun downward(line: OcrLine): Boolean? = when {
            line.textAngle == 270 -> true
            line.textAngle == 90 -> false
            line.words.size >= 2 -> line.words.last().box.y0 + line.words.last().box.y1 > line.words.first().box.y0 + line.words.first().box.y1
            else -> null
        }

        fun verticalInfo(page: OcrPage): VerticalInfo {
            var total = 0
            var vertical = 0
            var down = 0
            var up = 0
            for (p in page.pars) for (l in p.lines) {
                total += l.words.size
                if (isVertical(l)) {
                    vertical += l.words.size
                    when (downward(l)) { true -> down += l.words.size; false -> up += l.words.size; null -> {} }
                }
            }
            return VerticalInfo(if (total == 0) 0.0 else vertical.toDouble() / total, vertical, down >= up)
        }

        /**
         * Rechnet die hOCR-Ergebnisse (Koordinaten im ggf. gedrehten Bild) in platzierte Wörter
         * im Koordinatensystem des ursprünglichen Seitenbildes (origW × origH) um.
         */
        fun place(page: OcrPage, rotationCw: Int, origW: Int, origH: Int): List<PlacedPar> {
            val map = RotMap(rotationCw, origW, origH)
            val vi = verticalInfo(page)
            val out = ArrayList<PlacedPar>()
            for (par in page.pars) {
                val lines = ArrayList<PlacedLine>()
                for (line in par.lines) {
                    val pw = placeLine(line, map, vi.downward)
                    if (pw.isNotEmpty()) lines.add(PlacedLine(pw))
                }
                if (lines.isNotEmpty()) out.add(PlacedPar(par.lang, lines))
            }
            return out
        }

        private fun placeLine(line: OcrLine, map: RotMap, defaultDown: Boolean): List<PlacedWord> {
            val words = line.words
            if (words.isEmpty()) return emptyList()
            val lb = line.box
            val result = ArrayList<PlacedWord>(words.size)
            val angle = when {
                line.textAngle != 0 -> line.textAngle
                isVertical(line) -> if (downward(line) ?: defaultDown) 270 else 90
                else -> 0
            }
            when (angle) {
                90, 180, 270 -> {
                    // gedrehte Zeile
                    val size = if (line.xSize > 0) line.xSize else (if (angle == 180) lb.h else lb.w).toDouble()
                    val desc = if (line.descenders > 0) line.descenders else size * 0.2
                    val ordered = if (angle == 90) words.sortedByDescending { it.box.y1 } else if (angle == 270) words.sortedBy { it.box.y0 } else words
                    for (w in ordered) {
                        val b = w.box
                        val ox: Double; val oy: Double; val dx: Double; val dy: Double; val len: Double
                        when (angle) {
                            90 -> { dx = 0.0; dy = -1.0; ox = lb.x1 - desc; oy = b.y1.toDouble(); len = b.h.toDouble() }
                            270 -> { dx = 0.0; dy = 1.0; ox = lb.x0 + desc; oy = b.y0.toDouble(); len = b.h.toDouble() }
                            else -> { dx = -1.0; dy = 0.0; ox = b.x1.toDouble(); oy = lb.y0 + desc; len = b.w.toDouble() }
                        }
                        result.add(map.word(w, ox, oy, dx, dy, size, len))
                    }
                }
                else -> {
                    val m = if (line.hasBaseline && abs(line.slope) < 0.5) line.slope else 0.0
                    val c = if (line.hasBaseline) line.offset else -(lb.h * 0.2)
                    val size = if (line.xSize > 0) line.xSize else lb.h.toDouble()
                    if (abs(m) <= MAX_SNAP_SLOPE) {
                        // Leichte Schräglage (typischer Scan): Zeile waagerecht auf die mittlere Grundlinie legen.
                        // So erkennen Leseprogramme (Lesemodus/Reflow, Textauszug) die Zeilen zuverlässig als eine Zeile.
                        val midX = (lb.x0 + lb.x1) / 2.0
                        val oy = lb.y1 + c + m * (midX - lb.x0)
                        for (w in words) {
                            val b = w.box
                            result.add(map.word(w, b.x0.toDouble(), oy, 1.0, 0.0, size, b.w.toDouble()))
                        }
                    } else {
                        val norm = sqrt(1 + m * m)
                        val dx = 1.0 / norm
                        val dy = m / norm
                        for (w in words) {
                            val b = w.box
                            val ox = b.x0.toDouble()
                            val oy = lb.y1 + c + m * (ox - lb.x0)
                            val len = b.w * norm
                            result.add(map.word(w, ox, oy, dx, dy, size, len))
                        }
                    }
                }
            }
            return result
        }
    }

    /** Abbildung vom gedrehten Bild zurück ins Originalbild. */
    private class RotMap(val rot: Int, val w: Int, val h: Int) {
        fun pt(x: Double, y: Double): DoubleArray = when (rot) {
            90 -> doubleArrayOf(y, h - x)
            180 -> doubleArrayOf(w - x, h - y)
            270 -> doubleArrayOf(w - y, x)
            else -> doubleArrayOf(x, y)
        }

        fun vec(x: Double, y: Double): DoubleArray = when (rot) {
            90 -> doubleArrayOf(y, -x)
            180 -> doubleArrayOf(-x, -y)
            270 -> doubleArrayOf(-y, x)
            else -> doubleArrayOf(x, y)
        }

        fun word(wd: OcrWord, ox: Double, oy: Double, dx: Double, dy: Double, size: Double, len: Double): PlacedWord {
            val o = pt(ox, oy)
            val d = vec(dx, dy)
            val b = wd.box
            val p0 = pt(b.x0.toDouble(), b.y0.toDouble())
            val p1 = pt(b.x1.toDouble(), b.y1.toDouble())
            val box = RectD(minOf(p0[0], p1[0]), minOf(p0[1], p1[1]), maxOf(p0[0], p1[0]), maxOf(p0[1], p1[1]))
            return PlacedWord(wd.text, o[0], o[1], d[0], d[1], size, len, box, wd.conf)
        }
    }
}

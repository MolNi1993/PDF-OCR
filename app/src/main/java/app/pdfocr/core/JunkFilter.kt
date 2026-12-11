package app.pdfocr.core

import kotlin.math.abs

/**
 * Entfernt offensichtlichen Erkennungsmüll (Flecken, Ränder, Lochungen, Scannerkanten), bevor die Textebene
 * geschrieben wird. Bewusst vorsichtig: echte, nur schwach erkannte Wörter bleiben erhalten, damit die Suche sie findet.
 */
object JunkFilter {
    class Result(val page: OcrPage, val droppedLines: Int, val droppedWords: Int)

    fun clean(page: OcrPage): Result {
        val w = page.width.coerceAtLeast(1)
        val h = page.height.coerceAtLeast(1)
        // typische Zeilenhöhe aus gut erkannten, waagerechten Zeilen
        val good = page.pars.flatMap { it.lines }.filter { l ->
            l.textAngle == 0 && !PageRecognizer.isVertical(l) && l.words.size >= 2 && meanConf(l) >= 70
        }.map { it.box.h }.sorted()
        val typical = if (good.isEmpty()) 0 else good[good.size / 2]
        val edgeX = w * 0.025
        val edgeY = h * 0.025
        var droppedLines = 0
        var droppedWords = 0
        val pars = ArrayList<OcrPar>()
        for (par in page.pars) {
            val lines = ArrayList<OcrLine>()
            for (line in par.lines) {
                val horizontal = line.textAngle == 0 && !PageRecognizer.isVertical(line)
                // einzelne Müllwörter: sehr unsicher und ohne Buchstaben/Ziffern
                val before = line.words.size
                line.words.removeAll { it.conf < 25 && it.text.none { c -> c.isLetterOrDigit() } }
                droppedWords += before - line.words.size
                if (line.words.isEmpty()) { droppedLines++; continue }
                // isolierte Flecken innerhalb einer Zeile: winziges Zeichen ohne Buchstaben/Ziffern, weit weg von den Nachbarwörtern
                if (horizontal && line.words.size >= 2) {
                    val lh = line.box.h.coerceAtLeast(1)
                    val ws = line.words.sortedBy { it.box.x0 }
                    val drop = ws.filterIndexed { i, wd ->
                        if (wd.text.any { it.isLetterOrDigit() }) return@filterIndexed false
                        val tinyWord = wd.box.h < lh * 0.5 && wd.box.w < lh * 0.5
                        val gapPrev = if (i > 0) wd.box.x0 - ws[i - 1].box.x1 else Int.MAX_VALUE
                        val gapNext = if (i < ws.size - 1) ws[i + 1].box.x0 - wd.box.x1 else Int.MAX_VALUE
                        tinyWord && minOf(gapPrev, gapNext) > lh * 1.5
                    }.toSet()
                    if (drop.isNotEmpty()) {
                        line.words.removeAll { it in drop }
                        droppedWords += drop.size
                    }
                }
                val conf = meanConf(line)
                val text = line.words.joinToString(" ") { it.text }
                val alnum = text.count { it.isLetterOrDigit() }
                val alnumRatio = alnum.toDouble() / text.count { !it.isWhitespace() }.coerceAtLeast(1)
                val b = line.box
                val nearEdge = b.y0 < edgeY || b.y1 > h - edgeY || b.x0 < edgeX || b.x1 > w - edgeX
                val tiny = horizontal && typical > 0 && b.h < typical * 0.45
                val drop = conf < 40 ||
                    (nearEdge && conf < 75) ||
                    (tiny && (conf < 80 || alnum <= 3)) ||
                    (alnumRatio < 0.3 && conf < 85)
                if (drop) {
                    droppedLines++
                    droppedWords += line.words.size
                    continue
                }
                lines.add(line)
            }
            if (lines.isNotEmpty()) pars.add(OcrPar(par.lang, lines))
        }
        return Result(OcrPage(page.width, page.height, pars), droppedLines, droppedWords)
    }

    fun meanConf(l: OcrLine): Int {
        var s = 0L
        var n = 0L
        for (w in l.words) {
            val len = w.text.length.coerceAtLeast(1)
            s += w.conf.toLong() * len; n += len
        }
        return if (n == 0L) 0 else (s / n).toInt()
    }

    @Suppress("unused")
    private fun near(a: Double, b: Double) = abs(a - b) < 1e-6
}

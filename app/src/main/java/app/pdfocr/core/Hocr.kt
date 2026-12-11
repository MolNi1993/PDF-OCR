package app.pdfocr.core

/** Ergebnis einer Tesseract-Erkennung (aus hOCR), Pixelkoordinaten des erkannten Bildes. */
class OcrWord(val text: String, val box: Box, val conf: Int)

class OcrLine(
    val box: Box,
    val slope: Double,
    val offset: Double,
    val hasBaseline: Boolean,
    val xSize: Double,
    val descenders: Double,
    val textAngle: Int,
    val words: MutableList<OcrWord> = ArrayList()
)

class OcrPar(val lang: String?, val lines: MutableList<OcrLine> = ArrayList())

class OcrPage(val width: Int, val height: Int, val pars: MutableList<OcrPar> = ArrayList()) {
    fun allWords(): List<OcrWord> = pars.flatMap { p -> p.lines.flatMap { it.words } }

    val wordCount: Int get() = pars.sumOf { p -> p.lines.sumOf { it.words.size } }

    /** Mittlere Wortkonfidenz (wie Tesseract meanConfidence, gewichtet nach Wortlänge). */
    fun meanConf(): Int {
        var sum = 0L
        var n = 0L
        for (w in allWords()) {
            val len = w.text.length.coerceAtLeast(1)
            sum += w.conf.toLong() * len
            n += len
        }
        return if (n == 0L) 0 else (sum / n).toInt()
    }

    /**
     * Qualitätsmaß zum Vergleich mehrerer Erkennungsdurchgänge derselben Seite:
     * Summe der Zeichen sicher erkannter Wörter (Konfidenz ≥ 60), gewichtet mit der Konfidenz.
     * Falsch gedrehte Seiten liefern fast nur Wörter mit niedriger Konfidenz → kleiner Wert.
     */
    fun score(): Double {
        var s = 0.0
        for (w in allWords()) {
            if (w.conf < 60) continue
            val letters = w.text.count { it.isLetterOrDigit() }
            if (letters == 0) continue
            s += letters * (w.conf / 100.0)
        }
        return s
    }

    fun goodWordCount(): Int = allWords().count { it.conf >= 60 && it.text.any { c -> c.isLetterOrDigit() } }
}

/**
 * Kleiner, abhängigkeitsfreier hOCR-Leser für die Ausgabe von Tesseract (getHOCRText bzw. CLI "hocr").
 */
object HocrParser {
    private val tagRe = Regex("<(/?)([a-zA-Z][a-zA-Z0-9]*)((?:[^>\"']|\"[^\"]*\"|'[^']*')*?)(/?)>", RegexOption.DOT_MATCHES_ALL)
    private val attrRe = Regex("([a-zA-Z_:][-a-zA-Z0-9_:.]*)\\s*=\\s*(\"([^\"]*)\"|'([^']*)')")
    private val lineClasses = setOf("ocr_line", "ocr_textfloat", "ocr_header", "ocr_caption")
    private val voidElements = setOf("br", "meta", "link", "img", "hr", "input")

    private class Elem(val name: String, val cls: String?)

    fun parse(hocr: String, fallbackW: Int = 0, fallbackH: Int = 0): OcrPage {
        var pageW = fallbackW
        var pageH = fallbackH
        val pars = ArrayList<OcrPar>()
        var curPar: OcrPar? = null
        var curLine: OcrLine? = null
        var wordBox: Box? = null
        var wordConf = 0
        var wordText: StringBuilder? = null
        val stack = ArrayList<Elem>()

        var pos = 0
        for (m in tagRe.findAll(hocr)) {
            if (wordText != null && m.range.first > pos) {
                wordText.append(unescape(hocr.substring(pos, m.range.first)))
            }
            pos = m.range.last + 1
            val closing = m.groupValues[1] == "/"
            val name = m.groupValues[2].lowercase()
            val attrStr = m.groupValues[3]
            val selfClosing = m.groupValues[4] == "/" || name in voidElements
            if (!closing) {
                val attrs = parseAttrs(attrStr)
                val cls = attrs["class"]?.trim()?.split(Regex("\\s+"))?.firstOrNull()
                val title = parseTitle(attrs["title"] ?: "")
                when {
                    cls == "ocr_page" -> {
                        bbox(title)?.let { pageW = it.x1; pageH = it.y1 }
                    }
                    cls == "ocr_par" -> {
                        curPar = OcrPar(attrs["lang"])
                    }
                    cls != null && cls in lineClasses -> {
                        val b = bbox(title)
                        if (b != null) {
                            val bl = title["baseline"]?.split(' ')?.mapNotNull { it.toDoubleOrNull() }
                            val angle = title["textangle"]?.trim()?.toDoubleOrNull()?.toInt() ?: 0
                            curLine = OcrLine(
                                box = b,
                                slope = bl?.getOrNull(0) ?: 0.0,
                                offset = bl?.getOrNull(1) ?: 0.0,
                                hasBaseline = bl != null && bl.size >= 2,
                                xSize = title["x_size"]?.trim()?.toDoubleOrNull() ?: 0.0,
                                descenders = title["x_descenders"]?.trim()?.toDoubleOrNull() ?: 0.0,
                                textAngle = ((angle % 360) + 360) % 360
                            )
                        }
                    }
                    cls == "ocrx_word" -> {
                        wordBox = bbox(title)
                        wordConf = title["x_wconf"]?.trim()?.toDoubleOrNull()?.toInt() ?: 0
                        wordText = StringBuilder()
                    }
                }
                if (!selfClosing) stack.add(Elem(name, cls))
            } else {
                // bis zum passenden Element schließen
                var idx = stack.size - 1
                while (idx >= 0 && stack[idx].name != name) idx--
                if (idx < 0) continue
                while (stack.size > idx) {
                    val e = stack.removeAt(stack.size - 1)
                    when {
                        e.cls == "ocrx_word" -> {
                            val t = wordText?.toString()?.trim()?.replace(Regex("\\s+"), " ")
                            val b = wordBox
                            val line = curLine
                            if (!t.isNullOrEmpty() && b != null && line != null) line.words.add(OcrWord(t, b, wordConf))
                            wordText = null
                            wordBox = null
                        }
                        e.cls != null && e.cls in lineClasses -> {
                            val line = curLine
                            if (line != null && line.words.isNotEmpty()) {
                                val par = curPar ?: OcrPar(null).also { curPar = it }
                                par.lines.add(line)
                            }
                            curLine = null
                        }
                        e.cls == "ocr_par" -> {
                            val par = curPar
                            if (par != null && par.lines.isNotEmpty()) pars.add(par)
                            curPar = null
                        }
                    }
                }
            }
        }
        // Reste (unvollständiges hOCR)
        curLine?.let { l -> if (l.words.isNotEmpty()) (curPar ?: OcrPar(null).also { curPar = it }).lines.add(l) }
        curPar?.let { p -> if (p.lines.isNotEmpty()) pars.add(p) }
        return OcrPage(pageW, pageH, pars)
    }

    private fun parseAttrs(s: String): Map<String, String> {
        val map = HashMap<String, String>()
        for (m in attrRe.findAll(s)) {
            val v = if (m.groups[3] != null) m.groupValues[3] else m.groupValues[4]
            map[m.groupValues[1].lowercase()] = unescape(v)
        }
        return map
    }

    private fun parseTitle(t: String): Map<String, String> {
        val map = HashMap<String, String>()
        for (part in t.split(';')) {
            val p = part.trim()
            if (p.isEmpty()) continue
            val sp = p.indexOf(' ')
            if (sp < 0) map[p] = "" else map[p.substring(0, sp)] = p.substring(sp + 1).trim()
        }
        return map
    }

    private fun bbox(title: Map<String, String>): Box? {
        val v = title["bbox"]?.split(Regex("\\s+"))?.mapNotNull { it.toIntOrNull() } ?: return null
        if (v.size < 4) return null
        return Box(v[0], v[1], v[2], v[3])
    }

    fun unescape(s: String): String {
        if (s.indexOf('&') < 0) return s
        val sb = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '&') {
                val semi = s.indexOf(';', i)
                if (semi > i && semi - i <= 10) {
                    val ent = s.substring(i + 1, semi)
                    val rep: String? = when {
                        ent == "amp" -> "&"
                        ent == "lt" -> "<"
                        ent == "gt" -> ">"
                        ent == "quot" -> "\""
                        ent == "apos" -> "'"
                        ent == "nbsp" -> " "
                        ent.startsWith("#x") || ent.startsWith("#X") -> ent.substring(2).toIntOrNull(16)?.let { String(Character.toChars(it)) }
                        ent.startsWith("#") -> ent.substring(1).toIntOrNull()?.let { String(Character.toChars(it)) }
                        else -> null
                    }
                    if (rep != null) {
                        sb.append(rep)
                        i = semi + 1
                        continue
                    }
                }
            }
            sb.append(c)
            i++
        }
        return sb.toString()
    }
}

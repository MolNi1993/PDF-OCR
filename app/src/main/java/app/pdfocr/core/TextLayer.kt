package app.pdfocr.core

import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSBoolean
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSInteger
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSStream
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.font.PDType0Font
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import java.io.InputStream
import java.text.Normalizer
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Schrift für die unsichtbare Textebene: echte, eingebettete TrueType-Schrift (DejaVu Sans, Teilmenge)
 * als Type0/Identity-H mit ToUnicode-Tabelle. Echte Glyphen + Unicode-Zuordnung + Leerzeichen sorgen dafür,
 * dass Suchen, Markieren, Kopieren, Vorlesen und der Lesemodus (Reflow) z. B. in Xodo funktionieren.
 */
class LayerFont(doc: PDDocument, ttf: InputStream) {
    val font: PDType0Font = PDType0Font.load(doc, ttf, true)
    private val supported = HashMap<Int, Boolean>()
    private val spaceWidth: Double

    init {
        spaceWidth = font.getStringWidth(" ") / 1000.0
    }

    fun supports(cp: Int): Boolean = supported.getOrPut(cp) {
        try {
            font.encode(String(Character.toChars(cp))); true
        } catch (e: Throwable) {
            false
        }
    }

    /** Text bereinigen: Ligaturen auflösen, langes s → s, Steuerzeichen entfernen, nicht darstellbare Zeichen ersetzen. */
    fun sanitize(s: String): String {
        val sb = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val cp = s.codePointAt(i)
            i += Character.charCount(cp)
            when {
                cp in 0xFB00..0xFB06 -> sb.append(Normalizer.normalize(String(Character.toChars(cp)), Normalizer.Form.NFKC))
                cp == 0x017F -> sb.append('s')                  // ſ
                cp == 0x00AD -> {}                               // weiches Trennzeichen
                cp < 0x20 || cp in 0x7F..0x9F -> {}
                Character.isWhitespace(cp) || cp == 0xA0 -> sb.append(' ')
                supports(cp) -> sb.appendCodePoint(cp)
                else -> {
                    val decomposed = Normalizer.normalize(String(Character.toChars(cp)), Normalizer.Form.NFKD)
                        .filter { Character.getType(it) != Character.NON_SPACING_MARK.toInt() }
                    if (decomposed.isNotEmpty() && decomposed.all { supports(it.code) }) sb.append(decomposed) else sb.append('?')
                }
            }
        }
        return sb.toString().trim()
    }

    /** Wurde die Schrift auf mindestens einer Seite verwendet? */
    var used = false
        private set

    /**
     * Teilmenge bilden und einbetten (inkl. ToUnicode-Tabelle). Muss vor dem Speichern aufgerufen werden,
     * da die Inhalte nicht über PDPageContentStream geschrieben werden.
     */
    fun finish() {
        if (used) font.subset()
    }

    fun encode(s: String): ByteArray {
        used = true
        var i = 0
        while (i < s.length) {
            val cp = s.codePointAt(i)
            font.addToSubset(cp)
            i += Character.charCount(cp)
        }
        return font.encode(s)
    }

    /** Breite bei Schriftgröße 1. */
    fun width(s: String): Double = font.getStringWidth(s) / 1000.0
}

/** Sammelt Absätze für den Strukturbaum (Tagged PDF). */
class TagCollector(val docLang: String) {
    class Par(val mcid: Int, val lang: String?)

    val pages = LinkedHashMap<PDPage, MutableList<Par>>()

    fun add(page: PDPage, lang: String?): Int {
        val list = pages.getOrPut(page) { ArrayList() }
        val mcid = list.size
        list.add(Par(mcid, lang))
        return mcid
    }

    /** Baut einen neuen Strukturbaum: Document → P (je Absatz, Lesereihenfolge). */
    fun build(doc: PDDocument, pageOrder: List<PDPage>) {
        val catalog = doc.documentCatalog.cosObject
        val root = COSDictionary()
        root.setItem(COSName.TYPE, COSName.getPDFName("StructTreeRoot"))
        val docElem = COSDictionary()
        docElem.setItem(COSName.TYPE, COSName.getPDFName("StructElem"))
        docElem.setItem(COSName.S, COSName.getPDFName("Document"))
        docElem.setItem(COSName.P, root)
        if (docLang.isNotEmpty()) docElem.setString(COSName.LANG, docLang)
        val docKids = COSArray()
        docElem.setItem(COSName.K, docKids)
        root.setItem(COSName.K, docElem)
        val nums = COSArray()
        var key = 0
        for (page in pageOrder) {
            val pars = pages[page] ?: continue
            if (pars.isEmpty()) continue
            val parentArr = COSArray()
            for (p in pars) {
                val el = COSDictionary()
                el.setItem(COSName.TYPE, COSName.getPDFName("StructElem"))
                el.setItem(COSName.S, COSName.P)
                el.setItem(COSName.P, docElem)
                el.setItem(COSName.PG, page.cosObject)
                el.setItem(COSName.K, COSInteger.get(p.mcid.toLong()))
                if (p.lang != null && p.lang != docLang) el.setString(COSName.LANG, p.lang)
                docKids.add(el)
                parentArr.add(el)
            }
            page.cosObject.setInt(COSName.STRUCT_PARENTS, key)
            page.cosObject.setItem(COSName.getPDFName("Tabs"), COSName.S)
            nums.add(COSInteger.get(key.toLong()))
            nums.add(parentArr)
            key++
        }
        val parentTree = COSDictionary()
        parentTree.setItem(COSName.NUMS, nums)
        root.setItem(COSName.PARENT_TREE, parentTree)
        root.setInt(COSName.PARENT_TREE_NEXT_KEY, key)
        catalog.setItem(COSName.STRUCT_TREE_ROOT, root)
        val markInfo = COSDictionary()
        markInfo.setItem(COSName.getPDFName("Marked"), COSBoolean.TRUE)
        catalog.setItem(COSName.MARK_INFO, markInfo)
    }

    companion object {
        /** Entfernt einen vorhandenen Strukturbaum (verweist sonst evtl. auf entfernten alten OCR-Text). */
        fun removeStructure(doc: PDDocument) {
            val catalog = doc.documentCatalog.cosObject
            catalog.removeItem(COSName.STRUCT_TREE_ROOT)
            catalog.removeItem(COSName.MARK_INFO)
            for (page in doc.pages) {
                page.cosObject.removeItem(COSName.STRUCT_PARENTS)
                try {
                    val annots = page.cosObject.getDictionaryObject(COSName.ANNOTS) as? COSArray
                    if (annots != null) for (i in 0 until annots.size()) {
                        (annots.getObject(i) as? COSDictionary)?.removeItem(COSName.STRUCT_PARENT)
                    }
                } catch (_: Throwable) {
                }
            }
        }

        fun hasStructure(doc: PDDocument): Boolean =
            doc.documentCatalog.cosObject.getDictionaryObject(COSName.STRUCT_TREE_ROOT) != null
    }
}

/** Ermittelt Position sichtbaren, echten Textes (Anzeige-Koordinaten in pt, oben links). */
class VisibleTextCollector : PDFTextStripper() {
    val boxes = ArrayList<RectD>()
    var chars = 0

    override fun processTextPosition(text: TextPosition) {
        val u = text.unicode ?: return
        if (u.isBlank()) return
        chars += u.length
        val x = text.x.toDouble()
        val y = text.y.toDouble()
        val w = max(text.width.toDouble(), 0.5)
        val h = max(text.height.toDouble(), 1.0)
        boxes.add(RectD(x, y - h * 1.1, x + w, y + h * 0.3))
    }

    fun collect(doc: PDDocument, pageIndex: Int) {
        boxes.clear()
        chars = 0
        startPage = pageIndex + 1
        endPage = pageIndex + 1
        getText(doc)
    }
}

class LayerStats(var words: Int = 0, var filtered: Int = 0, var paragraphs: Int = 0)

/**
 * Schreibt die unsichtbare OCR-Textebene auf eine Seite.
 * Je Wort: Textmatrix auf den Grundlinienanfang (gedreht wie die Zeile), horizontale Skalierung (Tz) passend zur
 * Wortbreite, explizites Leerzeichen zwischen Wörtern, Darstellungsmodus 3 (unsichtbar).
 * Absätze werden als markierter Inhalt (/P mit MCID) für den Strukturbaum ausgegeben.
 */
class OcrLayerWriter(private val doc: PDDocument, private val font: LayerFont) {

    fun write(
        page: PDPage, geom: PageGeometry, imgW: Int, imgH: Int, pars: List<PlacedPar>,
        filter: List<RectD>?, tags: TagCollector?, artifactWrap: Boolean
    ): LayerStats {
        val stats = LayerStats()
        val sx = imgW / geom.displayW
        val sy = imgH / geom.displayH
        val avgScale = (sx + sy) / 2.0
        var fontName: COSName? = null

        val sb = StringBuilder(8192)
        sb.append("q\n3 Tr\n0 Tc\n0 Tw\n0 Ts\n100 Tz\n")
        val grid = filter?.let { FilterGrid(it) }

        for (par in pars) {
            // Einheitliche Schriftgröße im Absatz: Zeilen, deren Höhe nur leicht vom Median abweicht (±30 %),
            // bekommen die Mediangröße – sonst springt die Schriftgröße im Lesemodus von Zeile zu Zeile.
            val lineSizes = par.lines.mapNotNull { l -> l.words.firstOrNull()?.sizePx }.sorted()
            val parSize = if (lineSizes.isEmpty()) 0.0 else lineSizes[lineSizes.size / 2]
            fun sizeFor(w: PlacedWord): Double =
                if (parSize > 0 && abs(w.sizePx / parSize - 1.0) <= 0.3) parSize else w.sizePx
            // Wörter des Absatzes vorbereiten (Filter, Bereinigung)
            val lines = ArrayList<List<Pair<PlacedWord, String>>>()
            for (line in par.lines) {
                val ws = ArrayList<Pair<PlacedWord, String>>()
                for (w in line.words) {
                    val t = font.sanitize(w.text)
                    if (t.isEmpty()) continue
                    if (grid != null) {
                        val bpt = RectD(w.box.x0 / sx, w.box.y0 / sy, w.box.x1 / sx, w.box.y1 / sy)
                        if (grid.coveredFraction(bpt) >= 0.4) { stats.filtered++; continue }
                    }
                    ws.add(w to t)
                }
                if (ws.isNotEmpty()) lines.add(ws)
            }
            if (lines.isEmpty()) continue
            stats.paragraphs++
            if (tags != null) {
                val mcid = tags.add(page, langTag(par.lang))
                sb.append("/P <</MCID ").append(mcid).append(">> BDC\n")
            }
            sb.append("BT\n")
            var lastSize = -1.0
            for (ws in lines) {
                for ((idx, pair) in ws.withIndex()) {
                    val (w, t) = pair
                    val last = idx == ws.size - 1
                    // Leerzeichen nach jedem Wort; am Zeilenende nur, wenn nicht getrennt (Bindestrich)
                    val shown = if (!last || !(t.endsWith("-") || t.endsWith("¬"))) "$t " else t

                    val o = geom.displayToUser(w.ox / sx, w.oy / sy)
                    var dvx = w.dx / sx
                    var dvy = w.dy / sy
                    val dl = sqrt(dvx * dvx + dvy * dvy)
                    if (dl <= 0) continue
                    dvx /= dl; dvy /= dl
                    val d = geom.displayVecToUser(dvx, dvy)
                    val u = geom.displayVecToUser(dvy, -dvx)
                    val size = (sizeFor(w) / avgScale).coerceIn(1.0, 500.0)
                    val lenPt = w.lengthPx * sqrt((w.dx / sx) * (w.dx / sx) + (w.dy / sy) * (w.dy / sy))
                    val natural = font.width(t) * size
                    if (natural <= 0) continue
                    val tz = (100.0 * lenPt / natural).coerceIn(5.0, 2000.0)
                    val fn = fontName ?: ensureOwnResources(page).add(font.font).also { fontName = it }
                    if (abs(size - lastSize) > 0.01) {
                        sb.append('/').append(fn.name).append(' ').append(n(size)).append(" Tf\n")
                        lastSize = size
                    }
                    sb.append(n(d[0])).append(' ').append(n(d[1])).append(' ')
                        .append(n(u[0])).append(' ').append(n(u[1])).append(' ')
                        .append(n(o[0])).append(' ').append(n(o[1])).append(" Tm\n")
                    sb.append(n(tz)).append(" Tz\n")
                    val bytes = font.encode(shown)
                    sb.append('<')
                    for (b in bytes) {
                        val v = b.toInt() and 0xFF
                        sb.append(HEX[v shr 4]).append(HEX[v and 15])
                    }
                    sb.append("> Tj\n")
                    stats.words++
                }
            }
            sb.append("ET\n")
            if (tags != null) sb.append("EMC\n")
        }
        sb.append("Q\n")
        if (stats.words == 0 && tags == null) return stats

        // Original-Inhalt einklammern (q … Q), damit dessen Grafikzustand die Textebene nicht beeinflusst
        val prefix = if (artifactWrap) "q\n/Artifact BMC\n" else "q\n"
        val suffix = if (artifactWrap) "EMC\nQ\n" else "Q\n"
        val prefixStream = newStream(prefix)
        val layerStream = newStream(suffix + sb.toString())
        val newContents = COSArray()
        newContents.add(prefixStream)
        when (val c = page.cosObject.getDictionaryObject(COSName.CONTENTS)) {
            is COSStream -> newContents.add(c)
            is COSArray -> for (i in 0 until c.size()) {
                val o = c.getObject(i)
                if (o is COSStream) newContents.add(o)
            }
            else -> {}
        }
        newContents.add(layerStream)
        page.cosObject.setItem(COSName.CONTENTS, newContents)
        return stats
    }

    private fun newStream(content: String): COSStream {
        val s = doc.document.createCOSStream()
        s.createOutputStream(COSName.FLATE_DECODE).use { it.write(content.toByteArray(Charsets.ISO_8859_1)) }
        return s
    }

    private class FilterGrid(boxes: List<RectD>) {
        private val cell = 24.0
        private val map = HashMap<Long, MutableList<RectD>>()

        init {
            for (b in boxes) {
                for (cx in (b.x0 / cell).toInt()..(b.x1 / cell).toInt())
                    for (cy in (b.y0 / cell).toInt()..(b.y1 / cell).toInt())
                        map.getOrPut(key(cx, cy)) { ArrayList() }.add(b)
            }
        }

        private fun key(x: Int, y: Int) = (x.toLong() shl 32) or (y.toLong() and 0xffffffffL)

        fun coveredFraction(r: RectD): Double {
            val area = r.area
            if (area <= 0) return 0.0
            val seen = java.util.IdentityHashMap<RectD, Boolean>()
            var covered = 0.0
            for (cx in (r.x0 / cell).toInt()..(r.x1 / cell).toInt())
                for (cy in (r.y0 / cell).toInt()..(r.y1 / cell).toInt()) {
                    val l = map[key(cx, cy)] ?: continue
                    for (b in l) {
                        if (seen.put(b, true) != null) continue
                        covered += r.intersectArea(b)
                    }
                }
            return (covered / area).coerceAtMost(1.0)
        }
    }

    companion object {
        private val HEX = "0123456789ABCDEF".toCharArray()

        fun n(v: Double): String {
            if (abs(v) < 0.00005) return "0"
            var s = String.format(Locale.ROOT, "%.4f", v)
            if (s.contains('.')) s = s.trimEnd('0').trimEnd('.')
            return if (s == "-0") "0" else s
        }

        fun ensureOwnResources(page: PDPage): PDResources {
            val own = page.cosObject.getDictionaryObject(COSName.RESOURCES) as? COSDictionary
            if (own != null) return page.resources
            val inherited = page.resources
            val copy = if (inherited != null) COSDictionary(inherited.cosObject) else COSDictionary()
            val r = PDResources(copy)
            page.resources = r
            return r
        }

        /** Tesseract-Sprachcode → BCP-47 */
        fun langTag(tess: String?): String? = when (tess?.substringBefore('_')) {
            null -> null
            "deu" -> "de"
            "fra" -> "fr"
            "eng" -> "en"
            "ltz" -> "lb"
            "ita" -> "it"
            "spa" -> "es"
            "por" -> "pt"
            "nld" -> "nl"
            "lat" -> "la"
            else -> null
        }
    }
}

/** Ersetzt den Seiteninhalt durch ein Seitenbild (Modus „vorhandenen Text immer ersetzen“). */
object PageRasterReplacer {
    fun replace(doc: PDDocument, page: PDPage, geom: PageGeometry, jpeg: ByteArray, w: Int, h: Int) {
        val img = doc.document.createCOSStream()
        img.setItem(COSName.TYPE, COSName.XOBJECT)
        img.setItem(COSName.SUBTYPE, COSName.IMAGE)
        img.setInt(COSName.WIDTH, w)
        img.setInt(COSName.HEIGHT, h)
        img.setInt(COSName.BITS_PER_COMPONENT, 8)
        img.setItem(COSName.COLORSPACE, COSName.DEVICERGB)
        img.createRawOutputStream().use { it.write(jpeg) }
        img.setItem(COSName.FILTER, COSName.DCT_DECODE)
        val res = COSDictionary()
        val xo = COSDictionary()
        xo.setItem(COSName.getPDFName("Im0"), img)
        res.setItem(COSName.XOBJECT, xo)
        val procset = COSArray()
        procset.add(COSName.getPDFName("PDF")); procset.add(COSName.getPDFName("ImageC"))
        res.setItem(COSName.PROC_SET, procset)
        page.resources = PDResources(res)
        val m = geom.imageCtmForDisplay()
        val n = OcrLayerWriter.Companion::n
        val content = "q ${n(m.a)} ${n(m.b)} ${n(m.c)} ${n(m.d)} ${n(m.e)} ${n(m.f)} cm /Im0 Do Q\n"
        val s = doc.document.createCOSStream()
        s.createOutputStream(COSName.FLATE_DECODE).use { it.write(content.toByteArray(Charsets.ISO_8859_1)) }
        page.cosObject.setItem(COSName.CONTENTS, s)
        page.cosObject.removeItem(COSName.GROUP)
    }
}

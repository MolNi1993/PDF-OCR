package app.pdfocr.core

import com.tom_roush.pdfbox.contentstream.operator.Operator
import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSNumber
import com.tom_roush.pdfbox.cos.COSObject
import com.tom_roush.pdfbox.cos.COSStream
import com.tom_roush.pdfbox.pdfparser.PDFStreamParser
import com.tom_roush.pdfbox.pdfwriter.ContentStreamWriter
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.common.PDStream
import com.tom_roush.pdfbox.pdmodel.graphics.form.PDFormXObject
import java.util.IdentityHashMap
import kotlin.math.min

/** Ergebnis der Inhaltsanalyse einer Seite. */
class PageContentInfo {
    var imageCoverage = 0.0          // Anteil der Seitenfläche, der von Bildern bedeckt ist (≤ 1)
    var largestImageArea = 0.0
    var largestImageDpi = 0.0        // effektive Auflösung des größten Bildes
    var largestImage: COSStream? = null   // Bildobjekt des größten Bildes (für dpi-Angabe im JPEG)
    var fullPageImage = false        // ein Bild bedeckt ≥ 85 % der Seite (typischer Scan)
    var invisibleTextOps = 0         // unsichtbarer Text (Tr 3/7 oder voll transparent) – typisch für OCR-Ebenen
    var occludedTextOps = 0          // sichtbarer Text, der unter einem seitenfüllenden Bild liegt
    var visibleTextOps = 0
    var removedTextOps = 0
    var parseError: String? = null
    val hasAnyText get() = invisibleTextOps + occludedTextOps + visibleTextOps > 0
    override fun toString() =
        "Bilder=${"%.0f".format(imageCoverage * 100)}% (dpi ${"%.0f".format(largestImageDpi)}${if (fullPageImage) ", Vollbild" else ""}), " +
            "Text: unsichtbar=$invisibleTextOps verdeckt=$occludedTextOps sichtbar=$visibleTextOps entfernt=$removedTextOps" +
            (parseError?.let { ", Fehler: $it" } ?: "")
}

/**
 * Analysiert Seiteninhalte (Bilder, vorhandener Text) und entfernt auf Wunsch vorhandene OCR-Textebenen:
 *  - unsichtbarer Text (Darstellungsmodus 3/7 oder Füll-/Strichdeckkraft 0) – auf der Seite und in Formular-XObjects,
 *  - Text, der unter einem seitenfüllenden Bild liegt (verdeckte OCR-Ebene, z. B. ältere Scanner-Software).
 * Sichtbarer Text bleibt unangetastet.
 */
class ContentProcessor(private val doc: PDDocument, private val log: (String) -> Unit) {

    private val processedForms = IdentityHashMap<COSStream, Boolean>()

    private class GState(var ctm: Affine, var tr: Int, var fillAlpha: Double, var strokeAlpha: Double) {
        fun copy() = GState(ctm, tr, fillAlpha, strokeAlpha)
        fun invisible(): Boolean = when (tr) {
            3, 7 -> true
            0, 4 -> fillAlpha <= 0.0
            1, 5 -> strokeAlpha <= 0.0
            else -> fillAlpha <= 0.0 && strokeAlpha <= 0.0
        }
    }

    private class ShowOp(val opIndex: Int, val operandStart: Int, val name: String, val invisible: Boolean)

    private class WalkResult {
        val shows = ArrayList<ShowOp>()
        val fullImageIndices = ArrayList<Int>()
    }

    fun process(page: PDPage, geom: PageGeometry, strip: Boolean): PageContentInfo {
        val info = PageContentInfo()
        val tokens: MutableList<Any> = try {
            val p = PDFStreamParser(page)
            p.parse()
            p.tokens
        } catch (e: Throwable) {
            info.parseError = e.javaClass.simpleName + ": " + (e.message ?: "")
            return info
        }
        val crop = RectD(geom.llx, geom.lly, geom.urx, geom.ury)
        val res = try { page.resources?.cosObject } catch (e: Throwable) { null }
        val wr = WalkResult()
        try {
            walk(tokens, res, GState(Affine.IDENTITY, 0, 1.0, 1.0), 0, info, crop, geom.area, strip, wr)
        } catch (e: Throwable) {
            info.parseError = "Analyse: " + e.javaClass.simpleName + ": " + (e.message ?: "")
            return info
        }
        val lastFull = wr.fullImageIndices.maxOrNull() ?: -1
        val remove = ArrayList<ShowOp>()
        for (s in wr.shows) {
            when {
                s.invisible -> { info.invisibleTextOps++; remove.add(s) }
                s.opIndex < lastFull -> { info.occludedTextOps++; remove.add(s) }
                else -> info.visibleTextOps++
            }
        }
        if (strip && remove.isNotEmpty()) {
            val newTokens = removeShows(tokens, remove)
            val stream = PDStream(doc)
            stream.createOutputStream(COSName.FLATE_DECODE).use { os -> ContentStreamWriter(os).writeTokens(newTokens) }
            page.setContents(stream)
            info.removedTextOps += remove.size
        }
        return info
    }

    private fun walk(
        tokens: List<Any>, resources: COSDictionary?, start: GState, depth: Int,
        info: PageContentInfo, crop: RectD, pageArea: Double, strip: Boolean, wr: WalkResult?
    ) {
        val stack = ArrayList<GState>()
        var gs = start.copy()
        var operandStart = 0
        val operands = ArrayList<Any>()
        for ((i, t) in tokens.withIndex()) {
            if (t !is Operator) {
                if (operands.isEmpty()) operandStart = i
                operands.add(t)
                continue
            }
            val opStart = if (operands.isEmpty()) i else operandStart
            when (t.name) {
                "q" -> stack.add(gs.copy())
                "Q" -> if (stack.isNotEmpty()) gs = stack.removeAt(stack.size - 1)
                "cm" -> numbers(operands)?.let { Affine.of(it) }?.let { gs.ctm = it.times(gs.ctm) }
                "Tr" -> (operands.lastOrNull() as? COSNumber)?.let { gs.tr = it.intValue() }
                "gs" -> (operands.lastOrNull() as? COSName)?.let { applyExtGState(resources, it, gs) }
                "Tj", "TJ", "'", "\"" -> {
                    if (wr != null) wr.shows.add(ShowOp(i, opStart, t.name, gs.invisible()))
                    else countFormShow(gs, info)
                }
                "Do" -> (operands.lastOrNull() as? COSName)?.let { name ->
                    handleDo(name, resources, gs, depth, info, crop, pageArea, strip, wr, i)
                }
                "BI" -> {
                    val p = t.imageParameters
                    val w = p?.getInt(COSName.W, p.getInt(COSName.WIDTH, 0)) ?: 0
                    val h = p?.getInt(COSName.H, p.getInt(COSName.HEIGHT, 0)) ?: 0
                    val full = registerImage(gs.ctm, w, h, info, crop, pageArea)
                    if (full && wr != null) wr.fullImageIndices.add(i)
                }
            }
            operands.clear()
        }
    }

    private fun countFormShow(gs: GState, info: PageContentInfo) {
        // Text in Formular-XObjects: unsichtbar → wird entfernt (beim Umschreiben des Formulars gezählt)
        if (!gs.invisible()) info.visibleTextOps++
    }

    private fun handleDo(
        name: COSName, resources: COSDictionary?, gs: GState, depth: Int, info: PageContentInfo,
        crop: RectD, pageArea: Double, strip: Boolean, wr: WalkResult?, opIndex: Int
    ) {
        val xobjs = resources?.getDictionaryObject(COSName.XOBJECT) as? COSDictionary ?: return
        val xo = xobjs.getDictionaryObject(name) as? COSStream ?: return
        when (xo.getCOSName(COSName.SUBTYPE)) {
            COSName.IMAGE -> {
                val full = registerImage(gs.ctm, xo.getInt(COSName.WIDTH, 0), xo.getInt(COSName.HEIGHT, 0), info, crop, pageArea, xo)
                if (full && wr != null) wr.fullImageIndices.add(opIndex)
            }
            COSName.FORM -> {
                if (depth > 12) return
                val m = (xo.getDictionaryObject(COSName.MATRIX) as? COSArray)?.let { arr -> numbers(arr.cosList()) }?.let { Affine.of(it) }
                    ?: Affine.IDENTITY
                val formRes = (xo.getDictionaryObject(COSName.RESOURCES) as? COSDictionary) ?: resources
                val inner = GState(m.times(gs.ctm), gs.tr, gs.fillAlpha, gs.strokeAlpha)
                processForm(xo, formRes, inner, depth + 1, info, crop, pageArea, strip)
            }
        }
    }

    /** Formular-XObject analysieren und unsichtbaren Text darin entfernen (jedes Formular nur einmal umschreiben). */
    private fun processForm(
        xo: COSStream, res: COSDictionary?, gs: GState, depth: Int, info: PageContentInfo,
        crop: RectD, pageArea: Double, strip: Boolean
    ) {
        val tokens: MutableList<Any> = try {
            val p = PDFStreamParser(PDFormXObject(xo))
            p.parse()
            p.tokens
        } catch (e: Throwable) {
            log("  Formular nicht lesbar: ${e.message}")
            return
        }
        // Für Formulare: eigene Liste der Textoperatoren, um unsichtbaren Text gezielt zu entfernen
        val local = WalkResult()
        walkFormCollect(tokens, res, gs, depth, info, crop, pageArea, strip, local)
        val invisible = local.shows.filter { it.invisible }
        info.invisibleTextOps += invisible.size
        info.visibleTextOps += local.shows.size - invisible.size
        if (strip && invisible.isNotEmpty() && processedForms[xo] != true) {
            processedForms[xo] = true
            val newTokens = removeShows(tokens, invisible)
            xo.createOutputStream(COSName.FLATE_DECODE).use { os -> ContentStreamWriter(os).writeTokens(newTokens) }
            info.removedTextOps += invisible.size
        }
    }

    private fun walkFormCollect(
        tokens: List<Any>, resources: COSDictionary?, start: GState, depth: Int,
        info: PageContentInfo, crop: RectD, pageArea: Double, strip: Boolean, local: WalkResult
    ) {
        val stack = ArrayList<GState>()
        var gs = start.copy()
        var operandStart = 0
        val operands = ArrayList<Any>()
        for ((i, t) in tokens.withIndex()) {
            if (t !is Operator) {
                if (operands.isEmpty()) operandStart = i
                operands.add(t)
                continue
            }
            val opStart = if (operands.isEmpty()) i else operandStart
            when (t.name) {
                "q" -> stack.add(gs.copy())
                "Q" -> if (stack.isNotEmpty()) gs = stack.removeAt(stack.size - 1)
                "cm" -> numbers(operands)?.let { Affine.of(it) }?.let { gs.ctm = it.times(gs.ctm) }
                "Tr" -> (operands.lastOrNull() as? COSNumber)?.let { gs.tr = it.intValue() }
                "gs" -> (operands.lastOrNull() as? COSName)?.let { applyExtGState(resources, it, gs) }
                "Tj", "TJ", "'", "\"" -> local.shows.add(ShowOp(i, opStart, t.name, gs.invisible()))
                "Do" -> (operands.lastOrNull() as? COSName)?.let { name ->
                    handleDo(name, resources, gs, depth, info, crop, pageArea, strip, null, i)
                }
                "BI" -> {
                    val p = t.imageParameters
                    val w = p?.getInt(COSName.W, p.getInt(COSName.WIDTH, 0)) ?: 0
                    val h = p?.getInt(COSName.H, p.getInt(COSName.HEIGHT, 0)) ?: 0
                    registerImage(gs.ctm, w, h, info, crop, pageArea)
                }
            }
            operands.clear()
        }
    }

    private fun applyExtGState(resources: COSDictionary?, name: COSName, gs: GState) {
        val dict = (resources?.getDictionaryObject(COSName.EXT_G_STATE) as? COSDictionary)?.getDictionaryObject(name) as? COSDictionary ?: return
        (dict.getDictionaryObject(COSName.getPDFName("ca")) as? COSNumber)?.let { gs.fillAlpha = it.floatValue().toDouble() }
        (dict.getDictionaryObject(COSName.getPDFName("CA")) as? COSNumber)?.let { gs.strokeAlpha = it.floatValue().toDouble() }
    }

    /** Registriert ein gezeichnetes Bild. @return true, wenn es (nahezu) die ganze Seite bedeckt. */
    private fun registerImage(
        ctm: Affine, wPx: Int, hPx: Int, info: PageContentInfo, crop: RectD, pageArea: Double, stream: COSStream? = null
    ): Boolean {
        if (pageArea <= 0) return false
        val pts = listOf(ctm.apply(0.0, 0.0), ctm.apply(1.0, 0.0), ctm.apply(0.0, 1.0), ctm.apply(1.0, 1.0))
        val r = RectD(pts.minOf { it[0] }, pts.minOf { it[1] }, pts.maxOf { it[0] }, pts.maxOf { it[1] })
        val a = r.intersectArea(crop)
        val frac = a / pageArea
        info.imageCoverage = min(1.0, info.imageCoverage + frac)
        if (a > info.largestImageArea && wPx > 0 && hPx > 0) {
            info.largestImageArea = a
            info.largestImage = stream
            val sx = ctm.scaleX()
            val sy = ctm.scaleY()
            if (sx > 0 && sy > 0) {
                // Bild-x-Achse ↔ Breite, y-Achse ↔ Höhe
                val dpiX = wPx / (sx / 72.0)
                val dpiY = hPx / (sy / 72.0)
                info.largestImageDpi = min(dpiX, dpiY)
            }
        }
        val full = frac >= 0.85
        if (full) info.fullPageImage = true
        return full
    }

    private fun numbers(ops: List<Any>): List<Double>? {
        if (ops.isEmpty()) return null
        val out = ArrayList<Double>(ops.size)
        for (o in ops) {
            val b = if (o is COSObject) o.getObject() else o
            out.add((b as? COSNumber)?.floatValue()?.toDouble() ?: return null)
        }
        return out
    }

    private fun COSArray.cosList(): List<Any> = (0 until size()).map { getObject(it) ?: com.tom_roush.pdfbox.cos.COSNull.NULL }

    /** Entfernt Textoperatoren samt Operanden; ' und " werden durch gleichwertige Zeilenwechsel ersetzt. */
    private fun removeShows(tokens: List<Any>, remove: List<ShowOp>): List<Any> {
        val byStart = HashMap<Int, ShowOp>()
        for (r in remove) byStart[r.operandStart] = r
        val out = ArrayList<Any>(tokens.size)
        var i = 0
        while (i < tokens.size) {
            val r = byStart[i]
            if (r != null && r.opIndex >= i) {
                when (r.name) {
                    "'" -> out.add(Operator.getOperator("T*"))
                    "\"" -> {
                        // aw ac string "  →  aw Tw ac Tc T*
                        val ops = tokens.subList(i, r.opIndex)
                        if (ops.size >= 3 && ops[0] is COSBase && ops[1] is COSBase) {
                            out.add(ops[0]); out.add(Operator.getOperator("Tw"))
                            out.add(ops[1]); out.add(Operator.getOperator("Tc"))
                        }
                        out.add(Operator.getOperator("T*"))
                    }
                }
                i = r.opIndex + 1
                continue
            }
            out.add(tokens[i])
            i++
        }
        return out
    }
}

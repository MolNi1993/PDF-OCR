package app.pdfocr.core

import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSFloat
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSNumber
import com.tom_roush.pdfbox.cos.COSObject
import com.tom_roush.pdfbox.cos.COSStream
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import java.io.InputStream
import java.util.IdentityHashMap
import kotlin.math.max

/**
 * Bringt übergroße Bildseiten auf ihre echte Papiergröße.
 *
 * Manche JPEG→PDF-Programme setzen jedes Bildpixel als 1 pt (72 dpi) – ein A4-Scan mit 300 dpi wird so zu einer
 * 87,5 × 123,7 cm großen Seite. Die Textebene muss im selben Maßstab liegen (Fließtext ≈ 44 pt statt 11 pt);
 * Leseprogramme mit festen Schwellen in Punkt (z. B. der Lesemodus von Xodo) machen dann aus jeder Zeile einen
 * eigenen Absatz mit riesigen Abständen. Die Seite wird deshalb verlustfrei verkleinert: Seitenrahmen und
 * eine Skalierungsmatrix vor dem Inhalt – das Bild selbst bleibt unverändert. Anmerkungen sowie Lesezeichen-
 * und Linkziele werden mit umgerechnet.
 */
object PageNormalizer {
    const val MIN_LONG_SIDE_PT = 1300.0     // > A3 (1191 pt)
    const val MAX_EFFECTIVE_DPI = 150.0
    const val A4_LONG_PT = 841.89

    class Decision(val scale: Double, val reason: String)

    fun decide(geom: PageGeometry, info: PageContentInfo): Decision? {
        if (!info.fullPageImage) return null
        val long = max(geom.displayW, geom.displayH)
        if (long <= MIN_LONG_SIDE_PT) return null
        val eff = info.largestImageDpi
        if (eff <= 0 || eff >= MAX_EFFECTIVE_DPI) return null
        var scale: Double? = null
        var reason = ""
        val meta = info.largestImage?.let { JpegDensity.read(it) }
        if (meta != null && meta in 100.0..1200.0) {
            val cand = eff / meta
            val newLong = long * cand
            if (newLong in 280.0..1450.0) {
                scale = cand
                reason = "Bildauflösung laut Bilddatei ${"%.0f".format(meta)} dpi"
            }
        }
        if (scale == null) {
            scale = A4_LONG_PT / long
            reason = "keine verwertbare dpi-Angabe – lange Seite auf A4 gesetzt"
        }
        if (scale >= 0.8) return null
        return Decision(scale, reason)
    }

    /** Skaliert Seite (Rahmen, Inhalt, Anmerkungen) um den Faktor s bezogen auf den Ursprung (0,0). */
    fun apply(doc: PDDocument, page: PDPage, s: Double) {
        val origMedia = page.mediaBox
        val origCrop = page.cropBox
        page.mediaBox = scaled(origMedia, s)
        page.cropBox = scaled(origCrop, s)
        for (key in listOf(COSName.BLEED_BOX, COSName.TRIM_BOX, COSName.ART_BOX)) {
            (page.cosObject.getDictionaryObject(key) as? COSArray)?.let { page.cosObject.setItem(key, scaleNumbers(it, s)) }
        }
        val f = OcrLayerWriter.n(s)
        val pre = doc.document.createCOSStream()
        pre.createOutputStream(COSName.FLATE_DECODE).use { it.write("q $f 0 0 $f 0 0 cm\n".toByteArray(Charsets.ISO_8859_1)) }
        val post = doc.document.createCOSStream()
        post.createOutputStream(COSName.FLATE_DECODE).use { it.write("\nQ\n".toByteArray(Charsets.ISO_8859_1)) }
        val arr = COSArray()
        arr.add(pre)
        when (val c = page.cosObject.getDictionaryObject(COSName.CONTENTS)) {
            is COSStream -> arr.add(c)
            is COSArray -> for (i in 0 until c.size()) (c.getObject(i) as? COSStream)?.let { arr.add(it) }
            else -> {}
        }
        arr.add(post)
        page.cosObject.setItem(COSName.CONTENTS, arr)
        // Anmerkungen
        val annots = page.cosObject.getDictionaryObject(COSName.ANNOTS) as? COSArray
        if (annots != null) for (i in 0 until annots.size()) {
            val a = annots.getObject(i) as? COSDictionary ?: continue
            for (k in listOf("Rect", "QuadPoints", "Vertices", "L", "CL", "RD")) {
                val key = COSName.getPDFName(k)
                (a.getDictionaryObject(key) as? COSArray)?.let { a.setItem(key, scaleNumbers(it, s)) }
            }
            (a.getDictionaryObject(COSName.getPDFName("InkList")) as? COSArray)?.let { ink ->
                val out = COSArray()
                for (j in 0 until ink.size()) (ink.getObject(j) as? COSArray)?.let { out.add(scaleNumbers(it, s)) }
                a.setItem(COSName.getPDFName("InkList"), out)
            }
        }
    }

    private fun scaled(r: PDRectangle, s: Double) = PDRectangle(
        (r.lowerLeftX * s).toFloat(), (r.lowerLeftY * s).toFloat(), (r.width * s).toFloat(), (r.height * s).toFloat()
    )

    private fun scaleNumbers(a: COSArray, s: Double): COSArray {
        val out = COSArray()
        for (i in 0 until a.size()) {
            val v = a.getObject(i)
            out.add(if (v is COSNumber) COSFloat((v.floatValue() * s).toFloat()) else v)
        }
        return out
    }

    /**
     * Rechnet alle Ziele mit Koordinaten (/XYZ, /FitH, /FitV, /FitR, /FitBH, /FitBV) um, die auf skalierte Seiten zeigen:
     * Gliederung, Links, benannte Ziele, Öffnungsaktion.
     */
    fun scaleDestinations(doc: PDDocument, pages: Map<COSDictionary, Double>) {
        if (pages.isEmpty()) return
        val byIdentity = IdentityHashMap<COSDictionary, Double>().apply { putAll(pages) }
        val done = IdentityHashMap<Any, Boolean>()
        val catalog = doc.documentCatalog.cosObject

        fun deref(b: COSBase?): COSBase? = if (b is COSObject) b.getObject() else b

        fun scaleDest(b0: COSBase?) {
            val b = deref(b0) ?: return
            if (b is COSDictionary) { scaleDest(b.getDictionaryObject(COSName.D)); return }
            val arr = b as? COSArray ?: return
            if (arr.size() < 2 || done.put(arr, true) != null) return
            val pg = deref(arr.get(0)) as? COSDictionary ?: return
            val s = byIdentity[pg] ?: return
            val type = (deref(arr.get(1)) as? COSName)?.name ?: return
            val idx = when (type) {
                "XYZ" -> listOf(2, 3)
                "FitH", "FitBH", "FitV", "FitBV" -> listOf(2)
                "FitR" -> listOf(2, 3, 4, 5)
                else -> emptyList()
            }
            for (i in idx) {
                if (i >= arr.size()) continue
                val v = deref(arr.get(i))
                if (v is COSNumber) arr.set(i, COSFloat((v.floatValue() * s).toFloat()))
            }
        }

        fun scaleAction(a0: COSBase?) {
            val a = deref(a0) as? COSDictionary ?: return
            if (done.put(a, true) != null) return
            if (a.getCOSName(COSName.S)?.name == "GoTo") scaleDest(a.getDictionaryObject(COSName.D))
            when (val next = a.getDictionaryObject(COSName.NEXT)) {
                is COSDictionary -> scaleAction(next)
                is COSArray -> for (i in 0 until next.size()) scaleAction(next.getObject(i))
                else -> {}
            }
        }

        // Gliederung
        fun walkOutline(item0: COSBase?, depth: Int) {
            var item = deref(item0) as? COSDictionary
            var guard = 0
            while (item != null && guard++ < 100_000 && depth < 64) {
                if (done.put(item, true) != null) break
                scaleDest(item.getDictionaryObject(COSName.DEST))
                scaleAction(item.getDictionaryObject(COSName.A))
                walkOutline(item.getDictionaryObject(COSName.FIRST), depth + 1)
                item = item.getDictionaryObject(COSName.NEXT) as? COSDictionary
            }
        }
        (catalog.getDictionaryObject(COSName.OUTLINES) as? COSDictionary)?.let { walkOutline(it.getDictionaryObject(COSName.FIRST), 0) }

        // Links auf allen Seiten
        for (p in doc.pages) {
            val annots = p.cosObject.getDictionaryObject(COSName.ANNOTS) as? COSArray ?: continue
            for (i in 0 until annots.size()) {
                val a = annots.getObject(i) as? COSDictionary ?: continue
                scaleDest(a.getDictionaryObject(COSName.DEST))
                scaleAction(a.getDictionaryObject(COSName.A))
            }
        }
        // Benannte Ziele (alt: /Dests, neu: /Names /Dests-Namensbaum)
        (catalog.getDictionaryObject(COSName.DESTS) as? COSDictionary)?.let { d ->
            for (k in d.keySet()) scaleDest(d.getDictionaryObject(k))
        }
        fun walkNameTree(n0: COSBase?, depth: Int) {
            val n = deref(n0) as? COSDictionary ?: return
            if (depth > 32 || done.put(n, true) != null) return
            (n.getDictionaryObject(COSName.NAMES) as? COSArray)?.let { names ->
                var i = 1
                while (i < names.size()) { scaleDest(names.getObject(i)); i += 2 }
            }
            (n.getDictionaryObject(COSName.KIDS) as? COSArray)?.let { kids -> for (i in 0 until kids.size()) walkNameTree(kids.getObject(i), depth + 1) }
        }
        ((catalog.getDictionaryObject(COSName.NAMES) as? COSDictionary)?.getDictionaryObject(COSName.DESTS))?.let { walkNameTree(it, 0) }
        // Öffnungsaktion
        when (val oa = catalog.getDictionaryObject(COSName.OPEN_ACTION)) {
            is COSArray -> scaleDest(oa)
            is COSDictionary -> scaleAction(oa)
            else -> {}
        }
    }
}

/** Liest die Auflösungsangabe (dpi) aus einem JPEG-Bild (JFIF-Kopf oder EXIF). */
object JpegDensity {
    fun read(stream: COSStream): Double? {
        val filter = stream.getDictionaryObject(COSName.FILTER)
        val isDct = filter == COSName.DCT_DECODE ||
            (filter is COSArray && filter.size() == 1 && filter.getObject(0) == COSName.DCT_DECODE)
        if (!isDct) return null
        return try {
            stream.createRawInputStream().use { read(it) }
        } catch (e: Throwable) {
            null
        }
    }

    fun read(input: InputStream): Double? {
        val head = ByteArray(256 * 1024)
        var n = 0
        while (n < head.size) {
            val r = input.read(head, n, head.size - n)
            if (r <= 0) break
            n += r
        }
        return parse(head, n)
    }

    fun parse(b: ByteArray, len: Int): Double? {
        fun u8(i: Int) = b[i].toInt() and 0xFF
        fun u16(i: Int) = (u8(i) shl 8) or u8(i + 1)
        if (len < 4 || u8(0) != 0xFF || u8(1) != 0xD8) return null
        var pos = 2
        var jfif: Double? = null
        var exif: Double? = null
        while (pos + 4 <= len) {
            if (u8(pos) != 0xFF) break
            val marker = u8(pos + 1)
            if (marker == 0xD8 || marker in 0xD0..0xD7) { pos += 2; continue }
            if (marker == 0xDA || marker == 0xD9) break     // Bilddaten beginnen
            val segLen = u16(pos + 2)
            val data = pos + 4
            if (marker == 0xE0 && data + 12 <= len && String(b, data, 5, Charsets.ISO_8859_1) == "JFIF\u0000") {
                val units = u8(data + 7)
                val xd = u16(data + 8)
                if (xd > 0) jfif = when (units) { 1 -> xd.toDouble(); 2 -> xd * 2.54; else -> null }
            } else if (marker == 0xE1 && data + 14 <= len && String(b, data, 6, Charsets.ISO_8859_1) == "Exif\u0000\u0000") {
                exif = parseExif(b, data + 6, minOf(len, data + segLen - 2))
            }
            pos += 2 + segLen
        }
        return jfif ?: exif
    }

    private fun parseExif(b: ByteArray, t: Int, end: Int): Double? {
        if (t + 8 > end) return null
        val le = b[t] == 'I'.code.toByte()
        fun u16(i: Int): Int = if (le) (b[i].toInt() and 0xFF) or ((b[i + 1].toInt() and 0xFF) shl 8)
        else ((b[i].toInt() and 0xFF) shl 8) or (b[i + 1].toInt() and 0xFF)
        fun u32(i: Int): Long = if (le) (u16(i).toLong() or (u16(i + 2).toLong() shl 16)) else ((u16(i).toLong() shl 16) or u16(i + 2).toLong())
        val ifd = t + u32(t + 4).toInt()
        if (ifd + 2 > end) return null
        val count = u16(ifd)
        var xres: Double? = null
        var unit = 2
        for (k in 0 until count) {
            val e = ifd + 2 + k * 12
            if (e + 12 > end) break
            val tag = u16(e)
            if (tag == 0x011A) {
                val off = t + u32(e + 8).toInt()
                if (off + 8 <= end) {
                    val num = u32(off).toDouble(); val den = u32(off + 4).toDouble()
                    if (den > 0) xres = num / den
                }
            } else if (tag == 0x0128) unit = u16(e + 8)
        }
        val x = xres ?: return null
        return when (unit) { 3 -> x * 2.54; 2 -> x; else -> null }
    }
}

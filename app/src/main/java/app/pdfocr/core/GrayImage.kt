package app.pdfocr.core

/** 8-Bit-Graustufenbild (0 = schwarz, 255 = weiß), zeilenweise ohne Füllbytes. */
class GrayImage(val width: Int, val height: Int, val data: ByteArray) {
    init {
        require(width > 0 && height > 0 && data.size >= width * height) { "Ungültiges Bild ${width}x$height" }
    }

    /** Dreht den Bildinhalt im Uhrzeigersinn um 0/90/180/270 Grad. */
    fun rotateCw(deg: Int): GrayImage {
        val r = ((deg % 360) + 360) % 360
        if (r == 0) return this
        val w = width
        val h = height
        val src = data
        return when (r) {
            90 -> {
                // neues Bild: Breite h, Höhe w; (x,y) -> (h-1-y, x)
                val out = ByteArray(w * h)
                for (y in 0 until h) {
                    val row = y * w
                    val nx = h - 1 - y
                    for (x in 0 until w) out[x * h + nx] = src[row + x]
                }
                GrayImage(h, w, out)
            }
            180 -> {
                val out = ByteArray(w * h)
                val n = w * h
                for (i in 0 until n) out[n - 1 - i] = src[i]
                GrayImage(w, h, out)
            }
            270 -> {
                // (x,y) -> (y, w-1-x)
                val out = ByteArray(w * h)
                for (y in 0 until h) {
                    val row = y * w
                    for (x in 0 until w) out[(w - 1 - x) * h + y] = src[row + x]
                }
                GrayImage(h, w, out)
            }
            else -> throw IllegalArgumentException("Drehung $deg nicht unterstützt")
        }
    }

    /** Verkleinert um ganzzahligen Faktor (Mittelwert über Blöcke). */
    fun downscale(factor: Int): GrayImage {
        if (factor <= 1) return this
        val nw = maxOf(1, width / factor)
        val nh = maxOf(1, height / factor)
        val out = ByteArray(nw * nh)
        val area = factor * factor
        for (ny in 0 until nh) {
            for (nx in 0 until nw) {
                var sum = 0
                val y0 = ny * factor
                val x0 = nx * factor
                for (dy in 0 until factor) {
                    val row = (y0 + dy) * width + x0
                    for (dx in 0 until factor) sum += data[row + dx].toInt() and 0xFF
                }
                out[ny * nw + nx] = (sum / area).toByte()
            }
        }
        return GrayImage(nw, nh, out)
    }

    /** Anteil dunkler Pixel (Stichprobe). Dient zum Erkennen leerer Seiten. */
    fun inkRatio(threshold: Int = 140): Double {
        val n = width * height
        val step = maxOf(1, n / 400_000)
        var dark = 0
        var total = 0
        var i = 0
        while (i < n) {
            if ((data[i].toInt() and 0xFF) < threshold) dark++
            total++
            i += step
        }
        return if (total == 0) 0.0 else dark.toDouble() / total
    }

    companion object {
        /** Wandelt ARGB-Pixel (eine Zeile) in Grau um; Transparenz wird auf Weiß gelegt. */
        fun argbRowToGray(px: IntArray, srcOffset: Int, count: Int, out: ByteArray, offset: Int) {
            for (i in 0 until count) {
                val c = px[srcOffset + i]
                val a = (c ushr 24) and 0xFF
                var r = (c shr 16) and 0xFF
                var g = (c shr 8) and 0xFF
                var b = c and 0xFF
                if (a < 255) {
                    r = (r * a + 255 * (255 - a)) / 255
                    g = (g * a + 255 * (255 - a)) / 255
                    b = (b * a + 255 * (255 - a)) / 255
                }
                out[offset + i] = ((r * 299 + g * 587 + b * 114) / 1000).toByte()
            }
        }
    }
}

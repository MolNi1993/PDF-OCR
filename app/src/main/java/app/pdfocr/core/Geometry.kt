package app.pdfocr.core

import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Affine Matrix in PDF-Konvention [a b c d e f]:
 *   x' = a*x + c*y + e
 *   y' = b*x + d*y + f
 * `m.times(n)` = m × n (erst m, dann n anwenden) – wie bei PDF "cm": CTM' = M × CTM.
 */
data class Affine(
    val a: Double, val b: Double, val c: Double,
    val d: Double, val e: Double, val f: Double
) {
    fun apply(x: Double, y: Double): DoubleArray = doubleArrayOf(a * x + c * y + e, b * x + d * y + f)

    fun times(o: Affine) = Affine(
        a * o.a + b * o.c, a * o.b + b * o.d,
        c * o.a + d * o.c, c * o.b + d * o.d,
        e * o.a + f * o.c + o.e, e * o.b + f * o.d + o.f
    )

    /** Länge des transformierten Einheitsvektors (1,0) bzw. (0,1). */
    fun scaleX(): Double = sqrt(a * a + b * b)
    fun scaleY(): Double = sqrt(c * c + d * d)

    companion object {
        val IDENTITY = Affine(1.0, 0.0, 0.0, 1.0, 0.0, 0.0)
        fun of(v: List<Double>): Affine? =
            if (v.size == 6 && v.all { !it.isNaN() && !it.isInfinite() }) Affine(v[0], v[1], v[2], v[3], v[4], v[5]) else null
    }
}

/**
 * Seitengeometrie: CropBox (Benutzerkoordinaten) + /Rotate.
 * "Anzeige" = so wie die Seite am Bildschirm erscheint (gedreht), Ursprung oben links, y nach unten, Einheit Punkt.
 */
class PageGeometry(
    val llx: Double, val lly: Double, val urx: Double, val ury: Double, rotation: Int
) {
    val rot: Int = normalizeRotation(rotation)
    val width = urx - llx
    val height = ury - lly
    val displayW: Double = if (rot == 90 || rot == 270) height else width
    val displayH: Double = if (rot == 90 || rot == 270) width else height

    /** Anzeige-Punkt (pt, oben links) → Benutzerkoordinaten. */
    fun displayToUser(dx: Double, dy: Double): DoubleArray = when (rot) {
        90 -> doubleArrayOf(llx + dy, lly + dx)
        180 -> doubleArrayOf(urx - dx, lly + dy)
        270 -> doubleArrayOf(urx - dy, ury - dx)
        else -> doubleArrayOf(llx + dx, ury - dy)
    }

    /** Anzeige-Richtungsvektor → Benutzerkoordinaten-Vektor. */
    fun displayVecToUser(vx: Double, vy: Double): DoubleArray = when (rot) {
        90 -> doubleArrayOf(vy, vx)
        180 -> doubleArrayOf(-vx, vy)
        270 -> doubleArrayOf(-vy, -vx)
        else -> doubleArrayOf(vx, -vy)
    }

    /** CTM, die ein Bild (Einheitsquadrat, in Anzeige-Ausrichtung) genau über die sichtbare Seite legt. */
    fun imageCtmForDisplay(): Affine {
        val bl = displayToUser(0.0, displayH)
        val br = displayToUser(displayW, displayH)
        val tl = displayToUser(0.0, 0.0)
        return Affine(br[0] - bl[0], br[1] - bl[1], tl[0] - bl[0], tl[1] - bl[1], bl[0], bl[1])
    }

    val area: Double get() = abs(width * height)

    companion object {
        fun normalizeRotation(r: Int): Int {
            val q = (r / 90.0).roundToInt() * 90
            return ((q % 360) + 360) % 360
        }
    }
}

/** Ganzzahliges Rechteck (Pixel, oben links, x1/y1 exklusiv). */
data class Box(val x0: Int, val y0: Int, val x1: Int, val y1: Int) {
    val w get() = x1 - x0
    val h get() = y1 - y0
    val area get() = w.toLong().coerceAtLeast(0) * h.toLong().coerceAtLeast(0)
}

/** Rechteck in Gleitkomma (für Überlappungsprüfung). */
data class RectD(val x0: Double, val y0: Double, val x1: Double, val y1: Double) {
    val area get() = (x1 - x0).coerceAtLeast(0.0) * (y1 - y0).coerceAtLeast(0.0)
    fun intersectArea(o: RectD): Double {
        val w = minOf(x1, o.x1) - maxOf(x0, o.x0)
        val h = minOf(y1, o.y1) - maxOf(y0, o.y0)
        return if (w <= 0 || h <= 0) 0.0 else w * h
    }
}

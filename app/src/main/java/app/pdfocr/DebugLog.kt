package app.pdfocr

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStreamWriter
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Debug-Protokoll: pro Nutzung (App-Start) eine eigene .txt-Datei in files/logs.
 * Abruf über Menü → Debug-Protokoll (ansehen, ältere wählen, teilen, speichern, kopieren).
 *
 * Zeitsteuerung (Standardfeature 1.2):
 *  - die ersten 24 Stunden nach der Erstinstallation immer aktiv,
 *  - danach nur in den ersten [Policy.minutesAfterStart] Minuten nach jedem App-Start (Standard 1 Minute),
 *  - „Dauerhaft protokollieren“ oder „Jetzt sofort aktivieren“ (bis die App beendet wird) überstimmen das.
 */
object DebugLog {
    const val KEY_MINUTES = "log_minutes"
    const val KEY_FOREVER = "log_forever"
    const val DEFAULT_MINUTES = 1
    const val MAX_MINUTES = 100_000
    const val INSTALL_WINDOW_MS = 24L * 60 * 60 * 1000
    private const val MAX_FILES = 40

    enum class Reason { FOREVER, MANUAL, INSTALL_WINDOW, START_WINDOW }

    /** Reine Regel (ohne Android), damit sie getestet werden kann. */
    data class Policy(
        val installTime: Long,
        val processStart: Long,
        val minutesAfterStart: Int,
        val forever: Boolean,
        val manual: Boolean
    ) {
        fun reason(now: Long): Reason? = when {
            forever -> Reason.FOREVER
            manual -> Reason.MANUAL
            installTime > 0 && now >= installTime && now < installTime + INSTALL_WINDOW_MS -> Reason.INSTALL_WINDOW
            minutesAfterStart > 0 && now < processStart + minutesAfterStart * 60_000L -> Reason.START_WINDOW
            else -> null
        }

        /** Verbleibende Zeit des aktiven Zeitfensters (−1 = unbegrenzt bzw. bis zum Beenden). */
        fun remaining(now: Long): Long = when (reason(now)) {
            Reason.INSTALL_WINDOW -> maxOf(installTime + INSTALL_WINDOW_MS, if (minutesAfterStart > 0) processStart + minutesAfterStart * 60_000L else 0) - now
            Reason.START_WINDOW -> processStart + minutesAfterStart * 60_000L - now
            else -> -1
        }
    }

    private var app: Context? = null
    private var processStart = System.currentTimeMillis()
    private var installTime = 0L
    @Volatile
    var manual = false
        private set
    private var writer: OutputStreamWriter? = null
    private var headerWritten = false
    var currentFile: File? = null
        private set
    private val timeFmt = SimpleDateFormat("HH:mm:ss.SSS", Locale.ROOT)

    fun dir(ctx: Context) = File(ctx.filesDir, "logs").apply { mkdirs() }

    /** Beim App-Start aufrufen. */
    @Synchronized
    fun init(ctx: Context) {
        if (app != null) return
        app = ctx.applicationContext
        processStart = System.currentTimeMillis()
        installTime = try {
            ctx.packageManager.getPackageInfo(ctx.packageName, 0).firstInstallTime
        } catch (_: Throwable) {
            0L
        }
        // alte Protokolle aufräumen
        dir(ctx).listFiles()?.filter { it.name.endsWith(".txt") }?.sortedByDescending { it.lastModified() }?.drop(MAX_FILES)?.forEach { it.delete() }
        i("Protokoll aktiv: ${reasonText(policy().reason(System.currentTimeMillis()))}")
    }

    /** Ältere Bezeichnung (Tests). */
    fun start(ctx: Context) = init(ctx)

    fun minutes(ctx: Context): Int =
        Prefs.sp(ctx).getString(KEY_MINUTES, null)?.trim()?.toIntOrNull()?.coerceIn(0, MAX_MINUTES) ?: DEFAULT_MINUTES

    fun forever(ctx: Context): Boolean = Prefs.sp(ctx).getBoolean(KEY_FOREVER, false)

    fun policy(): Policy {
        val c = app
        return Policy(installTime, processStart, if (c == null) DEFAULT_MINUTES else minutes(c), c != null && forever(c), manual)
    }

    fun isActive(): Boolean = policy().reason(System.currentTimeMillis()) != null

    /** „Jetzt sofort aktivieren“: gilt bis die App beendet wird. */
    fun setManual(on: Boolean) {
        if (on) {
            manual = true
            i("Protokoll manuell eingeschaltet")
        } else {
            i("Manuelle Aktivierung ausgeschaltet")
            manual = false
            check()
        }
    }

    /** Öffnet bzw. schließt die Datei passend zur Zeitsteuerung. */
    @Synchronized
    private fun check(): Boolean {
        val reason = policy().reason(System.currentTimeMillis())
        if (reason != null && writer == null) open(reason)
        if (reason == null && writer != null) {
            write("${timeFmt.format(Date())} — Protokollzeitraum beendet, weitere Einträge werden nicht aufgezeichnet —")
            try { writer?.close() } catch (_: Throwable) {}
            writer = null
        }
        return reason != null
    }

    private fun open(reason: Reason) {
        val c = app ?: return
        try {
            val f = currentFile ?: File(dir(c), "PDF-OCR_" + SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.ROOT).format(Date(processStart)) + ".txt")
            currentFile = f
            writer = OutputStreamWriter(FileOutputStream(f, true), Charsets.UTF_8)
            if (!headerWritten) {
                headerWritten = true
                val am = c.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
                val mi = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
                write("${c.getString(R.string.app_name)} – Debug-Protokoll")
                write("Version ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}), Ausgabe ${BuildConfig.FLAVOR}, Paket ${c.packageName}")
                write("Gerät: ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} / API ${Build.VERSION.SDK_INT}, ABI ${Build.SUPPORTED_ABIS.joinToString()}, Kerne ${Runtime.getRuntime().availableProcessors()}, " +
                    "RAM gesamt ${mi.totalMem / 1048576} MB, frei ${mi.availMem / 1048576} MB, Java-Heap max ${Runtime.getRuntime().maxMemory() / 1048576} MB")
                write("App gestartet: ${SimpleDateFormat("dd.MM.yyyy HH:mm:ss", Locale.ROOT).format(Date(processStart))}, Oberflächensprache ${L10n.current(c)}")
                write("-".repeat(70))
            } else {
                write("${timeFmt.format(Date())} — Protokollierung wieder aufgenommen (${reasonText(reason)}) —")
            }
        } catch (_: Throwable) {
            writer = null
        }
    }

    private fun reasonText(r: Reason?) = when (r) {
        Reason.FOREVER -> "dauerhaft"
        Reason.MANUAL -> "manuell eingeschaltet"
        Reason.INSTALL_WINDOW -> "erste 24 Stunden nach der Installation"
        Reason.START_WINDOW -> "erste ${policy().minutesAfterStart} Minute(n) nach dem Start"
        null -> "nein"
    }

    @Synchronized
    private fun write(s: String) {
        try {
            writer?.apply { write(s); write("\n"); flush() }
        } catch (_: Throwable) {
        }
    }

    @Synchronized
    fun i(msg: String) {
        if (!check()) return
        write("${timeFmt.format(Date())} [${Thread.currentThread().name}] $msg")
    }

    @Synchronized
    fun e(msg: String, t: Throwable? = null) {
        if (!check()) return
        i("FEHLER: $msg")
        if (t != null) {
            val sw = StringWriter()
            t.printStackTrace(PrintWriter(sw))
            write(sw.toString())
        }
    }

    /** Statuszeile für Einstellungen und Protokollansicht (in der Oberflächensprache). */
    fun statusText(ctx: Context): String {
        val p = policy()
        val now = System.currentTimeMillis()
        return when (p.reason(now)) {
            Reason.FOREVER -> ctx.getString(R.string.log_status_forever)
            Reason.MANUAL -> ctx.getString(R.string.log_status_manual)
            Reason.INSTALL_WINDOW -> ctx.getString(R.string.log_status_install, Fmt.duration(p.remaining(now)))
            Reason.START_WINDOW -> ctx.getString(R.string.log_status_start, Fmt.duration(p.remaining(now)))
            null -> ctx.getString(R.string.log_status_off)
        }
    }

    fun files(ctx: Context): List<File> =
        dir(ctx).listFiles()?.filter { it.name.endsWith(".txt") }?.sortedByDescending { it.lastModified() } ?: emptyList()
}

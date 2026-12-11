package app.pdfocr

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import app.pdfocr.ui.MainActivity

/** Vordergrunddienst: die Texterkennung läuft weiter, auch wenn die App im Hintergrund ist oder der Bildschirm aus ist. */
class OcrService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var worker: Thread? = null
    private var ticker: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CANCEL -> {
                DebugLog.i("Abbruch angefordert (Benachrichtigung/App)")
                JobRepository.cancel.set(true)
                return START_NOT_STICKY
            }
        }
        val req = JobRepository.pending
        if (req == null || worker?.isAlive == true) {
            if (worker?.isAlive != true) stopSelf()
            return START_NOT_STICKY
        }
        JobRepository.pending = null
        startInForeground(buildNotification(JobRepository.state.value))
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "pdfocr:ocr").apply { acquire(12 * 60 * 60 * 1000L) }
        ticker = scope.launch {
            while (isActive) {
                delay(1000)
                val st = JobRepository.state.value
                if (st.running) notify(buildNotification(st))
            }
        }
        worker = Thread({
            try {
                JobRunner(applicationContext).run(req)
            } catch (t: Throwable) {
                DebugLog.e("Dienst: unerwarteter Fehler", t)
            } finally {
                finishService()
            }
        }, "ocr-job").apply { start() }
        return START_NOT_STICKY
    }

    private fun startInForeground(n: Notification) {
        ServiceCompat.startForeground(
            this, NOTIF_ID, n,
            if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        )
    }

    private fun finishService() {
        ticker?.cancel()
        try { wakeLock?.let { if (it.isHeld) it.release() } } catch (_: Throwable) {}
        val st = JobRepository.state.value
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        notifyDone(st)
        stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        try { wakeLock?.let { if (it.isHeld) it.release() } } catch (_: Throwable) {}
        super.onDestroy()
    }

    private fun nm() = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    private fun notify(n: Notification) {
        try { nm().notify(NOTIF_ID, n) } catch (_: Throwable) {}
    }

    private fun contentIntent(): PendingIntent = PendingIntent.getActivity(
        this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    private fun buildNotification(st: JobState): Notification {
        val pct = (st.fraction * 100).toInt()
        val cancelPi = PendingIntent.getService(
            this, 1, Intent(this, OcrService::class.java).setAction(ACTION_CANCEL), PendingIntent.FLAG_IMMUTABLE
        )
        val c = L10n.ctx(this)
        val eta = st.etaNow()
        val text = c.getString(R.string.notif_text, pct, Fmt.duration(st.elapsedNow()),
            if (eta < 0) c.getString(R.string.eta_calculating) else c.getString(R.string.notif_eta_approx, Fmt.duration(eta)))
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_ocr)
            .setContentTitle(if (st.fileCount > 0) c.getString(R.string.notif_title_file, st.fileIndex, st.fileCount, st.fileName) else c.getString(R.string.notif_title_preparing))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText("$text\n${st.detail}"))
            .setProgress(100, pct, st.phase == Phase.PREPARING)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setContentIntent(contentIntent())
            .addAction(0, c.getString(R.string.btn_cancel), cancelPi)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    private fun notifyDone(st: JobState) {
        val c = L10n.ctx(this)
        val ok = st.results.count { it.ok }
        val title = c.getString(when (st.phase) {
            Phase.CANCELLED -> R.string.notif_done_cancelled
            Phase.ERROR -> R.string.notif_done_error
            else -> R.string.notif_done_ok
        })
        val n = NotificationCompat.Builder(this, CHANNEL_DONE)
            .setSmallIcon(R.drawable.ic_stat_ocr)
            .setContentTitle(title)
            .setContentText(c.getString(R.string.notif_done_text, ok, st.fileCount, Fmt.duration(st.elapsedMs)))
            .setContentIntent(contentIntent())
            .setAutoCancel(true)
            .build()
        try { nm().notify(NOTIF_DONE_ID, n) } catch (_: Throwable) {}
    }

    companion object {
        const val CHANNEL = "ocr_progress"
        const val CHANNEL_DONE = "ocr_done"
        const val NOTIF_ID = 1001
        const val NOTIF_DONE_ID = 1002
        const val ACTION_CANCEL = "app.pdfocr.action.CANCEL"

        fun createChannels(ctx: Context) {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val c = L10n.ctx(ctx)
            nm.createNotificationChannel(NotificationChannel(CHANNEL, c.getString(R.string.ch_progress), NotificationManager.IMPORTANCE_LOW))
            nm.createNotificationChannel(NotificationChannel(CHANNEL_DONE, c.getString(R.string.ch_done), NotificationManager.IMPORTANCE_DEFAULT))
        }

        fun start(ctx: Context, req: JobRequest) {
            JobRepository.pending = req
            JobRepository.cancel.set(false)
            ContextCompat.startForegroundService(ctx, Intent(ctx, OcrService::class.java))
        }

        fun cancel(ctx: Context) {
            JobRepository.cancel.set(true)
            try {
                ctx.startService(Intent(ctx, OcrService::class.java).setAction(ACTION_CANCEL))
            } catch (_: Throwable) {
            }
        }
    }
}

object Fmt {
    fun duration(ms: Long): String {
        if (ms < 0) return "–"
        val s = ms / 1000
        return "%02d:%02d:%02d".format(s / 3600, (s / 60) % 60, s % 60)
    }

    fun size(b: Long): String = when {
        b < 0 -> ""
        b < 1024 -> "$b B"
        b < 1048576 -> "%.0f KB".format(b / 1024.0)
        else -> "%.1f MB".format(b / 1048576.0)
    }
}

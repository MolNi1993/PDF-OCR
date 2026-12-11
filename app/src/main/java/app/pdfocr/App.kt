package app.pdfocr

import android.app.Application
import android.content.res.Configuration
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import app.pdfocr.engine.Tessdata
import app.pdfocr.io.Inputs
import java.io.File
import kotlin.concurrent.thread

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        L10n.init(this)
        DebugLog.init(this)
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            DebugLog.e("Absturz in Thread ${t.name}", e)
            prev?.uncaughtException(t, e)
        }
        Prefs.ensureOcrDefaults(this)
        PDFBoxResourceLoader.init(applicationContext)
        OcrService.createChannels(this)
        JobRepository.modelsStatus.value = L10n.str(R.string.start_preparing_models)
        JobRepository.inputs.value = Inputs.load(this)
        // Reste eines abgebrochenen Laufs entfernen
        if (!JobRepository.state.value.running) File(cacheDir, "job").deleteRecursively()
        thread(name = "tessdata-install") {
            try {
                val t0 = System.currentTimeMillis()
                if (!Tessdata.isInstalled(this)) {
                    JobRepository.modelsStatus.value = L10n.str(R.string.models_installing)
                    val n = Tessdata.install(this) { d, tot -> JobRepository.modelsStatus.value = L10n.str(R.string.models_installing_n, d, tot) }
                    DebugLog.i("Sprachmodelle eingerichtet: $n Datei(en) in ${System.currentTimeMillis() - t0} ms")
                }
                DebugLog.i("Verfügbare Sprachmodelle: ${Tessdata.available(this).joinToString()}")
                JobRepository.modelsStatus.value = ""
                JobRepository.modelsReady.value = true
            } catch (e: Throwable) {
                DebugLog.e("Sprachmodelle konnten nicht eingerichtet werden", e)
                JobRepository.modelsStatus.value = L10n.str(R.string.models_error, e.message ?: e.javaClass.simpleName)
            }
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // App-Sprache wurde evtl. in den Android-Einstellungen geändert → übernehmen
        L10n.init(this)
        OcrService.createChannels(this)
    }
}

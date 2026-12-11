package app.pdfocr.ui

import android.content.Intent
import android.os.Bundle
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.IntentCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import app.pdfocr.BuildConfig
import app.pdfocr.DebugLog
import app.pdfocr.L10n
import app.pdfocr.Prefs
import app.pdfocr.R
import app.pdfocr.databinding.ActivityLanguageBinding

/** Sprachwahl-Bildschirm beim ersten Start (nur GitHub-Ausgabe; startet auf Englisch). */
class LanguageActivity : AppCompatActivity() {
    companion object {
        const val EXTRA_NEXT = "next"

        fun needed(ctx: android.content.Context): Boolean =
            BuildConfig.LANGUAGE_PICKER_ON_FIRST_START && !Prefs.sp(ctx).getBoolean(L10n.KEY_CHOSEN, false)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val b = ActivityLanguageBinding.inflate(layoutInflater)
        setContentView(b.root)
        ViewCompat.setOnApplyWindowInsetsListener(b.root) { v, insets ->
            val sys = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(sys.left, sys.top, sys.right, sys.bottom)
            insets
        }
        val ids = mapOf("en" to R.id.btnEn, "de" to R.id.btnDe, "fr" to R.id.btnFr)
        b.group.check(ids[L10n.current(this)] ?: R.id.btnEn)
        b.group.addOnButtonCheckedListener { _, id, checked ->
            if (!checked) return@addOnButtonCheckedListener
            val tag = ids.entries.firstOrNull { it.value == id }?.key ?: return@addOnButtonCheckedListener
            if (tag != L10n.current(this)) L10n.set(this, tag)   // Bildschirm erscheint gleich in der neuen Sprache
        }
        b.btnContinue.setOnClickListener {
            Prefs.sp(this).edit().putBoolean(L10n.KEY_CHOSEN, true).commit()
            Prefs.ensureOcrDefaults(this, force = true)   // OCR-Sprachen passend zur gewählten Sprache vorbelegen
            DebugLog.i("Sprachwahl beim ersten Start: ${L10n.current(this)}, OCR-Sprachen ${Prefs.languages(this)}")
            val next = IntentCompat.getParcelableExtra(intent, EXTRA_NEXT, Intent::class.java)
            val i = (next?.let { Intent(it) } ?: Intent()).setClass(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            startActivity(i)
            finish()
        }
    }
}

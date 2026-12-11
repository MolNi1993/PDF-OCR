package app.pdfocr.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import app.pdfocr.BuildConfig
import app.pdfocr.DebugLog
import app.pdfocr.R
import app.pdfocr.databinding.ActivityLogBinding
import java.io.File
import java.text.DateFormat
import java.util.Date

/** Debug-Protokolle ansehen, ältere auswählen, teilen, speichern, kopieren. */
class LogActivity : AppCompatActivity() {
    private lateinit var b: ActivityLogBinding
    private var files: List<File> = emptyList()
    private var current: File? = null

    private val saveDoc = registerForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri: Uri? ->
        val f = current ?: return@registerForActivityResult
        if (uri != null) {
            try {
                contentResolver.openOutputStream(uri, "wt")?.use { out -> f.inputStream().use { it.copyTo(out) } }
                Toast.makeText(this, R.string.log_saved, Toast.LENGTH_SHORT).show()
            } catch (e: Throwable) {
                Toast.makeText(this, getString(R.string.log_save_failed, e.message ?: e.javaClass.simpleName), Toast.LENGTH_LONG).show()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        b = ActivityLogBinding.inflate(layoutInflater)
        setContentView(b.root)
        ViewCompat.setOnApplyWindowInsetsListener(b.root) { v, insets ->
            val sys = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(sys.left, sys.top, sys.right, sys.bottom)
            insets
        }
        b.toolbar.setNavigationOnClickListener { finish() }
        b.toolbar.subtitle = DebugLog.statusText(this)
        files = DebugLog.files(this)
        val fmt = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.MEDIUM, resources.configuration.locales[0])
        val labels = files.map { f ->
            (if (f == DebugLog.currentFile) getString(R.string.log_current) else "") + fmt.format(Date(f.lastModified())) + " · " + (f.length() / 1024) + " KB"
        }
        b.spinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, labels)
        b.spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) = show(files[pos])
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }
        if (files.isEmpty()) b.text.setText(R.string.log_none)
        b.btnShare.setOnClickListener { share() }
        b.btnSave.setOnClickListener { current?.let { saveDoc.launch(it.name) } }
        b.btnCopy.setOnClickListener {
            val f = current ?: return@setOnClickListener
            val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText(getString(R.string.menu_log), f.readText()))
            Toast.makeText(this, R.string.log_copied, Toast.LENGTH_SHORT).show()
        }
    }

    private fun show(f: File) {
        current = f
        val max = 400_000L
        val text = if (f.length() > max) {
            getString(R.string.log_truncated) + "\n" + f.inputStream().use { s ->
                s.skip(f.length() - max); s.readBytes().toString(Charsets.UTF_8)
            }
        } else f.readText()
        b.text.text = text
        b.scroll.post { b.scroll.fullScroll(View.FOCUS_DOWN) }
    }

    private fun share() {
        val f = current ?: return
        val uri = FileProvider.getUriForFile(this, BuildConfig.APPLICATION_ID + ".files", f)
        val i = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_STREAM, uri)
            .putExtra(Intent.EXTRA_SUBJECT, getString(R.string.log_share_subject, getString(R.string.app_name), f.name))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        i.clipData = ClipData.newRawUri(f.name, uri)
        startActivity(Intent.createChooser(i, getString(R.string.log_share_title)))
    }
}

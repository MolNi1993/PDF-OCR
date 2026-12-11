package app.pdfocr.ui

import android.Manifest
import android.content.ClipData
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.provider.DocumentsContract
import android.view.View
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import app.pdfocr.BuildConfig
import app.pdfocr.DebugLog
import app.pdfocr.Fmt
import app.pdfocr.JobRepository
import app.pdfocr.JobRequest
import app.pdfocr.JobState
import app.pdfocr.OcrService
import app.pdfocr.Phase
import app.pdfocr.Prefs
import app.pdfocr.R
import app.pdfocr.databinding.ActivityMainBinding
import app.pdfocr.databinding.ItemFileBinding
import app.pdfocr.databinding.ItemResultBinding
import app.pdfocr.io.InputItem
import app.pdfocr.io.Inputs
import app.pdfocr.io.OutTarget
import app.pdfocr.io.Outputs
import kotlin.system.exitProcess

class MainActivity : AppCompatActivity() {
    private lateinit var b: ActivityMainBinding

    private val pickSingle = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) addUris(listOf(uri), persist = true, source = "Einzeldatei")
    }
    private val pickMulti = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) addUris(uris, persist = true, source = "Mehrfachauswahl")
    }
    private val pickFolder = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) addFolder(uri)
    }
    private val pickOutput = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) setOutputFolder(uri)
    }
    private val grantFolder = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri -> onGrantResult(uri) }
    private val notifPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    // Ordnerfreigaben vor dem Start
    private val overrides = HashMap<String, OutTarget>()
    private val grantQueue = ArrayDeque<String>()
    private var currentGrant: String? = null
    private var lastResultsShown: Int = -1
    private var lastPhase: Phase = Phase.IDLE

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (LanguageActivity.needed(this)) {
            // GitHub-Ausgabe: beim ersten Start zuerst die Sprache wählen (geteilte Dateien werden weitergereicht)
            startActivity(Intent(this, LanguageActivity::class.java).putExtra(LanguageActivity.EXTRA_NEXT, intent))
            finish()
            return
        }
        b = ActivityMainBinding.inflate(layoutInflater)
        setContentView(b.root)
        ViewCompat.setOnApplyWindowInsetsListener(b.root) { v, insets ->
            val sys = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(sys.left, sys.top, sys.right, sys.bottom)
            insets
        }
        b.toolbar.inflateMenu(R.menu.main)
        b.toolbar.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                R.id.action_settings -> startActivity(Intent(this, SettingsActivity::class.java))
                R.id.action_log -> startActivity(Intent(this, LogActivity::class.java))
                R.id.action_about -> showAbout()
            }
            true
        }

        b.btnSingle.setOnClickListener { if (!guardRunning()) pickSingle.launch(arrayOf("application/pdf")) }
        b.btnMulti.setOnClickListener { if (!guardRunning()) pickMulti.launch(arrayOf("application/pdf")) }
        b.btnFolder.setOnClickListener { if (!guardRunning()) pickFolder.launch(null) }
        b.btnOutput.setOnClickListener { pickOutput.launch(Prefs.outputTree(this)) }
        b.btnOutputReset.setOnClickListener {
            Prefs.setOutputTree(this, null)
            DebugLog.i("Ausgabeordner zurückgesetzt → Ordner der Eingabedatei")
            refreshSettingsLabels()
        }
        b.btnSettings.setOnClickListener { startActivity(Intent(this, SettingsActivity::class.java)) }
        b.btnStart.setOnClickListener { startOcr() }
        b.btnCancel.setOnClickListener {
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.cancel_title)
                .setMessage(R.string.cancel_msg)
                .setPositiveButton(R.string.btn_cancel) { _, _ -> OcrService.cancel(this) }
                .setNegativeButton(R.string.cancel_no, null)
                .show()
        }
        b.btnReset.setOnClickListener { confirmReset() }
        b.btnExit.setOnClickListener { confirmExit() }

        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { JobRepository.inputs.collect { renderInputs(it) } }
                launch { JobRepository.state.collect { renderState(it) } }
                launch {
                    JobRepository.modelsStatus.collect { s ->
                        b.modelsStatus.visibility = if (s.isEmpty()) View.GONE else View.VISIBLE
                        b.modelsStatus.text = s
                    }
                }
                launch { JobRepository.modelsReady.collect { renderState(JobRepository.state.value) } }
                launch {
                    while (true) {
                        delay(1000)
                        val st = JobRepository.state.value
                        if (st.running) renderTimes(st)
                    }
                }
            }
        }
        handleIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        refreshSettingsLabels()
    }

    /** „Teilen“ / „Öffnen mit“ aus anderen Apps. */
    private fun handleIntent(intent: Intent?) {
        intent ?: return
        val uris = ArrayList<Uri>()
        when (intent.action) {
            Intent.ACTION_SEND -> IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)?.let { uris.add(it) }
            Intent.ACTION_SEND_MULTIPLE -> IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)?.let { uris.addAll(it) }
            Intent.ACTION_VIEW -> intent.data?.let { uris.add(it) }
        }
        if (uris.isNotEmpty()) {
            addUris(uris, persist = true, source = "Teilen/Öffnen mit")
            setIntent(Intent(this, MainActivity::class.java))
        }
    }

    private fun guardRunning(): Boolean {
        if (JobRepository.state.value.running) {
            Snackbar.make(b.root, R.string.snack_locked, Snackbar.LENGTH_SHORT).show()
            return true
        }
        return false
    }

    private fun addUris(uris: List<Uri>, persist: Boolean, source: String) {
        lifecycleScope.launch {
            val items = withContext(Dispatchers.IO) { uris.mapNotNull { Inputs.fromDocument(this@MainActivity, it, persist) } }
            addItems(items, source)
        }
    }

    private fun addFolder(tree: Uri) {
        val recursive = Prefs.subfolders(this)
        val snack = Snackbar.make(b.root, R.string.snack_reading_folder, Snackbar.LENGTH_INDEFINITE).also { it.show() }
        lifecycleScope.launch {
            val items = withContext(Dispatchers.IO) { Inputs.fromTree(this@MainActivity, tree, recursive) }
            snack.dismiss()
            if (items.isEmpty()) {
                Snackbar.make(b.root, R.string.snack_no_pdfs, Snackbar.LENGTH_LONG).show()
                DebugLog.i("Ordnerauswahl ohne PDFs: $tree")
            } else addItems(items, "Ordner" + if (recursive) " (mit Unterordnern)" else "")
        }
    }

    /** Hinzufügen, nicht ersetzen: neue Dateien werden an die Liste angehängt (Doppelte übersprungen). */
    private fun addItems(items: List<InputItem>, source: String) {
        val cur = JobRepository.inputs.value
        val known = cur.map { it.uri }.toHashSet()
        val fresh = items.filter { known.add(it.uri) }
        val list = cur + fresh
        JobRepository.inputs.value = list
        Inputs.save(this, list)
        if (!JobRepository.state.value.running && JobRepository.state.value.phase != Phase.IDLE) JobRepository.reset()
        DebugLog.i("Eingabe ($source): ${fresh.size} neu, ${items.size - fresh.size} doppelt, gesamt ${list.size}")
        val msg = if (items.size == fresh.size) resources.getQuantityString(R.plurals.added_files, fresh.size, fresh.size)
        else getString(R.string.added_with_dupes, fresh.size, items.size - fresh.size)
        Snackbar.make(b.root, msg, Snackbar.LENGTH_SHORT).show()
    }

    private fun removeItem(item: InputItem) {
        if (guardRunning()) return
        val list = JobRepository.inputs.value.filter { it.uri != item.uri }
        JobRepository.inputs.value = list
        Inputs.save(this, list)
    }

    private fun renderInputs(list: List<InputItem>) {
        b.fileList.removeAllViews()
        b.inputCount.text = if (list.isEmpty()) "" else resources.getQuantityString(R.plurals.file_count, list.size, list.size)
        b.emptyHint.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
        val max = 300
        for ((i, item) in list.take(max).withIndex()) {
            val row = ItemFileBinding.inflate(layoutInflater, b.fileList, false)
            row.num.text = "${i + 1}."
            row.name.text = item.name
            row.sub.text = listOf(item.folderLabel, Fmt.size(item.size)).filter { it.isNotEmpty() }.joinToString(" · ")
            row.remove.setOnClickListener { removeItem(item) }
            b.fileList.addView(row.root)
        }
        if (list.size > max) {
            val more = ItemFileBinding.inflate(layoutInflater, b.fileList, false)
            more.name.text = getString(R.string.more_files, list.size - max)
            more.remove.visibility = View.INVISIBLE
            b.fileList.addView(more.root)
        }
        renderState(JobRepository.state.value)
    }

    private fun refreshSettingsLabels() {
        b.outputLabel.text = Outputs.defaultTreeLabel(this)?.let { getString(R.string.output_fixed, it) }
            ?: getString(R.string.output_default)
        b.btnOutputReset.isEnabled = Prefs.outputTree(this) != null
        b.langLabel.text = getString(R.string.languages_label, Prefs.languageSummary(this))
        b.modeLabel.text = Prefs.modeSummary(this)
    }

    private fun renderState(st: JobState) {
        val ready = JobRepository.modelsReady.value
        b.btnStart.isEnabled = ready && !st.running && JobRepository.inputs.value.isNotEmpty()
        b.btnStart.text = when {
            !ready -> getString(R.string.start_preparing_models)
            st.running -> getString(R.string.start_running)
            else -> getString(R.string.btn_start)
        }
        listOf(b.btnSingle, b.btnMulti, b.btnFolder).forEach { it.isEnabled = !st.running }
        b.progressCard.visibility = if (st.phase == Phase.IDLE) View.GONE else View.VISIBLE
        if (st.running && !lastPhase.let { it == Phase.PREPARING || it == Phase.RUNNING }) {
            b.scroll.post { b.scroll.smoothScrollTo(0, maxOf(0, b.progressCard.top - 24)) }
        }
        lastPhase = st.phase
        b.btnCancel.visibility = if (st.running) View.VISIBLE else View.GONE
        b.progTitle.text = when (st.phase) {
            Phase.PREPARING -> getString(R.string.prog_preparing)
            Phase.RUNNING -> getString(R.string.prog_file, st.fileIndex, st.fileCount)
            Phase.DONE -> getString(R.string.prog_done, st.results.count { it.ok }, st.fileCount)
            Phase.CANCELLED -> getString(R.string.prog_cancelled)
            Phase.ERROR -> getString(R.string.prog_error)
            Phase.IDLE -> ""
        }
        b.progFile.text = st.fileName
        b.progFile.visibility = if (st.running && st.fileName.isNotEmpty()) View.VISIBLE else View.GONE
        b.progBar.isIndeterminate = st.phase == Phase.PREPARING
        if (!b.progBar.isIndeterminate) b.progBar.setProgressCompat((st.fraction * 1000).toInt(), true)
        b.progDetail.text = st.detail
        renderTimes(st)

        // Ergebnisse
        if (st.results.size != lastResultsShown) {
            lastResultsShown = st.results.size
            b.resultList.removeAllViews()
            b.resultCard.visibility = if (st.results.isEmpty()) View.GONE else View.VISIBLE
            for (r in st.results) {
                val row = ItemResultBinding.inflate(layoutInflater, b.resultList, false)
                row.title.text = (if (r.ok) "✓ " else "✗ ") + r.inputName
                row.title.setTextColor(ContextCompat.getColor(this, if (r.ok) R.color.ok_green else R.color.err_red))
                row.detail.text = r.detail
                row.where.text = r.outputLabel?.let { "→ $it" } ?: ""
                row.where.visibility = if (r.outputLabel == null) View.GONE else View.VISIBLE
                row.actions.visibility = if (r.outputUri == null) View.GONE else View.VISIBLE
                r.outputUri?.let { u ->
                    row.open.setOnClickListener { openPdf(Uri.parse(u)) }
                    row.share.setOnClickListener { sharePdf(Uri.parse(u)) }
                }
                b.resultList.addView(row.root)
            }
        }
    }

    private fun renderTimes(st: JobState) {
        b.progPercent.text = "${(st.fraction * 100).toInt()} %"
        b.progElapsed.text = Fmt.duration(st.elapsedNow())
        val eta = st.etaNow()
        b.progEta.text = when {
            st.phase == Phase.DONE -> "00:00:00"
            !st.running -> "–"
            eta < 0 -> getString(R.string.eta_calculating)
            else -> Fmt.duration(eta)
        }
    }

    // ---------- Start mit einmaliger Ordnerfreigabe ----------

    private fun startOcr() {
        val items = JobRepository.inputs.value
        if (items.isEmpty() || JobRepository.state.value.running) return
        overrides.clear()
        grantQueue.clear()
        val needed = LinkedHashSet<String>()
        for (it in items) Outputs.resolve(this, it).needsGrantDocId?.let { id -> needed.add(id) }
        grantQueue.addAll(needed)
        askNextGrant()
    }

    private fun askNextGrant() {
        val id = grantQueue.removeFirstOrNull()
        if (id == null) {
            launchJob(); return
        }
        currentGrant = id
        val label = Inputs.labelForDocId(Inputs.EXT_AUTH, id)
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.grant_title)
            .setMessage(getString(R.string.grant_msg, label))
            .setCancelable(false)
            .setPositiveButton(R.string.grant_ok) { _, _ ->
                grantFolder.launch(DocumentsContract.buildDocumentUri(Inputs.EXT_AUTH, id))
            }
            .setNegativeButton(R.string.grant_download) { _, _ ->
                overrides[id] = Outputs.downloadTarget()
                askNextGrant()
            }
            .show()
    }

    private fun onGrantResult(uri: Uri?) {
        val id = currentGrant ?: return
        currentGrant = null
        if (uri == null) {
            DebugLog.i("Ordnerfreigabe abgelehnt: $id → Download")
            overrides[id] = Outputs.downloadTarget()
        } else {
            try {
                contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            } catch (e: Throwable) {
                DebugLog.e("Freigabe nicht speicherbar", e)
            }
            val tid = DocumentsContract.getTreeDocumentId(uri)
            val covers = id == tid || id.startsWith(if (tid.endsWith(":")) tid else "$tid/")
            if (covers) {
                DebugLog.i("Ordner freigegeben: $tid")
            } else {
                // anderer Ordner gewählt → dieser wird für die betroffenen Dateien verwendet
                overrides[id] = OutTarget.Tree(uri.toString(), tid, Inputs.labelForDocId(uri.authority, tid))
                DebugLog.i("Anderer Ordner gewählt für $id: $tid")
            }
        }
        askNextGrant()
    }

    private fun launchJob() {
        val items = JobRepository.inputs.value
        if (items.isEmpty()) return
        val targets = HashMap<String, OutTarget>()
        for (it in items) {
            val r = Outputs.resolve(this, it, overrides)
            targets[it.uri] = r.target ?: r.fallback
        }
        lastResultsShown = -1
        DebugLog.i("Start: ${items.size} Datei(en); Ziele: " + targets.values.map { it.label }.distinct().joinToString(" | "))
        OcrService.start(this, JobRequest(items, targets))
    }

    // ---------- Ergebnisse ----------

    private fun openPdf(uri: Uri) {
        val i = Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/pdf").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try {
            startActivity(Intent.createChooser(i, getString(R.string.open_with)))
        } catch (e: Throwable) {
            Toast.makeText(this, R.string.no_pdf_app, Toast.LENGTH_LONG).show()
        }
    }

    private fun sharePdf(uri: Uri) {
        val i = Intent(Intent.ACTION_SEND).setType("application/pdf").putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        i.clipData = ClipData.newRawUri("PDF", uri)
        startActivity(Intent.createChooser(i, getString(R.string.share_pdf)))
    }

    private fun setOutputFolder(uri: Uri) {
        try {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        } catch (e: Throwable) {
            DebugLog.e("Ausgabeordner: Berechtigung nicht speicherbar", e)
        }
        Prefs.setOutputTree(this, uri)
        DebugLog.i("Standard-Ausgabeordner: ${Outputs.defaultTreeLabel(this)}")
        refreshSettingsLabels()
    }

    // ---------- Zurücksetzen / Beenden ----------

    private fun confirmReset() {
        val st = JobRepository.state.value
        if (st.running) {
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.reset_running_title)
                .setMessage(R.string.reset_running_msg)
                .setPositiveButton(R.string.reset_running_yes) { _, _ ->
                    OcrService.cancel(this); doReset()
                }
                .setNegativeButton(R.string.btn_no, null).show()
            return
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.reset_title)
            .setMessage(R.string.reset_msg)
            .setPositiveButton(R.string.btn_reset) { _, _ -> doReset() }
            .setNegativeButton(R.string.btn_no, null).show()
    }

    private fun doReset() {
        JobRepository.inputs.value = emptyList()
        Inputs.save(this, emptyList())
        lastResultsShown = -1
        Handler(Looper.getMainLooper()).postDelayed({ JobRepository.reset() }, if (JobRepository.state.value.running) 1500 else 0)
        DebugLog.i("Eingaben zurückgesetzt")
    }

    private fun confirmExit() {
        if (JobRepository.state.value.running) {
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.exit_title)
                .setMessage(R.string.exit_running_msg)
                .setPositiveButton(R.string.btn_exit) { _, _ -> OcrService.cancel(this); exitNow(800) }
                .setNegativeButton(R.string.btn_no, null).show()
        } else exitNow(0)
    }

    private fun exitNow(delayMs: Long) {
        DebugLog.i("App wird beendet")
        stopService(Intent(this, OcrService::class.java))
        finishAndRemoveTask()
        Handler(Looper.getMainLooper()).postDelayed({
            Process.killProcess(Process.myPid()); exitProcess(0)
        }, delayMs + 300)
    }

    private fun showAbout() {
        MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.app_name))
            .setMessage(getString(R.string.about_msg, BuildConfig.VERSION_NAME))
            .setPositiveButton(android.R.string.ok, null).show()
    }
}

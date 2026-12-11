package app.pdfocr.ui

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.preference.EditTextPreference
import androidx.preference.MultiSelectListPreference
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.SwitchPreferenceCompat
import app.pdfocr.BuildConfig
import app.pdfocr.DebugLog
import app.pdfocr.L10n
import app.pdfocr.Prefs
import app.pdfocr.R
import app.pdfocr.databinding.ActivitySettingsBinding
import app.pdfocr.io.Outputs

class SettingsActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val b = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(b.root)
        ViewCompat.setOnApplyWindowInsetsListener(b.root) { v, insets ->
            val sys = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(sys.left, sys.top, sys.right, sys.bottom)
            insets
        }
        b.toolbar.setNavigationOnClickListener { finish() }
        if (savedInstanceState == null) {
            supportFragmentManager.beginTransaction().replace(R.id.container, SettingsFragment()).commit()
        }
    }

    class SettingsFragment : PreferenceFragmentCompat() {
        /** Sprachliste aufgeklappt? Standard: eingeklappt. */
        private var langExpanded = false
        private val ticker = Handler(Looper.getMainLooper())
        private val tick = object : Runnable {
            override fun run() {
                refreshLogStatus()
                ticker.postDelayed(this, 1000)
            }
        }

        private val pickOutput = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
            if (uri != null) {
                try {
                    requireContext().contentResolver.takePersistableUriPermission(
                        uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    )
                } catch (e: Throwable) {
                    DebugLog.e("Ausgabeordner: Berechtigung nicht speicherbar", e)
                }
                Prefs.setOutputTree(requireContext(), uri)
                DebugLog.i("Standard-Ausgabeordner (Einstellungen): ${Outputs.defaultTreeLabel(requireContext())}")
                refresh()
            }
        }

        override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
            setPreferencesFromResource(R.xml.preferences, rootKey)
            langExpanded = savedInstanceState?.getBoolean("langExpanded") ?: false

            // Sprache der Oberfläche (eingeklappte Liste)
            findPreference<Preference>("ui_lang_header")?.setOnPreferenceClickListener {
                langExpanded = !langExpanded; refreshLanguage(); true
            }
            for (tag in L10n.SUPPORTED) {
                findPreference<Preference>("ui_lang_$tag")?.setOnPreferenceClickListener {
                    if (tag != L10n.current(requireContext())) L10n.set(requireContext(), tag)
                    langExpanded = false
                    refreshLanguage()
                    true
                }
            }

            findPreference<Preference>("output_folder")?.setOnPreferenceClickListener {
                pickOutput.launch(Prefs.outputTree(requireContext())); true
            }
            findPreference<Preference>("output_folder_reset")?.setOnPreferenceClickListener {
                Prefs.setOutputTree(requireContext(), null); refresh(); true
            }
            findPreference<MultiSelectListPreference>("languages")?.setOnPreferenceChangeListener { _, _ ->
                view?.post { refresh() }; true
            }
            findPreference<Preference>("primary_lang")?.setOnPreferenceChangeListener { _, _ ->
                view?.post { refresh() }; true
            }

            // Debug-Protokoll
            findPreference<SwitchPreferenceCompat>("log_now")?.apply {
                isChecked = DebugLog.manual
                setOnPreferenceChangeListener { _, v -> DebugLog.setManual(v == true); view?.post { refreshLogStatus() }; true }
            }
            findPreference<EditTextPreference>(DebugLog.KEY_MINUTES)?.apply {
                setOnBindEditTextListener { it.inputType = InputType.TYPE_CLASS_NUMBER; it.setSelection(it.text.length) }
                setOnPreferenceChangeListener { _, v ->
                    val n = (v as? String)?.trim()?.toIntOrNull()
                    if (n == null || n < 0) false
                    else {
                        if (n > DebugLog.MAX_MINUTES) text = DebugLog.MAX_MINUTES.toString()
                        DebugLog.i("Protokollzeitraum nach dem Start: ${n.coerceAtMost(DebugLog.MAX_MINUTES)} min")
                        view?.post { refreshLogStatus() }
                        n <= DebugLog.MAX_MINUTES
                    }
                }
            }
            findPreference<SwitchPreferenceCompat>(DebugLog.KEY_FOREVER)?.setOnPreferenceChangeListener { _, v ->
                DebugLog.i("Dauerhaft protokollieren: $v"); view?.post { refreshLogStatus() }; true
            }
            findPreference<Preference>("log_open")?.setOnPreferenceClickListener {
                startActivity(Intent(requireContext(), LogActivity::class.java)); true
            }

            findPreference<Preference>("about")?.summary = getString(R.string.pref_about_sum, BuildConfig.VERSION_NAME)
            refresh()
        }

        override fun onSaveInstanceState(outState: Bundle) {
            super.onSaveInstanceState(outState)
            outState.putBoolean("langExpanded", langExpanded)
        }

        override fun onResume() {
            super.onResume()
            ticker.post(tick)
        }

        override fun onPause() {
            ticker.removeCallbacks(tick)
            super.onPause()
        }

        private fun refreshLanguage() {
            val ctx = context ?: return
            val cur = L10n.current(ctx)
            findPreference<Preference>("ui_lang_header")?.apply {
                title = L10n.NAMES[cur]
                summary = getString(if (langExpanded) R.string.pref_ui_lang_expanded else R.string.pref_ui_lang_collapsed)
            }
            for (tag in L10n.SUPPORTED) {
                findPreference<Preference>("ui_lang_$tag")?.apply {
                    isVisible = langExpanded
                    title = (if (tag == cur) "●   " else "○   ") + L10n.NAMES[tag]
                }
            }
        }

        private fun refreshLogStatus() {
            val ctx = context ?: return
            findPreference<Preference>("log_status")?.summary = DebugLog.statusText(ctx)
            findPreference<SwitchPreferenceCompat>("log_now")?.isChecked = DebugLog.manual
            findPreference<EditTextPreference>(DebugLog.KEY_MINUTES)?.apply {
                if (text.isNullOrBlank()) text = DebugLog.DEFAULT_MINUTES.toString()
                summary = getString(R.string.pref_log_minutes_sum, DebugLog.minutes(ctx))
            }
        }

        private fun refresh() {
            val ctx = context ?: return
            refreshLanguage()
            refreshLogStatus()
            findPreference<Preference>("output_folder")?.summary =
                Outputs.defaultTreeLabel(ctx) ?: getString(R.string.pref_output_none)
            findPreference<MultiSelectListPreference>("languages")?.summary =
                getString(R.string.pref_languages_sum, Prefs.languageSummary(ctx))
        }
    }
}

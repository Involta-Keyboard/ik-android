package ru.involta.keyboard.settings

import android.app.Activity
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputType
import android.util.TypedValue
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import ru.involta.keyboard.speech.ModelStore
import ru.involta.keyboard.speech.Models
import rkr.simplekeyboard.inputmethod.BuildConfig
import rkr.simplekeyboard.inputmethod.R
import rkr.simplekeyboard.inputmethod.latin.settings.SettingsActivity
import java.io.File
import kotlin.concurrent.thread

/** Launcher screen: keyboard status, model download, test fields, licences. */
class MainActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private val spec = Models.GIGAAM_V4
    private lateinit var store: ModelStore
    private lateinit var imeStatus: TextView
    private lateinit var modelStatus: TextView
    private lateinit var progress: ProgressBar
    private lateinit var modelButton: Button
    @Volatile private var downloading = false
    @Volatile private var cancelDownload = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = ModelStore(this)
        val pad = dp(16)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }

        col.addView(header(R.string.ik_main_keyboard))
        imeStatus = TextView(this).also { col.addView(it) }
        col.addView(button(R.string.ik_main_enable) { startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)) })
        col.addView(button(R.string.ik_main_pick) {
            (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).showInputMethodPicker()
        })
        col.addView(button(R.string.ik_main_layouts) { startActivity(Intent(this, SettingsActivity::class.java)) })

        col.addView(header(R.string.ik_main_model))
        col.addView(TextView(this).apply { text = "${spec.title}\n${spec.license} · ${spec.id}" })
        modelStatus = TextView(this).also { col.addView(it) }
        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 1000 }
        col.addView(progress)
        modelButton = Button(this).also { col.addView(it) }
        if (BuildConfig.DEBUG && File(filesDir, "debug_source.wav").exists()) {
            col.addView(TextView(this).apply { setText(R.string.ik_main_debug_wav); setTextColor(0xFFB00020.toInt()) })
        }

        col.addView(header(R.string.ik_dict_open))
        col.addView(button(R.string.ik_dict_open) { startActivity(Intent(this, DictionaryActivity::class.java)) })

        col.addView(header(R.string.ik_main_test))
        col.addView(field("Обычное поле (многострочное)", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES, 0, "test_plain", R.id.ik_test_plain))
        col.addView(field("Поле с IME_FLAG_NO_FULLSCREEN", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES, EditorInfo.IME_FLAG_NO_FULLSCREEN, "test_nofullscreen", R.id.ik_test_nofullscreen))
        col.addView(field("Пароль", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD, 0, "test_password", R.id.ik_test_password))

        EditorStyleSection.addTo(col, this)

        col.addView(header(R.string.ik_main_licenses))
        col.addView(button(R.string.ik_main_licenses) { startActivity(Intent(this, LicensesActivity::class.java)) })

        setContentView(ScrollView(this).apply { addView(col) })
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
        val enabled = imm.enabledInputMethodList.any { it.packageName == packageName }
        imeStatus.setText(if (enabled) R.string.ik_main_status_on else R.string.ik_main_status_off)
        if (downloading) return
        val installed = store.isInstalled(spec)
        progress.progress = if (installed) 1000 else 0
        modelStatus.text = if (installed) getString(R.string.ik_main_model_ready) else getString(R.string.ik_main_model_absent)
        modelButton.text = if (installed) getString(R.string.ik_main_delete) else
            getString(R.string.ik_main_download, (spec.totalBytes / 1_000_000).toInt())
        modelButton.setOnClickListener { if (installed) { store.delete(spec); refresh() } else download() }
    }

    private fun download() {
        downloading = true
        cancelDownload = false
        modelButton.setText(R.string.ik_main_cancel_download)
        modelButton.setOnClickListener { cancelDownload = true }
        thread(name = "ik-model-download") {
            val result = runCatching {
                store.download(spec, { done, total ->
                    main.post {
                        progress.progress = (done * 1000 / total).toInt()
                        modelStatus.text = getString(R.string.ik_main_model_progress, (done / 1_000_000).toInt(), (total / 1_000_000).toInt())
                    }
                }, { cancelDownload })
            }
            main.post {
                downloading = false
                refresh()
                result.exceptionOrNull()?.let { modelStatus.text = getString(R.string.ik_main_model_failed, it.message) }
            }
        }
    }

    override fun onDestroy() {
        cancelDownload = true
        super.onDestroy()
    }

    private fun header(res: Int) = TextView(this).apply {
        setText(res)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
        setTypeface(typeface, Typeface.BOLD)
        setPadding(0, dp(20), 0, dp(6))
    }

    private fun button(res: Int, onClick: () -> Unit) = Button(this).apply {
        setText(res)
        setOnClickListener { onClick() }
    }

    // Stable ids: the fields keep their text across rotation, like real apps' fields.
    private fun field(hint: String, type: Int, imeFlags: Int, tag: String, viewId: Int) = EditText(this).apply {
        id = viewId
        this.hint = hint
        inputType = type
        imeOptions = imeFlags
        this.tag = tag
        contentDescription = tag
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
}

package ru.involta.keyboard.settings

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ProgressBar
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.ArrayAdapter
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import ru.involta.keyboard.candidates.Candidates
import ru.involta.keyboard.dictionary.DictionaryJson
import ru.involta.keyboard.dictionary.DictionaryRepository
import ru.involta.keyboard.dictionary.DictionarySettings
import ru.involta.keyboard.dictionary.LexWord
import ru.involta.keyboard.dictionary.Phonetics
import ru.involta.keyboard.dictionary.Rule
import ru.involta.keyboard.dictionary.RuleMode
import ru.involta.keyboard.dictionary.WordType
import ru.involta.keyboard.dictionary.morph.MorphData
import ru.involta.keyboard.dictionary.morph.MorphStore
import rkr.simplekeyboard.inputmethod.R
import java.util.concurrent.Executors
import kotlin.math.abs

/**
 * Screen 11 «Словарь и правила» (ТЗ p.14): search, learned words and replacement rules,
 * swipe left deletes, swipe right raises the weight, tap opens the parameters; global weight,
 * manual add, on/off switches, JSON import/export, reset, optional morphology data.
 */
class DictionaryActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor { r -> Thread(r, "ik-dict-ui") }
    private lateinit var repo: DictionaryRepository
    private lateinit var morph: MorphStore
    private lateinit var adapter: RowsAdapter
    private lateinit var search: EditText
    private lateinit var morphStatus: TextView
    private lateinit var morphButton: Button
    private lateinit var morphProgress: ProgressBar
    @Volatile private var morphBusy = false
    @Volatile private var morphCancel = false

    private sealed class Row {
        data class Header(val title: String) : Row()
        data class W(val w: LexWord) : Row()
        data class R(val r: Rule) : Row()
        data class Note(val text: String) : Row()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = getString(R.string.ik_dict_title)
        repo = Candidates.repository(this)
        morph = MorphStore(this)

        val list = ListView(this)
        list.addHeaderView(controls(), null, false)
        adapter = RowsAdapter()
        list.adapter = adapter
        setContentView(list)
        refresh()
    }

    override fun onDestroy() {
        morphCancel = true
        io.shutdown()
        super.onDestroy()
    }

    // --- controls ----------------------------------------------------------------------

    private fun controls(): View {
        val pad = dp(16)
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, pad, pad, 0) }
        search = EditText(this).apply {
            hint = getString(R.string.ik_dict_search)
            inputType = InputType.TYPE_CLASS_TEXT
            isSingleLine = true
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
                override fun afterTextChanged(s: Editable?) = refresh()
            })
        }
        col.addView(search)
        col.addView(small(getString(R.string.ik_dict_hint)))

        val s = repo.store.settings()
        col.addView(header(getString(R.string.ik_dict_settings)))
        col.addView(switch(R.string.ik_dict_enabled, s.dictionaryEnabled) { on -> save { it.copy(dictionaryEnabled = on) } })
        col.addView(switch(R.string.ik_dict_learning, s.learningEnabled) { on -> save { it.copy(learningEnabled = on) } })
        col.addView(small(getString(R.string.ik_dict_learning_note)))
        col.addView(switch(R.string.ik_dict_case_model, s.caseModelEnabled && Candidates.caseModelAvailable) { on -> save { it.copy(caseModelEnabled = on) } }
            .apply { isEnabled = Candidates.caseModelAvailable })
        col.addView(small(getString(R.string.ik_dict_case_model_note) + if (Candidates.caseModelAvailable) "" else " " + getString(R.string.ik_dict_case_model_unavailable)))

        val gwLabel = TextView(this).apply { text = getString(R.string.ik_dict_global_weight, fmt(s.globalWeight)) }
        col.addView(gwLabel)
        col.addView(SeekBar(this).apply {
            max = 50
            progress = (s.globalWeight * 10).toInt().coerceIn(0, 50)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    gwLabel.text = getString(R.string.ik_dict_global_weight, fmt(p / 10f))
                }
                override fun onStartTrackingTouch(sb: SeekBar?) = Unit
                override fun onStopTrackingTouch(sb: SeekBar?) { val v = (sb?.progress ?: 10) / 10f; save { it.copy(globalWeight = v) } }
            })
        })

        val buttons = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        buttons.addView(button(R.string.ik_dict_add_word) { editWord(null) })
        buttons.addView(button(R.string.ik_dict_add_rule) { editRule(null) })
        buttons.addView(button(R.string.ik_dict_export) {
            startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("application/json").putExtra(Intent.EXTRA_TITLE, "involta-keyboard-dictionary.json"), REQ_EXPORT)
        })
        buttons.addView(button(R.string.ik_dict_import) {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), REQ_IMPORT)
        })
        buttons.addView(button(R.string.ik_dict_reset) {
            AlertDialog.Builder(this).setMessage(R.string.ik_dict_reset_confirm)
                .setPositiveButton(R.string.ik_dict_delete) { _, _ -> write { repo.store.reset() } }
                .setNegativeButton(R.string.ik_dict_cancel, null).show()
        })
        col.addView(buttons)

        col.addView(header(getString(R.string.ik_dict_morph)))
        col.addView(small(getString(R.string.ik_dict_morph_note)))
        morphStatus = TextView(this).also { col.addView(it) }
        morphProgress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 1000 }
        col.addView(morphProgress)
        morphButton = Button(this).also { col.addView(it) }
        refreshMorph()
        return col
    }

    private fun refreshMorph() {
        if (morphBusy) return
        val installed = morph.isInstalled()
        morphProgress.progress = if (installed) 1000 else 0
        morphStatus.text = if (installed) getString(R.string.ik_dict_morph_ready) else MorphData.license
        morphButton.text = if (installed) getString(R.string.ik_dict_morph_delete) else
            getString(R.string.ik_dict_morph_download, (MorphData.size / 1_000_000).toInt())
        morphButton.setOnClickListener {
            if (installed) { morph.delete(); refreshMorph() } else downloadMorph()
        }
    }

    private fun downloadMorph() {
        morphBusy = true
        morphCancel = false
        morphButton.setText(R.string.ik_main_cancel_download)
        morphButton.setOnClickListener { morphCancel = true }
        Thread({
            val r = runCatching {
                morph.download({ done, total ->
                    main.post {
                        morphProgress.progress = (done * 1000 / total).toInt()
                        morphStatus.text = getString(R.string.ik_dict_morph_progress, (done / 1_000_000).toInt(), (total / 1_000_000).toInt())
                    }
                }, { morphCancel })
            }
            main.post {
                morphBusy = false
                refreshMorph()
                r.exceptionOrNull()?.let { morphStatus.text = getString(R.string.ik_dict_morph_failed, it.message) }
            }
        }, "ik-morph-download").start()
    }

    // --- list --------------------------------------------------------------------------

    private fun refresh() {
        val q = search.text?.toString()?.trim().orEmpty()
        val qn = Phonetics.norm(q)
        fun hit(vararg s: String) = qn.isEmpty() || s.any { Phonetics.norm(it).contains(qn) }
        val words = repo.store.words().filter { hit(it.canonical, it.pronunciation) }.sortedWith(compareByDescending<LexWord> { it.weight }.thenBy { it.canonical.lowercase() })
        val rules = repo.store.rules().filter { hit(it.heard, it.correct) }.sortedWith(compareByDescending<Rule> { it.weight }.thenBy { it.heard })
        val rows = ArrayList<Row>()
        if (words.isEmpty() && rules.isEmpty() && qn.isEmpty()) rows.add(Row.Note(getString(R.string.ik_dict_empty)))
        if (words.isNotEmpty()) { rows.add(Row.Header(getString(R.string.ik_dict_words))); words.forEach { rows.add(Row.W(it)) } }
        if (rules.isNotEmpty()) { rows.add(Row.Header(getString(R.string.ik_dict_rules))); rules.forEach { rows.add(Row.R(it)) } }
        adapter.rows = rows
        adapter.notifyDataSetChanged()
    }

    private inner class RowsAdapter : BaseAdapter() {
        var rows: List<Row> = emptyList()
        override fun getCount() = rows.size
        override fun getItem(position: Int) = rows[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getViewTypeCount() = 1
        override fun isEnabled(position: Int) = false

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View = when (val row = rows[position]) {
            is Row.Header -> header(row.title)
            is Row.Note -> small(row.text).apply { setPadding(dp(16), dp(8), dp(16), dp(8)) }
            is Row.W -> entry(
                row.w.canonical,
                getString(R.string.ik_dict_word_line, row.w.type.title, row.w.confirmations) + if (row.w.enabled) "" else " · " + getString(R.string.ik_dict_off),
                fmt(row.w.weight), row.w.enabled,
                onTap = { editWord(row.w) },
                onLeft = { write { repo.store.deleteWord(row.w.id) }; toast(getString(R.string.ik_dict_deleted, row.w.canonical)) },
                onRight = {
                    val w = (row.w.weight + 1f).coerceAtMost(DictionaryJson.MAX_WEIGHT)
                    write { repo.store.upsertWord(row.w.copy(weight = w)) }; toast(getString(R.string.ik_dict_weight_up, row.w.canonical, fmt(w)))
                },
            )
            is Row.R -> entry(
                "${row.r.heard} → ${row.r.correct}",
                row.r.mode.title + " · " + getString(R.string.ik_dict_rule_line, row.r.confirmations, row.r.undos) + if (row.r.enabled) "" else " · " + getString(R.string.ik_dict_off),
                fmt(row.r.weight), row.r.enabled && row.r.mode != RuleMode.OFF,
                onTap = { editRule(row.r) },
                onLeft = { write { repo.store.deleteRule(row.r.id) }; toast(getString(R.string.ik_dict_deleted, row.r.heard)) },
                onRight = {
                    val w = (row.r.weight + 1f).coerceAtMost(DictionaryJson.MAX_WEIGHT)
                    write { repo.store.upsertRule(row.r.copy(weight = w)) }; toast(getString(R.string.ik_dict_weight_up, row.r.heard, fmt(w)))
                },
            )
        }
    }

    /** A row that follows the finger horizontally: past the threshold left deletes, right raises the weight. */
    @SuppressLint("ClickableViewAccessibility")
    private fun entry(title: String, sub: String, weight: String, active: Boolean, onTap: () -> Unit, onLeft: () -> Unit, onRight: () -> Unit): View {
        val pad = dp(16)
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(pad, dp(10), pad, dp(10))
            setBackgroundColor(Color.WHITE)
            alpha = if (active) 1f else 0.5f
        }
        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(TextView(this).apply { text = title; setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f) })
        texts.addView(TextView(this).apply { text = sub; setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f); setTextColor(Color.GRAY) })
        row.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(TextView(this).apply { text = weight; setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f) })
        val slop = ViewConfiguration.get(this).scaledTouchSlop
        var x0 = 0f
        var y0 = 0f
        var dragging = false
        row.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { x0 = e.rawX; y0 = e.rawY; dragging = false; true }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - x0
                    if (!dragging && abs(dx) > slop && abs(dx) > abs(e.rawY - y0)) {
                        dragging = true
                        v.parent?.requestDisallowInterceptTouchEvent(true)
                    }
                    if (dragging) v.translationX = dx
                    true
                }
                MotionEvent.ACTION_UP -> {
                    val dx = e.rawX - x0
                    v.animate().translationX(0f).setDuration(150).start()
                    if (dragging && abs(dx) > v.width * SWIPE_FRACTION) { if (dx < 0) onLeft() else onRight() }
                    else if (!dragging && abs(e.rawY - y0) < slop) onTap()
                    true
                }
                MotionEvent.ACTION_CANCEL -> { v.animate().translationX(0f).setDuration(150).start(); true }
                else -> false
            }
        }
        return row
    }

    // --- dialogs -----------------------------------------------------------------------

    private fun editWord(w: LexWord?) {
        val form = Form()
        val canonical = form.text(R.string.ik_dict_canonical, w?.canonical.orEmpty())
        val language = form.text(R.string.ik_dict_language, w?.language ?: "ru")
        val type = form.spinner(R.string.ik_dict_type, WordType.entries.map { it.title }, (w?.type ?: WordType.OTHER).ordinal)
        val pron = form.text(R.string.ik_dict_pronunciation, w?.pronunciation.orEmpty())
        val weight = form.number(R.string.ik_dict_entry_weight, w?.weight ?: 1f)
        val enabled = form.check(R.string.ik_dict_entry_enabled, w?.enabled ?: true)
        val b = AlertDialog.Builder(this).setTitle(if (w == null) R.string.ik_dict_add_word else R.string.ik_dict_title).setView(form.view)
            .setPositiveButton(R.string.ik_dict_save) { _, _ ->
                val c = canonical.text.toString().trim()
                if (c.isEmpty()) return@setPositiveButton
                val v = (w ?: LexWord(canonical = c)).copy(
                    canonical = c, language = language.text.toString().trim().ifEmpty { "ru" }, type = WordType.entries[type.selectedItemPosition],
                    pronunciation = pron.text.toString().trim(), weight = parseWeight(weight.text.toString(), w?.weight ?: 1f), enabled = enabled.isChecked,
                )
                write { repo.store.upsertWord(v) }
            }
            .setNegativeButton(R.string.ik_dict_cancel, null)
        if (w != null) b.setNeutralButton(R.string.ik_dict_delete) { _, _ -> write { repo.store.deleteWord(w.id) } }
        b.show()
    }

    private fun editRule(r: Rule?) {
        val form = Form()
        val heard = form.text(R.string.ik_dict_heard, r?.heard.orEmpty())
        val correct = form.text(R.string.ik_dict_correct, r?.correct.orEmpty())
        val mode = form.spinner(R.string.ik_dict_mode, RuleMode.entries.map { it.title }, (r?.mode ?: RuleMode.HINT).ordinal)
        val ctx = form.text(R.string.ik_dict_contexts, r?.contexts.orEmpty().joinToString(", "))
        val neg = form.text(R.string.ik_dict_negatives, r?.negatives.orEmpty().joinToString(", "))
        val weight = form.number(R.string.ik_dict_entry_weight, r?.weight ?: 1f)
        val enabled = form.check(R.string.ik_dict_entry_enabled, r?.enabled ?: true)
        val b = AlertDialog.Builder(this).setTitle(if (r == null) R.string.ik_dict_add_rule else R.string.ik_dict_rules).setView(form.view)
            .setPositiveButton(R.string.ik_dict_save) { _, _ ->
                val h = heard.text.toString().trim()
                val c = correct.text.toString().trim()
                if (h.isEmpty() || c.isEmpty()) return@setPositiveButton
                fun list(e: EditText) = e.text.toString().split(',').map { it.trim() }.filter { it.isNotEmpty() }
                val v = (r ?: Rule(heard = h, correct = c)).copy(
                    heard = h, correct = c, mode = RuleMode.entries[mode.selectedItemPosition], contexts = list(ctx), negatives = list(neg),
                    weight = parseWeight(weight.text.toString(), r?.weight ?: 1f), enabled = enabled.isChecked,
                )
                write { repo.store.upsertRule(v) }
            }
            .setNegativeButton(R.string.ik_dict_cancel, null)
        if (r != null) b.setNeutralButton(R.string.ik_dict_delete) { _, _ -> write { repo.store.deleteRule(r.id) } }
        b.show()
    }

    private inner class Form {
        val view = LinearLayout(this@DictionaryActivity).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(8), dp(20), 0) }

        fun text(label: Int, value: String) = EditText(this@DictionaryActivity).apply {
            hint = getString(label); setText(value); inputType = InputType.TYPE_CLASS_TEXT
        }.also { view.addView(caption(label)); view.addView(it) }

        fun number(label: Int, value: Float) = EditText(this@DictionaryActivity).apply {
            setText(fmt(value)); inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
        }.also { view.addView(caption(label)); view.addView(it) }

        fun check(label: Int, value: Boolean) = CheckBox(this@DictionaryActivity).apply { setText(label); isChecked = value }.also { view.addView(it) }

        fun spinner(label: Int, items: List<String>, selected: Int) = Spinner(this@DictionaryActivity).apply {
            adapter = ArrayAdapter(this@DictionaryActivity, android.R.layout.simple_spinner_dropdown_item, items)
            setSelection(selected)
        }.also { view.addView(caption(label)); view.addView(it) }

        private fun caption(label: Int) = TextView(this@DictionaryActivity).apply { setText(label); setTextColor(Color.GRAY) }
    }

    // --- import / export ---------------------------------------------------------------

    @Deprecated("Activity result API without AndroidX")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data ?: return
        if (resultCode != RESULT_OK) return
        when (requestCode) {
            REQ_EXPORT -> io.execute {
                val r = runCatching { contentResolver.openOutputStream(uri, "wt")!!.use { it.write(repo.export().toByteArray()) } }
                main.post { toast(r.exceptionOrNull()?.message ?: getString(R.string.ik_dict_exported)) }
            }
            REQ_IMPORT -> io.execute {
                val r = runCatching {
                    val text = contentResolver.openInputStream(uri)!!.use { it.readBytes() }.toString(Charsets.UTF_8)
                    repo.import(text)
                }
                main.post {
                    r.onSuccess { (w, rr) -> toast(getString(R.string.ik_dict_imported, w, rr)) }
                        .onFailure { toast(getString(R.string.ik_dict_import_failed, it.message)) }
                    refresh()
                }
            }
        }
    }

    // --- helpers -----------------------------------------------------------------------

    private fun save(f: (DictionarySettings) -> DictionarySettings) =
        write { repo.store.saveSettings(f(repo.store.settings())) }

    /** Database writes off the UI thread, then a list refresh. */
    private fun write(block: () -> Unit) = io.execute { runCatching(block); main.post { refresh() } }

    private fun parseWeight(s: String, fallback: Float) = s.replace(',', '.').toFloatOrNull()?.coerceIn(0f, DictionaryJson.MAX_WEIGHT) ?: fallback

    private fun fmt(v: Float) = if (v == v.toInt().toFloat()) v.toInt().toString() else "%.1f".format(v)

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    private fun header(title: String) = TextView(this).apply {
        text = title
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        setTypeface(typeface, Typeface.BOLD)
        setTextColor(Color.DKGRAY)
        setPadding(dp(16), dp(20), dp(16), dp(6))
    }

    private fun small(text: String) = TextView(this).apply {
        this.text = text
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        setTextColor(Color.GRAY)
        setPadding(0, dp(2), 0, dp(6))
    }

    @Suppress("DEPRECATION")
    private fun switch(label: Int, value: Boolean, onChange: (Boolean) -> Unit) = Switch(this).apply {
        setText(label)
        isChecked = value
        setPadding(0, dp(8), 0, dp(8))
        setOnCheckedChangeListener { _, on -> onChange(on) }
    }

    private fun button(res: Int, onClick: () -> Unit) = Button(this).apply { setText(res); setOnClickListener { onClick() } }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    companion object {
        private const val REQ_EXPORT = 41
        private const val REQ_IMPORT = 42
        private const val SWIPE_FRACTION = 0.35f
    }
}

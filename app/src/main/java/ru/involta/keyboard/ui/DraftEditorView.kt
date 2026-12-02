package ru.involta.keyboard.ui

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.text.InputType
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.util.TypedValue
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.Space
import android.widget.TextView
import ru.involta.keyboard.editor.EditorLook
import ru.involta.keyboard.editor.GestureConfig
import rkr.simplekeyboard.inputmethod.R

/**
 * Full-screen draft editor (ТЗ p.3, p.6, 03A). Two states over one draft:
 * recording (top row: level, timer, «Стоп»; black stable text + grey tail) and editing.
 * Editing type and chrome follow [look] (Q12): 03A = serif 26, bottom bar «← Отменить» /
 * «Далее →»; p.6 = sans-serif 24, only «Далее →» at the top right. Gesture feedback is
 * drawn by [overlay] over the text.
 */
class DraftEditorView(context: Context) : LinearLayout(context) {

    interface Actions {
        fun onStop()
        fun onCancel()
        fun onNext()
        fun onCopy()
    }

    var actions: Actions? = null

    val draft = DraftEditText(context)
    val overlay = DraftOverlay(context)
    private val draftFrame = FrameLayout(context)
    private val undoChip = TextView(context)
    private val level = LevelView(context)
    private val timer = TextView(context)
    private val recordingBar = LinearLayout(context)
    private val topBar = LinearLayout(context)
    private val banner = TextView(context)
    private val bottomBar = LinearLayout(context)
    private val next = TextView(context)
    private val nextTop = TextView(context)
    private val copy = TextView(context)
    private val cancel = TextView(context)
    private val hideUndoTask = Runnable { undoChip.visibility = GONE }

    private var insetLeft = 0
    private var insetTop = 0
    private var insetRight = 0
    private var insetBottom = 0
    var bottomInsetEnabled = true
        set(value) {
            field = value
            applyPadding()
        }

    private val ink = Color.rgb(0x11, 0x11, 0x11)
    private val tail = Color.rgb(0x9A, 0xA0, 0xA6)
    private val blue = Color.rgb(0x15, 0x65, 0xC0)
    private var editing = false

    var look = EditorLook.MOCKUP_03A
        set(value) {
            field = value
            applyLook()
        }

    init {
        orientation = VERTICAL
        setBackgroundColor(Color.WHITE)

        recordingBar.apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(8))
            addView(level, LayoutParams(dp(56), dp(28)))
            addView(timer.apply {
                setTextColor(ink)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
                typeface = Typeface.MONOSPACE
                text = "00:00"
                setPadding(dp(12), 0, 0, 0)
            })
            addView(Space(context), LayoutParams(0, 1, 1f))
            addView(pill(context.getString(R.string.ik_stop), Color.WHITE, ink).apply {
                setOnClickListener { actions?.onStop() }
            })
        }
        addView(recordingBar, LayoutParams(LayoutParams.MATCH_PARENT, dp(56)))

        topBar.apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), 0, dp(8), 0)
            addView(Space(context), LayoutParams(0, 1, 1f))
            addView(nextTop.apply { barButton(this, R.string.ik_next, blue, true) { actions?.onNext() } })
        }
        addView(topBar, LayoutParams(LayoutParams.MATCH_PARENT, dp(56)))

        banner.apply {
            setTextColor(ink)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setBackgroundColor(Color.rgb(0xFF, 0xF1, 0xD6))
            setPadding(dp(20), dp(12), dp(20), dp(12))
            visibility = GONE
        }
        addView(banner, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        draft.apply {
            background = null
            setTextColor(ink)
            gravity = Gravity.TOP or Gravity.START
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or
                // No system spell checker: it would receive the draft text.
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setHorizontallyScrolling(false)
            isVerticalScrollBarEnabled = true
            setPadding(dp(20), dp(12), dp(20), dp(12))
            highlightColor = Color.argb(0x55, 0x42, 0x85, 0xF4)
            // Long press would start the platform's selection; sloppy selection replaces it.
            isLongClickable = false
        }
        val match = FrameLayout.LayoutParams.MATCH_PARENT
        draftFrame.addView(draft, FrameLayout.LayoutParams(match, match))
        draftFrame.addView(overlay, FrameLayout.LayoutParams(match, match))
        undoChip.apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.MIDDLE
            background = GradientDrawable().apply {
                cornerRadius = dp(22).toFloat()
                setColor(Color.argb(0xEE, 0x20, 0x21, 0x24))
            }
            setPadding(dp(20), dp(12), dp(20), dp(12))
            elevation = dp(4).toFloat()
            isClickable = true
            visibility = GONE
        }
        draftFrame.addView(undoChip, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL,
        ).apply { setMargins(dp(16), 0, dp(16), dp(12)) })
        addView(draftFrame, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))

        bottomBar.apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply {
                cornerRadius = dp(18).toFloat()
                setColor(Color.rgb(0xE3, 0xEE, 0xFA))
            }
            setPadding(dp(4), dp(4), dp(4), dp(4))
            addView(cancel.apply { barButton(this, R.string.ik_cancel, ink, false) { actions?.onCancel() } })
            addView(copy.apply { barButton(this, R.string.ik_copy, ink, false) { actions?.onCopy() }; visibility = GONE })
            addView(Space(context), LayoutParams(0, 1, 1f))
            addView(next.apply { barButton(this, R.string.ik_next, blue, true) { actions?.onNext() } })
        }
        addView(bottomBar, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            setMargins(dp(12), dp(6), dp(12), dp(10))
        })

        applyLook()
        showRecording()
    }

    private fun applyLook() {
        val serif = look == EditorLook.MOCKUP_03A
        val size = if (serif) 26f else 24f
        draft.setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
        draft.typeface = when {
            !serif -> Typeface.SANS_SERIF
            Build.VERSION.SDK_INT >= 28 -> Typeface.create(Typeface.SERIF, 500, false)
            else -> Typeface.SERIF
        }
        // 03A: 26 px type on a 32 px step; p.6: 24 sp at 1.4.
        val lineSp = if (serif) 32f else 33.6f
        if (Build.VERSION.SDK_INT >= 28) {
            draft.lineHeight = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, lineSp, resources.displayMetrics).toInt()
        } else {
            draft.setLineSpacing(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, lineSp - size * 1.17f, resources.displayMetrics), 1f)
        }
        overlay.look = look
        if (editing) applyEditingChrome()
    }

    private fun applyEditingChrome() {
        val bottom = look == EditorLook.MOCKUP_03A || banner.visibility == VISIBLE
        bottomBar.visibility = if (bottom) VISIBLE else GONE
        topBar.visibility = if (bottom) GONE else VISIBLE
    }

    /** Transient undo affordance after an applied gesture (ТЗ p.10: every gesture can be undone). */
    fun showUndo(label: CharSequence, onUndo: () -> Unit) {
        undoChip.text = label
        undoChip.setOnClickListener { onUndo() }
        undoChip.visibility = VISIBLE
        removeCallbacks(hideUndoTask)
        postDelayed(hideUndoTask, GestureConfig.UNDO_CHIP_MS)
    }

    fun hideUndo() {
        removeCallbacks(hideUndoTask)
        undoChip.visibility = GONE
    }

    /** System bar and cutout insets of the IME window; the white page itself stays edge to edge. */
    fun setSystemInsets(left: Int, top: Int, right: Int, bottom: Int) {
        insetLeft = left
        insetTop = top
        insetRight = right
        insetBottom = bottom
        applyPadding()
    }

    private fun applyPadding() =
        setPadding(insetLeft, insetTop, insetRight, if (bottomInsetEnabled) insetBottom else 0)

    fun showRecording() {
        editing = false
        recordingBar.visibility = VISIBLE
        topBar.visibility = GONE
        bottomBar.visibility = GONE
        banner.visibility = GONE
        hideUndo()
        overlay.clear()
        draft.isCursorVisible = false
        draft.active = false
        level.clear()
    }

    fun showEditing() {
        editing = true
        recordingBar.visibility = GONE
        banner.visibility = GONE
        applyEditingChrome()
        next.visibility = VISIBLE
        next.isEnabled = true
        copy.visibility = GONE
        draft.active = true
        draft.isCursorVisible = true
    }

    fun showRecovery(message: CharSequence) {
        editing = true
        recordingBar.visibility = GONE
        banner.text = message
        banner.visibility = VISIBLE
        applyEditingChrome()
        hideUndo()
        overlay.clear()
        next.visibility = GONE
        copy.visibility = VISIBLE
        draft.active = true
        draft.isCursorVisible = true
    }

    fun setNextEnabled(enabled: Boolean) {
        for (b in listOf(next, nextTop)) {
            b.isEnabled = enabled
            b.alpha = if (enabled) 1f else 0.4f
        }
    }

    fun setTimer(ms: Long) {
        val s = ms / 1000
        timer.text = "%02d:%02d".format(s / 60, s % 60)
    }

    fun pushLevel(rms: Float) = level.push(rms)

    /** Live text while recording; autoscrolls only when the reader is already at the end. */
    fun setLive(stable: String, partial: String) {
        val atEnd = !draft.canScrollVertically(1)
        val sb = SpannableStringBuilder(stable)
        if (partial.isNotEmpty()) {
            if (sb.isNotEmpty()) sb.append(' ')
            val from = sb.length
            sb.append(partial)
            sb.setSpan(ForegroundColorSpan(tail), from, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        draft.setText(sb)
        if (atEnd) draft.post { scrollToEnd() }
    }

    fun setPlain(text: String, cursor: Int = text.length) {
        draft.setText(text)
        draft.setSelection(cursor.coerceIn(0, text.length))
    }

    fun plainText(): String = draft.text.toString()

    fun clear() {
        hideUndo()
        overlay.clear()
        draft.setText("")
        timer.text = "00:00"
        level.clear()
    }

    private fun scrollToEnd() {
        val layout = draft.layout ?: return
        val visible = draft.height - draft.totalPaddingTop - draft.totalPaddingBottom
        draft.scrollTo(0, (layout.height - visible).coerceAtLeast(0))
    }

    private fun barButton(v: TextView, text: Int, color: Int, bold: Boolean, onClick: () -> Unit) {
        v.setText(text)
        v.setTextColor(color)
        v.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
        if (bold) v.setTypeface(v.typeface, Typeface.BOLD)
        v.setPadding(dp(16), dp(12), dp(16), dp(12))
        v.isClickable = true
        v.setOnClickListener { onClick() }
    }

    private fun pill(text: String, fg: Int, bg: Int) = TextView(context).apply {
        this.text = text
        setTextColor(fg)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        setPadding(dp(20), dp(8), dp(20), dp(8))
        background = GradientDrawable().apply {
            cornerRadius = dp(20).toFloat()
            setColor(bg)
        }
        isClickable = true
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
}

package ru.involta.keyboard.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Build
import android.os.SystemClock
import android.text.TextPaint
import android.text.TextUtils
import android.util.TypedValue
import android.view.View
import ru.involta.keyboard.editor.DrumModel
import ru.involta.keyboard.editor.DrumRow
import ru.involta.keyboard.editor.EditorLook
import ru.involta.keyboard.editor.GestureConfig

/**
 * Draws gesture feedback over the draft: the touched word or range, the drum (ТЗ p.7, 03A)
 * and the delete preview. Drawn on a canvas, not built from views, so the drum is on screen
 * in the frame after activation. Never takes touches.
 */
class DraftOverlay(context: Context) : View(context) {
    var look = EditorLook.MOCKUP_03A
        set(value) {
            field = value
            rowPaint.typeface = if (value == EditorLook.MOCKUP_03A) serif() else Typeface.SANS_SERIF
            rowPaint.textSize = sp(if (value == EditorLook.MOCKUP_03A) 24f else 22f)
            invalidate()
        }

    /** Called once on the first frame that shows a newly opened drum, with uptime ms. */
    var onDrumDrawn: ((Long) -> Unit)? = null

    private var spanRects: List<RectF> = emptyList()
    private var spanColor = 0

    private var drum: DrumModel? = null
    private var drumIndex = 0
    private val panel = RectF()
    private var drumPending = false

    private var deleteAt: Float? = null
    private var deleteArmed = false

    private val step = dp(GestureConfig.DRUM_STEP_DP)
    private val ink = Color.rgb(0x11, 0x11, 0x11)
    private val red = Color.rgb(0xD9, 0x30, 0x25)
    private val blue = Color.rgb(0x15, 0x65, 0xC0)

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val rowPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = serif()
        textSize = sp(24f)
    }
    private val markPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = sp(16f)
        typeface = Typeface.DEFAULT_BOLD
    }

    init {
        isClickable = false
        isFocusable = false
    }

    fun clear() {
        spanRects = emptyList()
        drum = null
        deleteAt = null
        drumPending = false
        invalidate()
    }

    /** Light highlight of the touched word or range (drum open). */
    fun highlight(rects: List<RectF>) {
        spanRects = rects
        spanColor = Color.argb(0x33, 0x42, 0x85, 0xF4)
        invalidate()
    }

    /**
     * Opens the drum next to [anchor] (the span's first line). The viewport is fixed for the
     * whole gesture; it moves as a whole to stay on screen.
     */
    fun showDrum(model: DrumModel, index: Int, anchor: RectF) {
        drum = model
        drumIndex = index
        deleteAt = null
        val padH = dp(18f)
        val textW = model.rows.maxOf { rowPaint.measureText(it.text) }
        val margin = dp(8f)
        val w = (textW + 2 * padH).coerceIn(dp(170f), (width - 2 * margin).coerceAtLeast(dp(170f)))
        val h = step * GestureConfig.DRUM_VISIBLE_ROWS
        var left = anchor.left - padH
        left = left.coerceIn(margin, (width - margin - w).coerceAtLeast(margin))
        var top = when (look) {
            // 03A: the panel lies over the word, its centre row on the word's line.
            EditorLook.MOCKUP_03A -> anchor.centerY() - h / 2
            // p.7: the word stays visible, the drum opens right below it.
            EditorLook.CONTRACT_P10 -> anchor.bottom + dp(4f)
        }
        top = top.coerceIn(margin, (height - margin - h).coerceAtLeast(margin))
        panel.set(left, top, left + w, top + h)
        drumPending = true
        invalidate()
    }

    fun setDrumIndex(index: Int) {
        if (index == drumIndex) return
        drumIndex = index
        invalidate()
    }

    /** Delete preview: the span in red and the «Удалить» marker following the finger. */
    fun showDelete(rects: List<RectF>, fingerY: Float, armed: Boolean) {
        spanRects = rects
        spanColor = Color.argb(if (armed) 0x55 else 0x26, 0xD9, 0x30, 0x25)
        deleteAt = fingerY
        deleteArmed = armed
        drum = null
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        if (spanRects.isNotEmpty()) {
            fill.color = spanColor
            fill.setShadowLayer(0f, 0f, 0f, 0)
            for (r in spanRects) canvas.drawRoundRect(r, dp(4f), dp(4f), fill)
        }
        deleteAt?.let { drawDelete(canvas, it) }
        drum?.let { drawDrum(canvas, it) }
    }

    private fun drawDelete(canvas: Canvas, fingerY: Float) {
        val first = spanRects.firstOrNull() ?: return
        val last = spanRects.last()
        // Strike through the span when armed: this is what goes.
        if (deleteArmed) {
            stroke.color = red
            stroke.strokeWidth = dp(2f)
            for (r in spanRects) canvas.drawLine(r.left, r.centerY(), r.right, r.centerY(), stroke)
        }
        val label = DrumModel.DELETE_03A
        val tw = markPaint.measureText(label)
        val pw = tw + dp(28f)
        val ph = dp(34f)
        val cx = ((first.left + first.right) / 2).coerceIn(pw / 2 + dp(8f), width - pw / 2 - dp(8f))
        val top = maxOf(last.bottom + dp(10f), fingerY - ph / 2).coerceAtMost(height - ph - dp(4f))
        stroke.color = red
        stroke.strokeWidth = dp(2f)
        canvas.drawLine(cx, last.bottom, cx, top, stroke)
        val pill = RectF(cx - pw / 2, top, cx + pw / 2, top + ph)
        if (deleteArmed) {
            fill.color = red
            canvas.drawRoundRect(pill, ph / 2, ph / 2, fill)
            markPaint.color = Color.WHITE
        } else {
            fill.color = Color.WHITE
            canvas.drawRoundRect(pill, ph / 2, ph / 2, fill)
            canvas.drawRoundRect(pill, ph / 2, ph / 2, stroke)
            markPaint.color = red
        }
        canvas.drawText(label, pill.centerX() - tw / 2, pill.centerY() - (markPaint.ascent() + markPaint.descent()) / 2, markPaint)
    }

    private fun drawDrum(canvas: Canvas, model: DrumModel) {
        val radius = dp(14f)
        val matte = look == EditorLook.MOCKUP_03A
        // Panel: matte translucent white (03A) or plain white with a hairline (p.7).
        fill.color = if (matte) Color.argb(0xEB, 0xF7, 0xF8, 0xFA) else Color.WHITE
        fill.setShadowLayer(dp(14f), 0f, dp(4f), Color.argb(0x40, 0, 0, 0))
        canvas.drawRoundRect(panel, radius, radius, fill)
        fill.setShadowLayer(0f, 0f, 0f, 0)
        stroke.color = Color.argb(0x22, 0, 0, 0)
        stroke.strokeWidth = dp(1f)
        canvas.drawRoundRect(panel, radius, radius, stroke)

        val centre = panel.centerY()
        val centreRow = RectF(panel.left + dp(6f), centre - step / 2, panel.right - dp(6f), centre + step / 2)
        if (matte) {
            fill.color = Color.argb(0x1F, 0x15, 0x65, 0xC0)
            canvas.drawRoundRect(centreRow, dp(10f), dp(10f), fill)
        }
        canvas.save()
        canvas.clipRect(panel)
        val padH = dp(18f)
        val maxW = panel.width() - 2 * padH
        for ((i, row) in model.rows.withIndex()) {
            val cy = centre + (i - drumIndex) * step
            if (cy < panel.top - step || cy > panel.bottom + step) continue
            val active = i == drumIndex
            val text = TextUtils.ellipsize(row.text, rowPaint, maxW, TextUtils.TruncateAt.END).toString()
            if (row.kind == DrumRow.Kind.MANUAL && !matte) {
                fill.color = ink
                canvas.drawRect(panel.left, cy - step / 2, panel.right, cy + step / 2, fill)
            }
            rowPaint.color = when (row.kind) {
                DrumRow.Kind.DELETE -> red
                DrumRow.Kind.MANUAL -> if (matte) blue else Color.WHITE
                DrumRow.Kind.CANDIDATE -> if (active) ink else Color.argb(0x8C, 0x11, 0x11, 0x11)
            }
            rowPaint.isFakeBoldText = active && !matte
            canvas.drawText(text, panel.left + padH, cy - (rowPaint.ascent() + rowPaint.descent()) / 2, rowPaint)
        }
        canvas.restore()
        if (!matte) {
            // p.7: the active row is framed by two lines.
            stroke.color = ink
            stroke.strokeWidth = dp(1.5f)
            canvas.drawLine(panel.left, centreRow.top, panel.right, centreRow.top, stroke)
            canvas.drawLine(panel.left, centreRow.bottom, panel.right, centreRow.bottom, stroke)
        }
        if (drumPending) {
            drumPending = false
            onDrumDrawn?.invoke(SystemClock.uptimeMillis())
        }
    }

    private fun serif(): Typeface =
        if (Build.VERSION.SDK_INT >= 28) Typeface.create(Typeface.SERIF, 500, false) else Typeface.SERIF

    private fun dp(v: Float) = v * resources.displayMetrics.density
    private fun sp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, resources.displayMetrics)
}

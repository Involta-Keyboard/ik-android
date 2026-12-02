package ru.involta.keyboard.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.View
import kotlin.math.log10
import kotlin.math.max

/** Recording level as a short moving wave of bars. */
class LevelView(context: Context) : View(context) {
    private val levels = FloatArray(16)
    private var head = 0
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF1A1A1A.toInt()
        strokeCap = Paint.Cap.ROUND
    }

    fun push(rms: Float) {
        // Map roughly -60..0 dBFS to 0..1.
        val db = 20 * log10(max(rms, 1e-6f))
        levels[head] = ((db + 60f) / 60f).coerceIn(0.05f, 1f)
        head = (head + 1) % levels.size
        invalidate()
    }

    fun clear() {
        levels.fill(0f)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val n = levels.size
        val slot = width.toFloat() / n
        paint.strokeWidth = slot * 0.55f
        val mid = height / 2f
        for (i in 0 until n) {
            val v = levels[(head + i) % n]
            val h = max(v * height * 0.9f, paint.strokeWidth)
            val x = slot * (i + 0.5f)
            canvas.drawLine(x, mid - h / 2, x, mid + h / 2, paint)
        }
    }
}

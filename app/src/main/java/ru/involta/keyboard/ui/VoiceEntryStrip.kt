package ru.involta.keyboard.ui

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import rkr.simplekeyboard.inputmethod.R
import kotlin.math.abs

/**
 * Compact strip above the digits row (ТЗ p.5, open placement). In the normal keyboard it
 * is the one-tap dictation entry; inside the draft editor it is the keyboard's grip:
 * tap or swipe down hides only the keyboard. Its place is input_view.xml, nothing else.
 */
class VoiceEntryStrip(context: Context, attrs: AttributeSet?) : FrameLayout(context, attrs) {
    enum class Mode { ENTRY, GRIP }

    interface Listener {
        fun onDictate()
        fun onGripDown()
    }

    var listener: Listener? = null
    var mode = Mode.ENTRY
        set(value) {
            field = value
            entry.visibility = if (value == Mode.ENTRY) VISIBLE else GONE
            grip.visibility = if (value == Mode.GRIP) VISIBLE else GONE
        }

    private val label = TextView(context)
    private val mic = ImageView(context)
    private val entry = LinearLayout(context)
    private val grip = View(context)
    private var downY = 0f

    init {
        entry.apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL or Gravity.END
            setPadding(dp(16), 0, dp(12), 0)
            addView(label.apply {
                setText(R.string.ik_dictate)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setPadding(0, 0, dp(8), 0)
            })
            addView(mic.apply { setImageResource(R.drawable.ic_ik_mic) }, LinearLayout.LayoutParams(dp(24), dp(24)))
            contentDescription = context.getString(R.string.ik_dictate)
            isClickable = true
            setOnClickListener { listener?.onDictate() }
        }
        addView(entry, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        grip.background = GradientDrawable().apply {
            cornerRadius = dp(3).toFloat()
            setColor(Color.GRAY)
        }
        addView(grip, LayoutParams(dp(40), dp(5), Gravity.CENTER))
        mode = Mode.ENTRY
    }

    fun setColors(background: Int, foreground: Int) {
        setBackgroundColor(background)
        label.setTextColor(foreground)
        mic.setColorFilter(foreground)
        (grip.background as GradientDrawable).setColor(foreground and 0x80FFFFFF.toInt())
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (mode != Mode.GRIP) return super.onTouchEvent(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> downY = e.y
            MotionEvent.ACTION_UP -> if (e.y - downY > -dp(4) || abs(e.y - downY) < dp(8)) listener?.onGripDown()
        }
        return true
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
}

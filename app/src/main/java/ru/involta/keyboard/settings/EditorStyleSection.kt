package ru.involta.keyboard.settings

import android.content.Context
import android.graphics.Typeface
import android.util.TypedValue
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import ru.involta.keyboard.editor.DrumStyle
import ru.involta.keyboard.editor.EditorLook
import ru.involta.keyboard.editor.EditorPrefs

/**
 * Prototype switch for the open spec conflict Q12 (private docs, ask the owner): drum rows and the
 * editor's look, each p.10 or 03A. Applies from the next dictation.
 */
object EditorStyleSection {
    fun addTo(col: LinearLayout, context: Context) {
        val d = context.resources.displayMetrics.density
        col.addView(TextView(context).apply {
            text = "Редактор (прототип, Q12)"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            setTypeface(typeface, Typeface.BOLD)
            setPadding(0, (20 * d).toInt(), 0, (6 * d).toInt())
        })
        val drum = Button(context)
        val look = Button(context)
        fun refresh() {
            drum.text = when (EditorPrefs.drumStyle(context)) {
                DrumStyle.CONTRACT_P10 -> "Барабан: p.10 — «Ввести вручную», удаление жестом вниз"
                DrumStyle.MOCKUP_03A -> "Барабан: 03A — «Удалить» … «Заменить»"
            }
            look.text = when (EditorPrefs.look(context)) {
                EditorLook.MOCKUP_03A -> "Вид: 03A — засечки, матовый барабан, «Отменить / Далее» внизу"
                EditorLook.CONTRACT_P10 -> "Вид: p.6 — без засечек, только «Далее →» вверху"
            }
        }
        drum.setOnClickListener {
            val next = if (EditorPrefs.drumStyle(context) == DrumStyle.CONTRACT_P10) DrumStyle.MOCKUP_03A else DrumStyle.CONTRACT_P10
            EditorPrefs.setDrumStyle(context, next)
            refresh()
        }
        look.setOnClickListener {
            val next = if (EditorPrefs.look(context) == EditorLook.MOCKUP_03A) EditorLook.CONTRACT_P10 else EditorLook.MOCKUP_03A
            EditorPrefs.setLook(context, next)
            refresh()
        }
        drum.isAllCaps = false
        look.isAllCaps = false
        refresh()
        col.addView(drum)
        col.addView(look)
    }
}

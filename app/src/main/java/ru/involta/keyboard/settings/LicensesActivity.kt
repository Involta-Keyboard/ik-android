package ru.involta.keyboard.settings

import android.app.Activity
import android.graphics.Typeface
import android.os.Bundle
import android.util.TypedValue
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import rkr.simplekeyboard.inputmethod.R

/** Third-party components shipped in the APK or downloaded by it, with their licence texts. */
class LicensesActivity : Activity() {

    private data class Entry(val name: String, val what: String, val license: String, val asset: String)

    private val entries = listOf(
        Entry("Simple Keyboard (rkkr/simple-keyboard)", "Основа клавиатуры, форк", "Apache-2.0", "simple-keyboard-LICENSE.txt"),
        Entry("sherpa-onnx 2.0.3 (k2-fsa)", "Движок распознавания речи (AAR)", "Apache-2.0", "sherpa-onnx-LICENSE.txt"),
        Entry("ONNX Runtime 1.28.x (Microsoft)", "Рантайм нейросетей внутри sherpa-onnx", "MIT", "onnxruntime-LICENSE.txt"),
        Entry("ONNX Runtime — Third Party Notices", "Уведомления о сторонних компонентах ONNX Runtime", "разные", "onnxruntime-ThirdPartyNotices.txt"),
        Entry("GigaAM v4 (salute-developers)", "Модель речи, скачивается в настройках; словарь токенов bpe.vocab для подсказок", "MIT", "gigaam-v4-LICENSE.txt"),
        Entry("OpenCorpora (через pymorphy3-dicts-ru)", "Формы русских слов, скачиваются в словаре по желанию", "CC BY-SA 3.0", "opencorpora-NOTICE.txt"),
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = getString(R.string.ik_licenses_title)
        val pad = (16 * resources.displayMetrics.density).toInt()
        val list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }
        for (e in entries) {
            list.addView(TextView(this).apply {
                text = "${e.name}\n${e.what} · ${e.license}"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                setPadding(0, pad, 0, pad / 2)
                setTypeface(typeface, Typeface.BOLD)
            })
            val full = assets.open("licenses/${e.asset}").bufferedReader().use { it.readText() }
            val body = TextView(this).apply {
                // Long notices open in full on tap; the complete files ship in the APK assets.
                text = if (full.length > PREVIEW) full.take(PREVIEW) + "\n… (нажмите, чтобы показать полностью)" else full
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                typeface = Typeface.MONOSPACE
                if (full.length > PREVIEW) setOnClickListener { text = full; setOnClickListener(null) }
            }
            list.addView(body)
        }
        setContentView(ScrollView(this).apply { addView(list) })
    }

    companion object {
        private const val PREVIEW = 3000
    }
}

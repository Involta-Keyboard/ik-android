package ru.involta.keyboard.ui

import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.ExtractedText
import android.view.inputmethod.ExtractedTextRequest
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputConnectionWrapper
import android.view.inputmethod.SurroundingText
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit

/**
 * The keyboard's input connection while a draft session is open. Wraps the draft
 * EditText's own connection so all of the keyboard's typing logic edits the draft, and
 * never the app's field.
 *
 * - Reads may come from the keyboard's cache thread; they are run on the main thread.
 * - Editor actions (Send, Go, Next…) never leave the draft: Enter inserts a line break,
 *   unless [onEnter] takes it (manual replacement: Enter confirms, ТЗ p.7).
 */
class DraftInputConnection(private val view: DraftEditText, target: InputConnection) :
    InputConnectionWrapper(target, true) {

    private val main = Handler(Looper.getMainLooper())

    /** Returns true when Enter was taken by the editor instead of inserting a line break. */
    var onEnter: (() -> Boolean)? = null

    private fun enter(): Boolean = onMain { onEnter?.invoke() } == true

    override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean {
        if (text != null && text.length == 1 && text[0] == '\n' && enter()) return true
        return super.commitText(text, newCursorPosition)
    }

    private fun <T> onMain(block: () -> T): T? {
        if (Looper.myLooper() == Looper.getMainLooper()) return block()
        val task = FutureTask(block)
        main.post(task)
        return runCatching { task.get(500, TimeUnit.MILLISECONDS) }.getOrNull()
    }

    override fun getTextBeforeCursor(n: Int, flags: Int): CharSequence? = onMain { super.getTextBeforeCursor(n, flags) }
    override fun getTextAfterCursor(n: Int, flags: Int): CharSequence? = onMain { super.getTextAfterCursor(n, flags) }
    override fun getSelectedText(flags: Int): CharSequence? = onMain { super.getSelectedText(flags) }
    override fun getCursorCapsMode(reqModes: Int): Int = onMain { super.getCursorCapsMode(reqModes) } ?: 0
    override fun getExtractedText(request: ExtractedTextRequest?, flags: Int): ExtractedText? =
        onMain { super.getExtractedText(request, flags) }
    override fun getSurroundingText(beforeLength: Int, afterLength: Int, flags: Int): SurroundingText? =
        onMain { super.getSurroundingText(beforeLength, afterLength, flags) }

    override fun performEditorAction(editorAction: Int): Boolean {
        when (editorAction) {
            EditorInfo.IME_ACTION_NEXT, EditorInfo.IME_ACTION_PREVIOUS -> Unit
            else -> commitText("\n", 1)
        }
        // commitText routes a lone line break through [onEnter].
        return true
    }

    override fun sendKeyEvent(event: KeyEvent): Boolean {
        if (event.action != KeyEvent.ACTION_DOWN) return true
        val text = view.text
        val start = view.selectionStart.coerceAtLeast(0)
        val end = view.selectionEnd.coerceAtLeast(0)
        when (event.keyCode) {
            KeyEvent.KEYCODE_DEL -> if (start != end) commitText("", 1) else if (start > 0) {
                deleteSurroundingText(Character.charCount(Character.codePointBefore(text, start)), 0)
            }
            KeyEvent.KEYCODE_FORWARD_DEL -> if (start != end) commitText("", 1) else if (end < text.length) {
                deleteSurroundingText(0, Character.charCount(Character.codePointAt(text, end)))
            }
            KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> commitText("\n", 1)
            KeyEvent.KEYCODE_DPAD_LEFT -> setSelection((start - 1).coerceAtLeast(0), (start - 1).coerceAtLeast(0))
            KeyEvent.KEYCODE_DPAD_RIGHT -> setSelection((end + 1).coerceAtMost(text.length), (end + 1).coerceAtMost(text.length))
            else -> {
                val ch = event.unicodeChar
                if (ch != 0) commitText(String(Character.toChars(ch)), 1)
            }
        }
        return true
    }
}

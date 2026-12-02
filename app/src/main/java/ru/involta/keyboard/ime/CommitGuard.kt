package ru.involta.keyboard.ime

import android.text.InputType
import android.view.inputmethod.EditorInfo

/**
 * Identity of the app field a draft belongs to. [generation] changes on every fresh
 * input binding (onStartInput without restarting), so refocusing or a different chat in
 * the same EditText (Telegram reuses its field) never matches an older session.
 */
data class FieldSnapshot(
    val packageName: String?,
    val fieldId: Int,
    val fieldName: String?,
    val inputType: Int,
    val generation: Long,
) {
    companion object {
        fun of(ei: EditorInfo, generation: Long) =
            FieldSnapshot(ei.packageName, ei.fieldId, ei.fieldName, ei.inputType, generation)
    }
}

enum class CommitOutcome { COMMITTED, ALREADY_COMMITTED, NOT_BOUND, NO_FIELD, FIELD_CHANGED, REJECTED }

/** Safe commit (ТЗ p.16): only into the bound field, at most once per session. */
class CommitGuard {
    private var bound: FieldSnapshot? = null
    private var used = false

    val isBound: Boolean get() = bound != null

    fun bind(field: FieldSnapshot) {
        bound = field
        used = false
    }

    fun matches(current: FieldSnapshot?): Boolean = bound != null && current == bound

    /** Runs [commit] only if [current] is the bound field and nothing was committed yet. */
    fun commitOnce(current: FieldSnapshot?, commit: () -> Boolean): CommitOutcome {
        if (used) return CommitOutcome.ALREADY_COMMITTED
        val b = bound ?: return CommitOutcome.NOT_BOUND
        if (current == null) return CommitOutcome.NO_FIELD
        if (current != b) return CommitOutcome.FIELD_CHANGED
        // Spent before the call: a re-entrant tap or a retry after a dead connection cannot
        // insert a second copy.
        used = true
        return if (commit()) CommitOutcome.COMMITTED else CommitOutcome.REJECTED
    }

    /**
     * A rotation recreates most activities, so the same field comes back with a new input
     * binding. Re-binds only if everything but the binding matches and a configuration change
     * happened just before; a different field, or the same field later (e.g. another chat in
     * the same EditText), still does not match.
     */
    fun rebindAfterConfigChange(current: FieldSnapshot?, msSinceConfigChange: Long): Boolean {
        val b = bound ?: return false
        if (current == null || msSinceConfigChange !in 0..CONFIG_CHANGE_WINDOW_MS) return false
        if (current.copy(generation = b.generation) != b) return false
        bound = current
        return true
    }

    fun release() {
        bound = null
        used = false
    }

    companion object {
        const val CONFIG_CHANGE_WINDOW_MS = 3_000L
    }
}

object FieldPolicy {
    /** No dictation (and so no draft) in password or otherwise sensitive fields. */
    fun dictationAllowed(ei: EditorInfo?): Boolean {
        if (ei == null || ei.inputType == InputType.TYPE_NULL) return false
        return !isSensitive(ei.inputType)
    }

    fun isSensitive(inputType: Int): Boolean {
        val cls = inputType and InputType.TYPE_MASK_CLASS
        val variation = inputType and InputType.TYPE_MASK_VARIATION
        return when (cls) {
            InputType.TYPE_CLASS_TEXT -> variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
            InputType.TYPE_CLASS_NUMBER -> variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD
            else -> false
        }
    }

    /**
     * NO_FULLSCREEN / NO_EXTRACT_UI are requests (ТЗ p.3): honour them by using the largest
     * area of our own input view instead of the fullscreen extract area.
     */
    fun fullscreenAllowed(imeOptions: Int): Boolean =
        imeOptions and (EditorInfo.IME_FLAG_NO_FULLSCREEN or EditorInfo.IME_FLAG_NO_EXTRACT_UI) == 0
}

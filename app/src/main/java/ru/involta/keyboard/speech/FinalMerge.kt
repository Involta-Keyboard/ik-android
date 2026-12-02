package ru.involta.keyboard.speech

/**
 * The finaliser must not overwrite user edits (ТЗ p.12). The final full re-decode replaces
 * the draft only when the draft still holds exactly what the machine put there at Stop.
 */
object FinalMerge {
    fun resolve(currentDraft: String, draftAtStop: String, finalText: String): String =
        if (currentDraft == draftAtStop) finalText else currentDraft
}

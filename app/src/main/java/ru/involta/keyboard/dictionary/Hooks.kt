package ru.involta.keyboard.dictionary

/** Morphological forms of a word (ТЗ p.15 source 03). Lowercase forms; the caller restores case. */
fun interface FormLookup {
    fun forms(word: String): List<String>

    companion object {
        val NONE = FormLookup { emptyList() }
    }
}

/**
 * Optional small local case/homonym model (ТЗ p.15 source 04: «малая локальная модель
 * регистра/ранжирования без переписывания смысла»). Scores spelling variants of one word in
 * its sentence; never proposes new words. Runs only in the background precompute.
 */
fun interface CaseModel {
    /** Log-score per variant (higher = more likely), or null when the model cannot judge. */
    fun score(words: List<String>, index: Int, variants: List<String>): FloatArray?

    companion object {
        val NONE = CaseModel { _, _, _ -> null }
    }
}

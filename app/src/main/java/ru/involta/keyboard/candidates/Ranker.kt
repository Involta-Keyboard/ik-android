package ru.involta.keyboard.candidates

import ru.involta.keyboard.dictionary.Phonetics

/**
 * Evidence about one alternative, merged across sources (ТЗ p.15 source 04 «Контекстный рейтинг»).
 * Weights are hand-set starting values (Q7 default: a classic feature ranker); once the edit
 * journal has data they are to be fitted (logistic regression) on the stand. UNCALIBRATED.
 */
class Evidence(val text: String) {
    val sources = linkedSetOf<String>()
    /** Re-decodes that produced this text (slice and whole-pass count separately). */
    var asrVotes = 0
    /** Best dictionary match: entry weight × global weight × sound similarity. */
    var dict = 0f
    /** Best rule: weight × context factor; negative when the rule was undone in this context. */
    var rule = 0f
    var morph = false
    var case = false
    /** Micro-model log-odds of this variant against the current text, when the model ran. */
    var caseModel: Float? = null

    fun add(source: String) { sources.add(source) }
}

object Ranker {
    const val W_SOURCES = 0.6f
    const val W_ASR = 1.5f
    const val W_DICT = 0.8f
    const val W_RULE = 1.0f
    const val W_PHON = 0.7f
    const val W_CASE = 0.2f
    const val W_MORPH = 0.15f
    const val W_CASE_MODEL = 0.8f
    const val MAX_ROWS = 5

    fun score(e: Evidence, current: String): Float {
        var s = W_SOURCES * (e.sources.size - 1).coerceAtLeast(0)
        s += W_ASR * e.asrVotes
        s += W_DICT * e.dict
        s += W_RULE * e.rule
        // Closeness in sound to what was recognised: a near miss is a likelier fix than a far one.
        s += W_PHON * Phonetics.similarity(e.text, current)
        if (e.case) s += W_CASE
        if (e.morph) s += W_MORPH
        e.caseModel?.let { s += W_CASE_MODEL * it.coerceIn(-3f, 3f) }
        return s
    }

    /**
     * Drum rows: the current text first, then alternatives by score, at most [MAX_ROWS].
     * Ties keep insertion order, so the result is deterministic for a frozen gesture.
     */
    fun rank(current: String, pool: Collection<Evidence>, max: Int = MAX_ROWS): List<Candidate> {
        val first = Candidate(current, setOf("current"), 0f)
        val rest = pool.asSequence()
            .filter { it.text.isNotBlank() && it.text != current }
            .map { it to score(it, current) }
            .sortedByDescending { it.second }
            .take(max - 1)
            .map { (e, s) -> Candidate(e.text, e.sources.toSet(), s) }
            .toList()
        return listOf(first) + rest
    }
}

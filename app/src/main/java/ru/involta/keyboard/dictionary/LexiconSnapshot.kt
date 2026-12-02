package ru.involta.keyboard.dictionary

/**
 * Immutable, pre-keyed view of the dictionary for one session: built in the background,
 * read on the UI thread. Matching is a linear scan over pre-computed sound keys, which is
 * cheap for a personal dictionary (thousands of entries at most; see the latency benchmark).
 */
class LexiconSnapshot(words: List<LexWord>, rules: List<Rule>, val settings: DictionarySettings) {

    class KeyedWord(val word: LexWord, val keys: List<String>, val norms: List<String>)
    class KeyedRule(val rule: Rule, val heardKey: String, val heardNorm: String)

    val words: List<KeyedWord> =
        if (!settings.dictionaryEnabled) emptyList() else words.filter { it.enabled && it.weight > 0f }.map { w ->
            val forms = listOf(w.canonical) + w.heardForms
            KeyedWord(w, forms.map(Phonetics::key), forms.map(Phonetics::norm))
        }

    val rules: List<KeyedRule> =
        if (!settings.dictionaryEnabled) emptyList() else rules.filter { it.enabled && it.mode != RuleMode.OFF }.map {
            KeyedRule(it, Phonetics.key(it.heard), Phonetics.norm(it.heard))
        }

    /** A dictionary word that sounds like [text]; [similarity] in 0..1. */
    data class WordMatch(val word: LexWord, val similarity: Float)

    /** A rule whose heard form matches [text]; [contextScore] in -1..1 (negative = seen kept as heard here). */
    data class RuleMatch(val rule: Rule, val exact: Boolean, val similarity: Float, val contextScore: Float)

    fun matchWords(text: String): List<WordMatch> {
        val norm = Phonetics.norm(text)
        if (norm.isEmpty()) return emptyList()
        val key = Phonetics.key(text)
        val out = ArrayList<WordMatch>()
        for (kw in words) {
            var best = 0f
            for (i in kw.keys.indices) {
                if (kw.norms[i] == norm) { best = 1f; break }
                val k = kw.keys[i]
                // Length gate first: most entries are rejected without a distance computation.
                if (kotlin.math.abs(k.length - key.length) > maxOf(2, key.length / 2)) continue
                best = maxOf(best, Phonetics.similarityOfKeys(key, k))
            }
            if (best >= threshold(key.length)) out.add(WordMatch(kw.word, best))
        }
        return out
    }

    fun matchRules(text: String, context: List<String>): List<RuleMatch> {
        val norm = Phonetics.norm(text)
        if (norm.isEmpty()) return emptyList()
        val key = Phonetics.key(text)
        val ctx = context.map(Phonetics::norm).filter { it.isNotEmpty() }.toSet()
        val out = ArrayList<RuleMatch>()
        for (kr in rules) {
            val exact = kr.heardNorm == norm
            val sim = if (exact) 1f else Phonetics.similarityOfKeys(key, kr.heardKey)
            if (!exact && sim < threshold(key.length)) continue
            out.add(RuleMatch(kr.rule, exact, sim, contextScore(kr.rule, ctx)))
        }
        return out
    }

    /** Biasing phrases for re-decoding: canonical words and rule targets, heaviest first. */
    fun hotwords(limit: Int = MAX_HOTWORDS): List<String> {
        val scored = LinkedHashMap<String, Float>()
        for (kw in words) scored.merge(kw.word.canonical, kw.word.weight, ::maxOf)
        for (kr in rules) if (!kr.rule.caseOnly || kr.rule.correct.first().isUpperCase()) scored.merge(kr.rule.correct, kr.rule.weight, ::maxOf)
        return scored.entries.sortedByDescending { it.value }.take(limit).map { it.key }
            .map { it.replace('/', ' ').trim() }.filter { it.isNotEmpty() }
    }

    companion object {
        const val MAX_HOTWORDS = 100

        /** Short words collide easily: demand closer sound for them. */
        fun threshold(keyLength: Int) = when {
            keyLength <= 3 -> 0.95f
            keyLength <= 5 -> 0.8f
            else -> 0.75f
        }

        fun contextScore(rule: Rule, ctx: Set<String>): Float {
            if (ctx.isEmpty()) return 0f
            val pos = rule.contexts.count { Phonetics.norm(it) in ctx }
            val neg = rule.negatives.count { Phonetics.norm(it) in ctx }
            if (pos == 0 && neg == 0) return 0f
            return (pos - neg).toFloat() / (pos + neg)
        }
    }
}

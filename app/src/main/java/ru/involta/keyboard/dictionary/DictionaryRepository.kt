package ru.involta.keyboard.dictionary

/**
 * One owner of the dictionary per process: the store, a cached matching snapshot, the learner,
 * JSON merge. The settings screen, the candidate provider and the edit log all go through it.
 */
class DictionaryRepository(val store: DictionaryStore) {
    private val learner = Learner(store)
    @Volatile private var cached: Pair<Long, LexiconSnapshot>? = null

    /** Rebuilt only when the store changed since the last call. */
    fun snapshot(): LexiconSnapshot {
        val v = store.version
        cached?.let { if (it.first == v) return it.second }
        val s = LexiconSnapshot(store.words(), store.rules(), store.settings())
        cached = v to s
        return s
    }

    @Synchronized fun learn(f: EditFacts): Verdict = learner.learn(f)

    fun export(): String = DictionaryJson.export(store.words(), store.rules(), store.settings())

    /** Merges: same canonical word / same heard→correct rule keep the larger counters. Returns (words, rules) added or updated. */
    @Synchronized fun import(json: String): Pair<Int, Int> {
        val data = DictionaryJson.import(json)
        var w = 0
        var r = 0
        val words = store.words().associateBy { it.canonical }
        for (x in data.words) {
            val old = words[x.canonical]
            store.upsertWord(
                if (old == null) x else old.copy(
                    weight = maxOf(old.weight, x.weight), confirmations = maxOf(old.confirmations, x.confirmations),
                    pronunciation = (old.heardForms + x.heardForms).distinct().joinToString(" / "),
                    type = x.type, enabled = x.enabled,
                ),
            )
            w++
        }
        val rules = store.rules().associateBy { Phonetics.norm(it.heard) + "\u0000" + it.correct }
        for (x in data.rules) {
            val old = rules[Phonetics.norm(x.heard) + "\u0000" + x.correct]
            store.upsertRule(
                if (old == null) x else old.copy(
                    weight = maxOf(old.weight, x.weight), confirmations = maxOf(old.confirmations, x.confirmations),
                    undos = maxOf(old.undos, x.undos), mode = x.mode, enabled = x.enabled,
                    contexts = (old.contexts + x.contexts).distinct().take(LearningPolicy.MAX_CONTEXTS),
                    negatives = (old.negatives + x.negatives).distinct().take(LearningPolicy.MAX_CONTEXTS),
                ),
            )
            r++
        }
        data.globalWeight?.let { store.saveSettings(store.settings().copy(globalWeight = it)) }
        return w to r
    }
}

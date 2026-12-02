package ru.involta.keyboard.dictionary

/*
 * Personal lexicon data (ТЗ p.14): learned words and replacement rules.
 * A transparent data system, not on-device training: every entry is visible and editable.
 */

enum class WordType(val title: String) {
    NAME("Имя"), BRAND("Бренд"), TERM("Термин"), OTHER("Слово");

    companion object {
        fun of(name: String?) = entries.firstOrNull { it.name == name } ?: OTHER
    }
}

/** How a rule may act. Autoreplace is conditional: it needs a context match and a passed threshold. */
enum class RuleMode(val title: String) {
    HINT("Только подсказка"), CONDITIONAL_AUTO("Контекстное · активно"), OFF("Выключено");

    companion object {
        fun of(name: String?) = entries.firstOrNull { it.name == name } ?: HINT
    }
}

/** A learned word: canonical form, language, type, optional pronunciation (heard forms, «/»-separated). */
data class LexWord(
    val id: Long = 0,
    val canonical: String,
    val language: String = "ru",
    val type: WordType = WordType.OTHER,
    val pronunciation: String = "",
    val weight: Float = 1f,
    val confirmations: Int = 0,
    val enabled: Boolean = true,
    val updatedAt: Long = 0,
) {
    /** Spoken forms the user or learning attached, e.g. «гит хаб». */
    val heardForms: List<String> get() = pronunciation.split('/').map { it.trim() }.filter { it.isNotEmpty() }
}

/**
 * Heard form → correct form. [contexts] are neighbour words seen with confirmations (positive),
 * [negatives] with uses where the user kept the heard form (homonyms: «роман» the novel).
 */
data class Rule(
    val id: Long = 0,
    val heard: String,
    val correct: String,
    val contexts: List<String> = emptyList(),
    val negatives: List<String> = emptyList(),
    val weight: Float = 1f,
    val mode: RuleMode = RuleMode.HINT,
    val confirmations: Int = 0,
    val undos: Int = 0,
    val enabled: Boolean = true,
    val updatedAt: Long = 0,
) {
    /** Case-only rules (роман → Роман) are homonym-prone: they never autoreplace. */
    val caseOnly: Boolean get() = heard.lowercase() == correct.lowercase()
}

/** One committed edit kept for transparency (ТЗ p.14 «Журнал событий»); stored only when learning is allowed. */
data class JournalEntry(
    val atMs: Long,
    val kind: String,
    val before: String,
    val after: String,
    val context: String,
    val model: String,
    val verdict: String,
    val learnable: Boolean,
)

data class DictionarySettings(
    /** Global dictionary weight, multiplies every entry's own weight (ТЗ p.14: separate from individual weights). */
    val globalWeight: Float = 1f,
    val dictionaryEnabled: Boolean = true,
    val learningEnabled: Boolean = true,
    /** Optional local case/homonym model (ТЗ p.15 source 04). Off by default, see CaseModel. */
    val caseModelEnabled: Boolean = false,
)

interface DictionaryStore {
    fun words(): List<LexWord>
    fun rules(): List<Rule>
    fun settings(): DictionarySettings

    /** Inserts when id == 0; returns the stored entry. */
    fun upsertWord(w: LexWord): LexWord
    fun upsertRule(r: Rule): Rule
    fun deleteWord(id: Long)
    fun deleteRule(id: Long)
    fun saveSettings(s: DictionarySettings)

    fun journal(limit: Int = 200): List<JournalEntry>
    fun appendJournal(e: JournalEntry)

    /** Drops words, rules and the journal; settings stay. */
    fun reset()

    /** Bumped on every write; readers rebuild snapshots when it changes. */
    val version: Long
}

/** In-memory store: tests, and the fallback when the database cannot be opened. */
class MemoryDictionaryStore : DictionaryStore {
    private val wordsById = LinkedHashMap<Long, LexWord>()
    private val rulesById = LinkedHashMap<Long, Rule>()
    private val log = ArrayDeque<JournalEntry>()
    private var s = DictionarySettings()
    private var nextId = 1L
    @Volatile override var version = 0L
        private set

    @Synchronized override fun words() = wordsById.values.toList()
    @Synchronized override fun rules() = rulesById.values.toList()
    @Synchronized override fun settings() = s

    @Synchronized override fun upsertWord(w: LexWord): LexWord {
        val v = if (w.id == 0L) w.copy(id = nextId++) else w
        wordsById[v.id] = v
        version++
        return v
    }

    @Synchronized override fun upsertRule(r: Rule): Rule {
        val v = if (r.id == 0L) r.copy(id = nextId++) else r
        rulesById[v.id] = v
        version++
        return v
    }

    @Synchronized override fun deleteWord(id: Long) { wordsById.remove(id); version++ }
    @Synchronized override fun deleteRule(id: Long) { rulesById.remove(id); version++ }
    @Synchronized override fun saveSettings(s: DictionarySettings) { this.s = s; version++ }
    @Synchronized override fun journal(limit: Int) = log.toList().takeLast(limit)

    @Synchronized override fun appendJournal(e: JournalEntry) {
        log.addLast(e)
        while (log.size > JOURNAL_LIMIT) log.removeFirst()
    }

    @Synchronized override fun reset() {
        wordsById.clear(); rulesById.clear(); log.clear(); version++
    }

    companion object {
        const val JOURNAL_LIMIT = 500
    }
}

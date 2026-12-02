package ru.involta.keyboard.dictionary

/**
 * Learning on edits (ТЗ p.15 «Обучение на правках», «Политика автоматизации»).
 *
 * Only edits that survived «Далее» reach here (the edit log filters undone ones).
 * Each is first classified: an ASR error is learned, a change of mind («сегодня → завтра»)
 * and anything unsure are not. Then: the first confirmation creates a rule in hint mode,
 * consistent repeats raise its weight, conditional autoreplace only past [AUTO_CONFIRMATIONS].
 * The thresholds are uncalibrated starting values: calibrate on the stand's edit data (ТЗ p.17 stage 4).
 */
object LearningPolicy {
    const val INITIAL_WEIGHT = 1f
    const val WEIGHT_STEP = 0.5f
    const val MAX_WEIGHT = 5f

    /** Consistent confirmations before a rule may autoreplace in context. UNCALIBRATED. */
    const val AUTO_CONFIRMATIONS = 3

    /** Sound similarity above which a replacement of recognised audio counts as an ASR error. UNCALIBRATED. */
    const val PHONETIC_ASR = 0.7f

    /** Below this, with no source agreeing, the user changed the meaning. UNCALIBRATED. */
    const val PHONETIC_MIND = 0.5f

    const val MAX_CONTEXTS = 12
}

enum class Verdict { ASR_ERROR, CASE, MORPH, CHANGE_OF_MIND, UNSURE, NOT_SPEECH }

/** What is known about one surviving edit when it is classified. */
data class EditFacts(
    val before: String,
    val after: String,
    /** The edited range still mapped to recognised audio (word times overlap). */
    val hasAudio: Boolean,
    /** [after] was offered by a source that listened to the audio or knows the user (re-decode, dictionary, rule). */
    val sourceAgreed: Boolean,
    /** The edit came from the drum (a pick), not from typing. */
    val fromDrum: Boolean,
    /** A few words around the span, without the span itself. */
    val context: List<String>,
)

object EditClassifier {
    fun classify(f: EditFacts): Verdict {
        val b = f.before.trim()
        val a = f.after.trim()
        if (!f.hasAudio) return Verdict.NOT_SPEECH
        if (b.isEmpty() || a.isEmpty()) return Verdict.UNSURE
        if (Phonetics.norm(b) == Phonetics.norm(a)) return if (b.lowercase() == a.lowercase() && b != a) Verdict.CASE else Verdict.UNSURE
        if (looksLikeInflection(b, a)) return Verdict.MORPH
        val phon = Phonetics.similarity(b, a)
        return when {
            phon >= LearningPolicy.PHONETIC_ASR -> Verdict.ASR_ERROR
            f.sourceAgreed -> Verdict.ASR_ERROR
            phon < LearningPolicy.PHONETIC_MIND -> Verdict.CHANGE_OF_MIND
            else -> Verdict.UNSURE
        }
    }

    /**
     * Same Cyrillic stem, different short ending: «романом → роману» is grammar, not a personal fact.
     * Heuristic until the morphology data is installed; it errs towards not learning.
     */
    fun looksLikeInflection(b: String, a: String): Boolean {
        if (b.contains(' ') || a.contains(' ')) return false
        if (!Phonetics.isCyrillic(b) || !Phonetics.isCyrillic(a)) return false
        if (b.first().isUpperCase() != a.first().isUpperCase()) return false
        val x = Phonetics.norm(b)
        val y = Phonetics.norm(a)
        var p = 0
        while (p < x.length && p < y.length && x[p] == y[p]) p++
        return p >= 3 && x.length - p <= 3 && y.length - p <= 3 && p >= minOf(x.length, y.length) - 3
    }
}

/** Applies classified edits to the store. One instance per store; calls are serialised by the caller. */
class Learner(private val store: DictionaryStore, private val now: () -> Long = System::currentTimeMillis) {

    /** Returns the verdict so the journal can show why an edit did or did not count. */
    fun learn(f: EditFacts): Verdict {
        val v = EditClassifier.classify(f)
        if (!store.settings().learningEnabled) return v
        when (v) {
            Verdict.ASR_ERROR, Verdict.CASE -> apply(f, v)
            else -> Unit
        }
        return v
    }

    private fun apply(f: EditFacts, v: Verdict) {
        val heard = f.before.trim()
        val correct = f.after.trim()
        val heardNorm = Phonetics.norm(heard)
        val ctx = f.context.map { Phonetics.norm(it) }.filter { it.length > 1 }
        val rules = store.rules()

        // The user reverted something a rule produced: that rule loses trust, this context becomes negative.
        val reverted = rules.filter { it.correct == heard && Phonetics.norm(it.heard) == Phonetics.norm(correct) }
        reverted.forEach { r ->
                store.upsertRule(
                    r.copy(
                        undos = r.undos + 1,
                        weight = (r.weight - LearningPolicy.WEIGHT_STEP).coerceAtLeast(0f),
                        mode = if (r.mode == RuleMode.CONDITIONAL_AUTO) RuleMode.HINT else r.mode,
                        negatives = merge(r.negatives, ctx),
                    ),
                )
            }
        if (reverted.isNotEmpty()) return

        // A different correction of the same heard form is inconsistent with older rules: they weaken.
        rules.filter { Phonetics.norm(it.heard) == heardNorm && it.correct != correct }
            .forEach { r -> store.upsertRule(r.copy(weight = (r.weight - LearningPolicy.WEIGHT_STEP).coerceAtLeast(0f), mode = if (r.mode == RuleMode.CONDITIONAL_AUTO) RuleMode.HINT else r.mode)) }

        val existing = store.rules().firstOrNull { Phonetics.norm(it.heard) == heardNorm && it.correct == correct }
        if (existing == null) {
            store.upsertRule(
                Rule(
                    heard = heard.lowercase(), correct = correct, contexts = ctx.take(LearningPolicy.MAX_CONTEXTS),
                    weight = LearningPolicy.INITIAL_WEIGHT, mode = RuleMode.HINT, confirmations = 1, updatedAt = now(),
                ),
            )
        } else {
            val confirmations = existing.confirmations + 1
            val auto = !existing.caseOnly && existing.mode == RuleMode.HINT &&
                confirmations >= LearningPolicy.AUTO_CONFIRMATIONS && existing.undos == 0
            store.upsertRule(
                existing.copy(
                    confirmations = confirmations,
                    weight = (existing.weight + LearningPolicy.WEIGHT_STEP).coerceAtMost(LearningPolicy.MAX_WEIGHT),
                    contexts = merge(existing.contexts, ctx),
                    mode = if (auto) RuleMode.CONDITIONAL_AUTO else existing.mode,
                ),
            )
        }

        guessType(correct, v)?.let { type -> learnWord(correct, heard, type) }
    }

    private fun learnWord(canonical: String, heard: String, type: WordType) {
        val w = store.words().firstOrNull { it.canonical == canonical }
        val heardForm = heard.lowercase()
        val addHeard = Phonetics.norm(heardForm) != Phonetics.norm(canonical)
        if (w == null) {
            store.upsertWord(
                LexWord(
                    canonical = canonical, language = if (Phonetics.isLatin(canonical)) "en" else "ru", type = type,
                    pronunciation = if (addHeard) heardForm else "", weight = LearningPolicy.INITIAL_WEIGHT, confirmations = 1,
                ),
            )
        } else {
            val forms = w.heardForms.toMutableList()
            if (addHeard && forms.none { Phonetics.norm(it) == Phonetics.norm(heardForm) }) forms.add(heardForm)
            store.upsertWord(
                w.copy(
                    confirmations = w.confirmations + 1,
                    weight = (w.weight + LearningPolicy.WEIGHT_STEP).coerceAtMost(LearningPolicy.MAX_WEIGHT),
                    pronunciation = forms.joinToString(" / "),
                ),
            )
        }
    }

    private fun merge(old: List<String>, add: List<String>) =
        (add + old).distinct().take(LearningPolicy.MAX_CONTEXTS)

    companion object {
        /** Words worth keeping as lexicon entries; plain common words only become rules. */
        fun guessType(correct: String, v: Verdict): WordType? {
            if (correct.contains(' ') && !Phonetics.isLatin(correct)) return null
            val first = correct.firstOrNull() ?: return null
            val innerUpper = correct.drop(1).any { it.isUpperCase() }
            return when {
                Phonetics.isLatin(correct) && (innerUpper || first.isUpperCase()) -> WordType.BRAND
                Phonetics.isLatin(correct) -> WordType.TERM
                innerUpper -> WordType.BRAND
                first.isUpperCase() && v == Verdict.CASE -> WordType.NAME
                first.isUpperCase() -> WordType.NAME
                else -> null
            }
        }
    }
}

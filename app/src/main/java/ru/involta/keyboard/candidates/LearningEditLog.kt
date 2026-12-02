package ru.involta.keyboard.candidates

import ru.involta.keyboard.dictionary.DictionaryRepository
import ru.involta.keyboard.dictionary.EditFacts
import ru.involta.keyboard.dictionary.JournalEntry
import ru.involta.keyboard.dictionary.Verdict
import java.util.concurrent.Executor

/**
 * [EditLog] that learns (ТЗ p.15): events wait in memory until «Далее»; only then do the
 * edits that were not undone and still stand in the inserted text reach the learner.
 * Sessions with learning not allowed (password / no-personalized-learning fields, or never
 * prepared) keep nothing: their events are dropped on arrival. Nothing here touches audio.
 */
class LearningEditLog(
    private val repo: DictionaryRepository,
    /** Session policy and precomputed alternatives, from the provider. */
    private val provider: PrecomputingProvider?,
    private val worker: Executor,
    private val model: String = "",
) : EditLog {
    private val pending = HashMap<String, MutableList<EditEvent>>()

    override fun record(event: EditEvent) {
        if (provider?.learningAllowed(event.sessionId) != true) return
        synchronized(pending) { pending.getOrPut(event.sessionId) { ArrayList() }.add(event) }
    }

    override fun discard(sessionId: String) {
        synchronized(pending) { pending.remove(sessionId) }
    }

    override fun commit(sessionId: String, finalText: String) {
        val events = synchronized(pending) { pending.remove(sessionId) } ?: return
        if (provider?.learningAllowed(sessionId) != true) return
        val alternatives = provider.state(sessionId)
        worker.execute { learn(events, finalText, alternatives) }
    }

    /** Visible for tests: runs on the worker. */
    fun learn(events: List<EditEvent>, finalText: String, st: PrecomputingProvider.State?) {
        if (!repo.store.settings().learningEnabled) return
        for (e in survivors(events)) {
            val replace = e.kind == EditKind.DRUM_REPLACE || e.kind == EditKind.MANUAL_REPLACE || e.kind == EditKind.RANGE_REPLACE
            val stands = e.after.isNotBlank() && finalText.contains(e.after.trim())
            val verdict = if (replace && stands) repo.learn(facts(e, st)) else Verdict.UNSURE
            repo.store.appendJournal(
                JournalEntry(
                    atMs = e.atMs, kind = e.kind.name, before = e.before.text, after = e.after,
                    context = e.context.take(JOURNAL_CONTEXT_CHARS), model = model, verdict = verdict.name,
                    learnable = verdict == Verdict.ASR_ERROR || verdict == Verdict.CASE,
                ),
            )
        }
    }

    private fun facts(e: EditEvent, st: PrecomputingProvider.State?): EditFacts {
        val hasAudio = e.before.audioStart != null && e.before.audioEnd != null
        var agreed = e.candidateSources.any { it.startsWith("asr:") || it == "dict" || it.startsWith("rule") }
        if (!agreed && st != null && hasAudio) {
            // The user typed what a background source had also found: that is agreement too.
            val idx = Alignment.wordsInTime(st.words, e.before.audioStart!!, e.before.audioEnd!!)
            agreed = idx.size == 1 && st.poolCopy(idx[0]).any { ev ->
                Alignment.core(ev.text) == Alignment.core(e.after) && ev.sources.any { it.startsWith("asr:") || it == "dict" }
            }
        }
        val spanWords = e.before.text.split(' ').map { Alignment.key(it) }.toSet()
        val ctx = e.context.split(' ', '\n').map { Alignment.core(it) }.filter { it.isNotBlank() && Alignment.key(it) !in spanWords }
        return EditFacts(
            before = Alignment.core(e.before.text), after = Alignment.core(e.after), hasAudio = hasAudio,
            sourceAgreed = agreed, fromDrum = e.candidateIndex != null, context = ctx,
        )
    }

    companion object {
        const val JOURNAL_CONTEXT_CHARS = 120

        /**
         * Edits that were not undone. An UNDO cancels the latest edit still standing (an undo stack);
         * an UNDO with nothing to cancel is ignored.
         */
        fun survivors(events: List<EditEvent>): List<EditEvent> {
            val stack = ArrayList<EditEvent>()
            for (e in events) {
                if (e.kind == EditKind.UNDO) { if (stack.isNotEmpty()) stack.removeAt(stack.size - 1) } else stack.add(e)
            }
            return stack
        }
    }
}

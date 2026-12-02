package ru.involta.keyboard.candidates

import ru.involta.keyboard.speech.Transcript

/*
 * Seam between the draft editor (gestures, drum) and the candidate sources (ТЗ p.15).
 * The editor only calls this file; sources, ranking, the dictionary and the edit log
 * live behind it. Changing a signature here touches both sides: do it on purpose.
 */

/** A range of the draft in chars. Audio times exist only while the range still maps to recognised words. */
data class Span(
    val start: Int,
    val end: Int,
    val text: String,
    val audioStart: Float? = null,
    val audioEnd: Float? = null,
)

/** One drum row. [sources] say where it came from (e.g. "asr:beam", "case", "dict", "morph", "rank"). */
data class Candidate(val text: String, val sources: Set<String>, val score: Float)

/** Everything the sources may use for one dictation session. [pcm] is the session audio, 16 kHz mono. */
class CandidateSession(
    val sessionId: String,
    val transcript: Transcript,
    val pcm: FloatArray,
    val sampleRate: Int,
    val language: String,
    /** False for password / no-personalized-learning fields: nothing from this session is logged or learned. */
    val learningAllowed: Boolean,
)

interface CandidateProvider {
    /** Called once when the final transcript lands; starts background precompute (target: ready before the touch). */
    fun prepare(session: CandidateSession)

    /**
     * Called on the UI thread when the drum opens. Must return in a few ms: precomputed or cheap-only rows.
     * The first row is the current text. The order is frozen for the whole gesture (ТЗ p.10).
     */
    fun candidatesFor(span: Span, draft: String): List<Candidate>

    /** Session is over (inserted, cancelled or lost); drop audio and caches. */
    fun close(sessionId: String)
}

enum class EditKind { DRUM_REPLACE, MANUAL_REPLACE, DELETE, RANGE_REPLACE, RANGE_DELETE, TYPED, UNDO }

/** One editing transaction in the draft (ТЗ p.14, «Журнал событий»). */
data class EditEvent(
    val sessionId: String,
    val kind: EditKind,
    val before: Span,
    val after: String,
    /** Drum row index and its sources when the edit came from the drum. */
    val candidateIndex: Int? = null,
    val candidateSources: Set<String> = emptySet(),
    /** A few words around the span, for rules with context. */
    val context: String = "",
    val atMs: Long = System.currentTimeMillis(),
)

interface EditLog {
    fun record(event: EditEvent)

    /** «Далее» inserted [finalText]: only now do non-undone edits count for learning (ТЗ p.15). */
    fun commit(sessionId: String, finalText: String)

    /** Cancelled or lost session: drop its pending events. */
    fun discard(sessionId: String)
}

/** Fallback while no real provider is wired: current text plus case variants. */
object CaseOnlyProvider : CandidateProvider {
    override fun prepare(session: CandidateSession) = Unit

    override fun candidatesFor(span: Span, draft: String): List<Candidate> {
        val t = span.text
        val variants = linkedSetOf(
            t,
            t.replaceFirstChar { it.titlecase() },
            t.replaceFirstChar { it.lowercase() },
        )
        return variants.mapIndexed { i, v -> Candidate(v, if (i == 0) setOf("current") else setOf("case"), 0f) }
    }

    override fun close(sessionId: String) = Unit
}

object NoopEditLog : EditLog {
    override fun record(event: EditEvent) = Unit
    override fun commit(sessionId: String, finalText: String) = Unit
    override fun discard(sessionId: String) = Unit
}

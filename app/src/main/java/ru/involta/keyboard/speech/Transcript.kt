package ru.involta.keyboard.speech

/** One recognised word; times are seconds from the start of the session audio. */
data class Word(val text: String, val start: Float, val end: Float)

/** Live view of a pseudo-streaming session: [stable] is final-looking text, [partial] the grey tail. */
data class Partial(
    val stable: String,
    val partial: String,
    val audioSeconds: Float,
    val firstTextMs: Long?,
)

data class Transcript(
    val text: String,
    val words: List<Word>,
    val audioSeconds: Float,
    val decodeMs: Long,
)

/**
 * The finalised session's audio, 16 kHz mono float. The engine hands it over once with the
 * final transcript and keeps no copy; the receiver passes it to the candidate sources and
 * drops it when the session ends (ТЗ p.16: no audio outlives the session).
 */
class SessionAudio(val pcm: FloatArray, val sampleRate: Int)

/** What an engine really returns; the editor only offers what is listed here (ТЗ p.12). */
data class Capabilities(
    val timestamps: Boolean,
    val nbest: Boolean,
    val hotwords: Boolean,
    val trueStreaming: Boolean,
    val punctuation: Boolean,
)

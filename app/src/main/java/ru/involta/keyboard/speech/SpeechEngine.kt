package ru.involta.keyboard.speech

/**
 * Speech Engine layer of ТЗ p.16: start · acceptPcm · partial · stop · final · alternatives.
 * The editor talks only to this interface, so models and runtimes can be swapped.
 * Listener callbacks arrive on the engine's worker thread.
 */
interface SpeechEngine {
    val capabilities: Capabilities

    fun start(listener: Listener)

    /** 16 kHz mono float PCM in [-1, 1]; may be called from the capture thread. */
    fun acceptPcm(samples: FloatArray, n: Int)

    /** Latest live hypothesis, or null before the first decode. */
    fun partial(): Partial?

    /** Ends capture; the final full re-decode is delivered through [Listener.onFinal]. */
    fun stop()

    /** Final transcript once delivered, else null. */
    fun final(): Transcript?

    /** Alternatives for a word of the final transcript; empty while the runtime has no n-best. */
    fun alternatives(wordIndex: Int): List<String>

    /** Drops the session and its audio without a final decode. */
    fun cancel()

    interface Listener {
        fun onPartial(partial: Partial)
        /** [audio] is the whole session audio the transcript was decoded from. */
        fun onFinal(transcript: Transcript, audio: SessionAudio)
        fun onError(error: Throwable)
    }
}

/** An offline (whole-utterance) recogniser; the pseudo-streaming engine drives it. */
interface OfflineDecoder {
    val capabilities: Capabilities
    val description: String

    /** Decodes [samples]; word times are relative to the first sample. */
    fun decode(samples: FloatArray, sampleRate: Int): List<Word>
}

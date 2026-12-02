package ru.involta.keyboard.speech

/**
 * Pseudo-streaming over an offline model (ТЗ p.12), ported from the stand engine
 * (`engine/ik_engine/streaming.py`, same parameters).
 *
 * Every [step] seconds the uncommitted audio tail is re-decoded. Words that two
 * consecutive hypotheses agree on (LocalAgreement-2) become stable (black), the rest is
 * the partial tail (grey). Stable words far enough behind the live edge are committed and
 * their audio leaves the window, so a decode never covers more than [maxWindow] seconds.
 * After Stop the caller decodes the whole session once more (finalisation).
 *
 * Not thread-safe: one worker thread owns an instance.
 */
class PseudoStreamStabilizer(
    val step: Float = 0.8f,
    val maxWindow: Float = 15f,
    val commitMargin: Float = 2f,
    val sampleRate: Int = 16_000,
    private val clock: () -> Long = { System.nanoTime() },
) {
    private var audio = FloatArray(sampleRate * 30)
    private var size = 0
    private val startedAtNs = clock()

    var windowStart = 0f
        private set
    val committed = ArrayList<Word>()
    private var prevHyp: List<Word> = emptyList()
    private var lastDecodeAt = 0f
    var firstTextMs: Long? = null
        private set

    val duration: Float get() = size.toFloat() / sampleRate

    /** Appends PCM; true when a decode is due. */
    fun feed(chunk: FloatArray, n: Int = chunk.size): Boolean {
        if (size + n > audio.size) audio = audio.copyOf(maxOf(audio.size * 2, size + n))
        System.arraycopy(chunk, 0, audio, size, n)
        size += n
        return duration - lastDecodeAt >= step
    }

    fun window(): FloatArray {
        val from = (windowStart * sampleRate).toInt().coerceIn(0, size)
        return audio.copyOfRange(from, size)
    }

    fun allAudio(): FloatArray = audio.copyOf(size)

    /** Leading hypothesis words that repeat the committed tail (seam de-duplication, ТЗ p.12). */
    private fun overlapWithCommitted(hyp: List<Word>, maxK: Int = 3): Int {
        val tail = committed.takeLast(maxK).map { norm(it.text) }
        val head = hyp.take(maxK).map { norm(it.text) }
        for (k in minOf(tail.size, head.size) downTo 1) {
            if (tail.takeLast(k) == head.take(k)) return k
        }
        return 0
    }

    /** Merges a decode of [window] (timestamps relative to [windowStart]). */
    fun apply(hypWords: List<Word>): Partial {
        lastDecodeAt = duration
        var hyp = hypWords.map { Word(it.text, it.start + windowStart, it.end + windowStart) }
        hyp = hyp.drop(overlapWithCommitted(hyp))
        var agreed = 0
        for ((a, b) in prevHyp.zip(hyp)) {
            if (norm(a.text) != norm(b.text)) break
            agreed++
        }
        var stable = hyp.subList(0, agreed)
        val partial = hyp.subList(agreed, hyp.size)
        prevHyp = hyp

        val liveEdge = duration - commitMargin
        val commit = stable.filter { it.end <= liveEdge }
        val tooLong = duration - windowStart > maxWindow
        if (commit.isNotEmpty() && (tooLong || commit.size >= 8)) {
            committed.addAll(commit)
            windowStart = commit.last().end
            prevHyp = prevHyp.drop(commit.size)
            stable = stable.drop(commit.size)
        }

        // First text = the first decode that shows a real word; a silent run whose
        // decodes return nothing (or punctuation only) has no first text.
        if (firstTextMs == null && (committed + hyp).any { norm(it.text).isNotEmpty() }) {
            firstTextMs = (clock() - startedAtNs) / 1_000_000
        }
        return Partial(
            stable = (committed + stable).joinToString(" ") { it.text },
            partial = partial.joinToString(" ") { it.text },
            audioSeconds = duration,
            firstTextMs = firstTextMs,
        )
    }

    /** [firstTextMs] as reported with the final: none when the final text has no real word. */
    fun firstTextMsFor(finalText: String): Long? =
        if (finalText.split(' ').any { norm(it).isNotEmpty() }) firstTextMs else null

    companion object {
        private const val STRIP = ".,!?;:«»\"'()—-"
        fun norm(w: String): String = w.lowercase().trim { it.isWhitespace() || it in STRIP }
    }
}

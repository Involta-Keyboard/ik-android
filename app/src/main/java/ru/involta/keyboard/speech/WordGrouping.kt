package ru.involta.keyboard.speech

/**
 * Groups sub-word tokens into words. A token that starts with a space or SentencePiece's
 * '▁' opens a word; punctuation tokens stick to the previous word. A word ends where the
 * next one starts; the last word ends at [tailEnd].
 */
object WordGrouping {
    /** Seconds the last word is held open after its last token (engine: base.LAST_WORD_PAD). */
    const val LAST_WORD_PAD = 0.5f

    /**
     * End of the last word: shortly after its last token, not at the window end. Ending it at
     * the window end kept it uncommitted through trailing silence, so the pseudo-streaming
     * window grew through every pause. Same rule as `last_word_end` in the stand engine.
     */
    fun lastWordEnd(timestamps: List<Float>, offset: Float, windowEnd: Float): Float {
        val last = timestamps.lastOrNull() ?: return windowEnd
        return minOf(windowEnd, offset + last + LAST_WORD_PAD)
    }

    fun fromTokens(tokens: List<String>, timestamps: List<Float>, offset: Float, tailEnd: Float): List<Word> {
        data class Acc(var text: StringBuilder, var start: Float?)

        val out = ArrayList<Word>()
        var cur = Acc(StringBuilder(), null)
        for ((i, tok) in tokens.withIndex()) {
            val ts = (timestamps.getOrNull(i) ?: 0f) + offset
            val opens = tok.startsWith(" ") || tok.startsWith("▁")
            val piece = tok.replace('▁', ' ')
            if (opens && cur.text.isNotBlank()) {
                out.add(Word(cur.text.toString().trim(), cur.start ?: ts, ts))
                cur = Acc(StringBuilder(), null)
            }
            if (cur.start == null && piece.isNotBlank()) cur.start = ts
            cur.text.append(piece)
        }
        if (cur.text.isNotBlank()) out.add(Word(cur.text.toString().trim(), cur.start ?: offset, tailEnd))
        for (i in 0 until out.size - 1) {
            val a = out[i]
            val b = out[i + 1]
            if (b.start >= a.start && b.start < a.end) out[i] = a.copy(end = b.start)
        }
        return out
    }
}

package ru.involta.keyboard.editor

/** A half-open char range [start, end) of the draft. */
data class Range(val start: Int, val end: Int) {
    val isEmpty get() = start >= end
    operator fun contains(offset: Int) = offset in start until end
}

/** Result of a text edit: new text and the caret to place. */
data class Edited(val text: String, val cursor: Int, val removed: Range, val inserted: String)

/** Word boundaries, deletions and sloppy-selection snapping over plain draft text. */
object TextOps {
    private const val JOINERS = "-'’"
    private const val TERMINATORS = ".!?…"
    private const val CLOSERS = "»\")”"

    fun isWordChar(c: Char) = c.isLetterOrDigit() || c == '_'

    private fun isWordAt(text: CharSequence, i: Int): Boolean {
        if (i !in text.indices) return false
        val c = text[i]
        if (isWordChar(c)) return true
        // "кто-то", "don't": a joiner between two word chars is part of the word.
        return c in JOINERS && i > 0 && i + 1 < text.length && isWordChar(text[i - 1]) && isWordChar(text[i + 1])
    }

    /** The word containing [offset], or the one ending right before it; null on spaces and punctuation. */
    fun wordAt(text: CharSequence, offset: Int): Range? {
        val i = when {
            isWordAt(text, offset) -> offset
            isWordAt(text, offset - 1) -> offset - 1
            else -> return null
        }
        var s = i
        while (s > 0 && isWordAt(text, s - 1)) s--
        var e = i + 1
        while (e < text.length && isWordAt(text, e)) e++
        return Range(s, e)
    }

    /** The word at [offset] or, failing that, the nearest word on either side (for selection drags). */
    fun nearestWord(text: CharSequence, offset: Int): Range? {
        wordAt(text, offset)?.let { return it }
        var l = offset.coerceIn(0, text.length) - 1
        var r = offset.coerceIn(0, text.length)
        while (l >= 0 || r < text.length) {
            if (r < text.length && isWordAt(text, r)) return wordAt(text, r)
            if (l >= 0 && isWordAt(text, l)) return wordAt(text, l)
            l--
            r++
        }
        return null
    }

    /** All words, in order. */
    fun words(text: CharSequence): List<Range> {
        val out = ArrayList<Range>()
        var i = 0
        while (i < text.length) {
            if (isWordAt(text, i)) {
                val w = wordAt(text, i)!!
                out.add(w)
                i = w.end
            } else {
                i++
            }
        }
        return out
    }

    /**
     * Sloppy selection (ТЗ p.8): whole words from the first touched word to the current one,
     * in either direction. When the far end is the last word of a sentence, the selection
     * takes the trailing punctuation through the terminator, never the next word.
     */
    fun sloppySelection(text: CharSequence, anchor: Range, current: Range): Range {
        val start = minOf(anchor.start, current.start)
        var end = maxOf(anchor.end, current.end)
        end = sentenceTail(text, end) ?: end
        return Range(start, end)
    }

    /** End offset after the terminator when only closing quotes separate [end] from it. */
    private fun sentenceTail(text: CharSequence, end: Int): Int? {
        var i = end
        while (i < text.length) {
            val c = text[i]
            if (c in TERMINATORS) {
                var j = i + 1
                while (j < text.length && text[j] in TERMINATORS) j++
                return j
            }
            if (c !in CLOSERS) return null
            i++
        }
        return null
    }

    /**
     * Deletes [range] and one adjacent space so no double space or space before punctuation
     * is left. The caret goes where the range was.
     */
    fun delete(text: String, range: Range): Edited {
        var s = range.start
        var e = range.end
        val after = text.getOrNull(e)
        val before = text.getOrNull(s - 1)
        when {
            after == ' ' && (before == null || before == ' ' || before == '\n') -> e++
            before == ' ' && (after == null || !isWordChar(after) || after == ' ') -> s--
            after == ' ' -> e++
        }
        val out = text.removeRange(s, e)
        return Edited(out, s, Range(s, e), "")
    }

    fun replace(text: String, range: Range, with: String): Edited =
        Edited(text.replaceRange(range.start, range.end, with), range.start + with.length, range, with)

    /** A few words around [range] for rules with context (EditEvent.context). */
    fun context(text: CharSequence, range: Range, words: Int = 3): String {
        var s = range.start
        var n = 0
        while (s > 0 && n <= words) {
            s--
            if (text[s].isWhitespace() && s > 0 && !text[s - 1].isWhitespace()) n++
        }
        var e = range.end
        n = 0
        while (e < text.length && n <= words) {
            if (text[e].isWhitespace() && e + 1 < text.length && !text[e + 1].isWhitespace()) n++
            e++
        }
        return text.subSequence(s, e).toString().trim()
    }
}

package ru.involta.keyboard.editor

import ru.involta.keyboard.candidates.Span
import ru.involta.keyboard.speech.Word

/**
 * Keeps draft ranges tied to recognised words (with audio times) while the text around them
 * is unchanged (ТЗ p.15: candidates need the audio of the touched span).
 *
 * Every draft edit is reported through [onEdit]; anchors before it stay, anchors after it
 * shift, anchors it cuts into are dropped. A replacement of exactly whole anchors keeps
 * their audio for the new text (the drum replaced the word, the sound is the same).
 */
class SpanMap {
    /** [start, end) is the word's core in the draft: no surrounding punctuation. */
    data class Anchor(val start: Int, val end: Int, val audioStart: Float, val audioEnd: Float)

    private var anchors: List<Anchor> = emptyList()

    fun snapshot(): List<Anchor> = anchors
    fun restore(saved: List<Anchor>) {
        anchors = saved
    }

    fun clear() {
        anchors = emptyList()
    }

    /**
     * Aligns [words] with [draft] in order. A word whose core is not found where expected
     * (the user edited the text before the final landed) is skipped and stays unmapped.
     */
    fun bind(draft: String, words: List<Word>) {
        val out = ArrayList<Anchor>()
        var from = 0
        for (w in words) {
            val core = core(w.text) ?: continue
            val at = indexOfWord(draft, core, from) ?: continue
            // Do not leap over a big unmatched stretch: that is a different word.
            if (at - from > core.length + 24 && out.isNotEmpty()) continue
            out.add(Anchor(at, at + core.length, w.start, w.end))
            from = at + core.length
        }
        anchors = out
    }

    private fun core(text: String): String? {
        val r = TextOps.words(text)
        if (r.isEmpty()) return null
        return text.substring(r.first().start, r.last().end)
    }

    private fun indexOfWord(draft: String, core: String, from: Int): Int? {
        var i = draft.indexOf(core, from)
        while (i >= 0) {
            val okLeft = i == 0 || !TextOps.isWordChar(draft[i - 1])
            val okRight = i + core.length >= draft.length || !TextOps.isWordChar(draft[i + core.length])
            if (okLeft && okRight) return i
            i = draft.indexOf(core, i + 1)
        }
        return null
    }

    /** [count] chars at [start] were replaced by [after] chars. */
    fun onEdit(start: Int, count: Int, after: Int) {
        if (anchors.isEmpty() || (count == 0 && after == 0)) return
        val end = start + count
        val delta = after - count
        val out = ArrayList<Anchor>(anchors.size)
        // An insertion cuts only the anchor it lands strictly inside.
        val cut = anchors.filter { if (count == 0) it.start < start && start < it.end else it.end > start && it.start < end }
        val exact = cut.isNotEmpty() && after > 0 && cut.first().start == start && cut.last().end == end
        for (a in anchors) {
            when {
                cut.any { it === a } -> if (exact && a === cut.first()) {
                    out.add(Anchor(start, start + after, a.audioStart, cut.last().audioEnd))
                }
                a.end <= start -> out.add(a)
                else -> out.add(a.copy(start = a.start + delta, end = a.end + delta))
            }
        }
        anchors = out
    }

    /** The draft span with audio times when [range] still maps to whole recognised words. */
    fun span(draft: CharSequence, range: Range): Span {
        val text = draft.subSequence(range.start, range.end).toString()
        val inside = anchors.filter { it.end > range.start && it.start < range.end }
        if (inside.isEmpty()) return Span(range.start, range.end, text)
        val wholly = inside.all { it.start >= range.start && it.end <= range.end }
        // Every word of the range must be one of the anchors, else part of it is new text.
        val words = TextOps.words(text).map { Range(it.start + range.start, it.end + range.start) }
        val covered = words.all { w -> inside.any { it.start <= w.start && w.end <= it.end } }
        if (!wholly || !covered) return Span(range.start, range.end, text)
        return Span(range.start, range.end, text, inside.first().audioStart, inside.last().audioEnd)
    }
}

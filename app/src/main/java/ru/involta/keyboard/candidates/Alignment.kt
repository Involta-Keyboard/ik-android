package ru.involta.keyboard.candidates

import ru.involta.keyboard.dictionary.Phonetics
import ru.involta.keyboard.speech.Word

/**
 * Maps re-decoded words back onto the original transcript (same rules as the stand's
 * engine/ik_engine/suggest.py): by word diff first, by time as the fallback. Token times
 * are emission times and drift in a short clip, so time alone picks up short neighbours.
 */
object Alignment {
    private val PUNCT = ".,!?;:«»\"'()…—–".toSet()

    fun key(s: String) = Phonetics.norm(s)

    /** Leading and trailing punctuation of a word, e.g. ("«", "».") for «офисе». */
    fun punct(word: String): Pair<String, String> {
        var a = 0
        var b = word.length
        while (a < b && word[a] in PUNCT) a++
        while (b > a && word[b - 1] in PUNCT) b--
        return word.substring(0, a) to word.substring(b)
    }

    fun core(word: String): String {
        val (lead, trail) = punct(word)
        return word.substring(lead.length, word.length - trail.length)
    }

    /**
     * What [hyp] put in place of ref[pos]: the matched word, the substituted run, "" when the
     * re-decode dropped it, or null when the diff cannot say (the target sits in an insertion run).
     */
    fun alignedByText(ref: List<String>, pos: Int, hyp: List<String>): String? {
        if (pos !in ref.indices) return null
        val r = ref.map(::key)
        val h = hyp.map(::key)
        // LCS table; sizes are a few words, so O(n·m) is nothing.
        val n = r.size
        val m = h.size
        val dp = Array(n + 1) { IntArray(m + 1) }
        for (i in n - 1 downTo 0) for (j in m - 1 downTo 0) {
            dp[i][j] = if (r[i] == h[j] && r[i].isNotEmpty()) dp[i + 1][j + 1] + 1 else maxOf(dp[i + 1][j], dp[i][j + 1])
        }
        // Nothing in common: the re-decode is too degraded to say which word stands where.
        if (dp[0][0] == 0 && n > 1) return null
        // Walk the matches; between two anchors lies a gap ref[i1,i2) ↔ hyp[j1,j2).
        var i = 0
        var j = 0
        var gi = 0
        var gj = 0
        while (i < n && j < m) {
            if (r[i] == h[j] && r[i].isNotEmpty() && dp[i][j] == dp[i + 1][j + 1] + 1) {
                gapAnswer(pos, gi, i, gj, j, hyp)?.let { return it }
                if (i == pos) return hyp[j]
                i++; j++
                gi = i; gj = j
            } else if (dp[i + 1][j] >= dp[i][j + 1]) {
                i++
            } else {
                j++
            }
        }
        return gapAnswer(pos, gi, n, gj, m, hyp)
    }

    private fun gapAnswer(pos: Int, i1: Int, i2: Int, j1: Int, j2: Int, hyp: List<String>): String? {
        if (pos < i1 || pos >= i2) return null
        if (j2 == j1) return ""
        if (i2 - i1 == j2 - j1) return hyp[j1 + (pos - i1)]
        return hyp.subList(j1, j2).joinToString(" ")
    }

    /**
     * Words of a re-decode belonging to [start, end): midpoint inside, else the single word with the
     * largest overlap. Padding around a slice is acoustic context, not a licence to collect neighbours.
     */
    fun alignedByTime(words: List<Word>, start: Float, end: Float): String {
        val picked = words.filter { (it.start + it.end) / 2 in start..end }
        if (picked.isNotEmpty()) return picked.joinToString(" ") { it.text }
        val best = words.maxByOrNull { overlap(it, start, end) } ?: return ""
        return if (overlap(best, start, end) > 0f) best.text else ""
    }

    private fun overlap(w: Word, start: Float, end: Float) = maxOf(0f, minOf(w.end, end) - maxOf(w.start, start))

    /**
     * Indices of transcript words whose midpoint lies in [start, end]; the tolerance applies only when
     * nothing lies strictly inside (a short neighbour's midpoint can sit right at the edge).
     */
    fun wordsInTime(words: List<Word>, start: Float, end: Float, tolerance: Float = 0.05f): List<Int> {
        fun mid(i: Int) = (words[i].start + words[i].end) / 2
        val strict = words.indices.filter { mid(it) in start..end }
        return strict.ifEmpty { words.indices.filter { mid(it) >= start - tolerance && mid(it) <= end + tolerance } }
    }

    /** Char ranges of [words] inside [text], found in order; null for a word that is not found. */
    fun charRanges(text: String, words: List<Word>): List<IntRange?> {
        var from = 0
        return words.map { w ->
            val i = text.indexOf(w.text, from)
            if (i < 0) null else { from = i + w.text.length; i until from }
        }
    }

    /** Transcript word indices covered by chars [start, end) of [text]. */
    fun wordsInChars(text: String, words: List<Word>, start: Int, end: Int): List<Int> {
        val ranges = charRanges(text, words)
        return ranges.indices.filter { k -> ranges[k]?.let { it.first < end && it.last + 1 > start } == true }
    }

    /** Re-applies the original's case pattern when a candidate differs from it only by case. */
    fun matchCase(candidate: String, like: String): String = when {
        like.isEmpty() || candidate.isEmpty() -> candidate
        like.all { !it.isLetter() || it.isUpperCase() } && like.count { it.isLetter() } > 1 -> candidate.uppercase()
        like.first().isUpperCase() -> candidate.replaceFirstChar { it.titlecase() }
        else -> candidate.replaceFirstChar { it.lowercase() }
    }
}

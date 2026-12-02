package ru.involta.keyboard.dictionary

/**
 * Spelling and sound similarity across Cyrillic and Latin (ТЗ p.15 source 03):
 * «гит хаб» ≈ «GitHub», «инволта» ≈ «Involta», «пул реквест» ≈ «pull request».
 * Both scripts are mapped to one coarse Latin key (voicing and vowel quality folded),
 * then compared with a weighted edit distance. No data files: plain rules.
 */
object Phonetics {
    private val CYR = mapOf(
        'а' to "a", 'б' to "b", 'в' to "v", 'г' to "g", 'д' to "d", 'е' to "e", 'ё' to "e",
        'ж' to "zh", 'з' to "z", 'и' to "i", 'й' to "i", 'к' to "k", 'л' to "l", 'м' to "m",
        'н' to "n", 'о' to "o", 'п' to "p", 'р' to "r", 'с' to "s", 'т' to "t", 'у' to "u",
        'ф' to "f", 'х' to "h", 'ц' to "ts", 'ч' to "ch", 'ш' to "sh", 'щ' to "sch", 'ъ' to "",
        'ы' to "y", 'ь' to "", 'э' to "e", 'ю' to "yu", 'я' to "ya",
    )

    /** Plain Cyrillic → Latin transliteration (lowercase); Latin and digits pass through. */
    fun toLatin(s: String): String {
        val lower = s.lowercase().replace("дж", "j")
        val sb = StringBuilder(lower.length + 4)
        for (c in lower) {
            val m = CYR[c]
            when {
                m != null -> sb.append(m)
                c in 'a'..'z' || c in '0'..'9' -> sb.append(c)
                else -> Unit // spaces, hyphens, punctuation: dropped, «гит хаб» = «гитхаб»
            }
        }
        return sb.toString()
    }

    /** Coarse sound key: equal keys sound alike to an ASR model, whichever script it chose. */
    fun key(s: String): String {
        var t = toLatin(s)
        // English spellings, only for Latin input: in a transliteration «тх» is two sounds, not «th».
        if (isLatin(s)) {
            t = t.replace("ph", "f").replace("ck", "k").replace("qu", "kv").replace("x", "ks")
                .replace("th", "t").replace("wh", "v").replace("w", "v").replace("ee", "i").replace("oo", "u")
        }
        val sb = StringBuilder(t.length)
        var i = 0
        while (i < t.length) {
            val c = t[i]
            val next = t.getOrNull(i + 1)
            val mapped = when (c) {
                'c' -> if (next == 'h') { i++; "ch" } else if (next == 'e' || next == 'i' || next == 'y') "s" else "k"
                'q' -> "k"
                'b' -> "p"
                'd' -> "t"
                'g' -> "k"
                'v' -> "f"
                'z' -> "s"
                'j' -> "j"
                'o' -> "a"
                'e', 'y' -> "i"
                else -> c.toString()
            }
            sb.append(mapped)
            i++
        }
        // Doubled letters are one sound.
        val out = StringBuilder(sb.length)
        for (c in sb) if (out.isEmpty() || out.last() != c) out.append(c)
        return out.toString()
    }

    private fun isVowel(c: Char) = c == 'a' || c == 'i' || c == 'u'

    /** Weighted Levenshtein: vowel↔vowel substitutions cost [VOWEL_SUB], everything else 1. */
    fun distance(a: String, b: String): Float {
        if (a == b) return 0f
        if (a.isEmpty()) return b.length.toFloat()
        if (b.isEmpty()) return a.length.toFloat()
        var prev = FloatArray(b.length + 1) { it.toFloat() }
        var cur = FloatArray(b.length + 1)
        for (i in 1..a.length) {
            cur[0] = i.toFloat()
            for (j in 1..b.length) {
                val ca = a[i - 1]
                val cb = b[j - 1]
                val sub = when {
                    ca == cb -> 0f
                    isVowel(ca) && isVowel(cb) -> VOWEL_SUB
                    else -> 1f
                }
                cur[j] = minOf(prev[j] + 1f, cur[j - 1] + 1f, prev[j - 1] + sub)
            }
            val t = prev; prev = cur; cur = t
        }
        return prev[b.length]
    }

    /** 1 = same sound key, 0 = nothing in common. */
    fun similarityOfKeys(ka: String, kb: String): Float {
        val n = maxOf(ka.length, kb.length)
        if (n == 0) return 1f
        return 1f - distance(ka, kb) / n
    }

    fun similarity(a: String, b: String) = similarityOfKeys(key(a), key(b))

    /** Plain spelling similarity on lowercase letters (ё = е), for same-script near misses. */
    fun spelling(a: String, b: String): Float {
        val x = norm(a)
        val y = norm(b)
        val n = maxOf(x.length, y.length)
        if (n == 0) return 1f
        return 1f - plainDistance(x, y).toFloat() / n
    }

    fun norm(s: String) = s.lowercase().replace('ё', 'е').filter { it.isLetterOrDigit() }

    private fun plainDistance(a: String, b: String): Int {
        var prev = IntArray(b.length + 1) { it }
        var cur = IntArray(b.length + 1)
        for (i in 1..a.length) {
            cur[0] = i
            for (j in 1..b.length) {
                cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            }
            val t = prev; prev = cur; cur = t
        }
        return prev[b.length]
    }

    fun isLatin(s: String) = s.any { it in 'a'..'z' || it in 'A'..'Z' }
    fun isCyrillic(s: String) = s.any { it in 'а'..'я' || it in 'А'..'Я' || it == 'ё' || it == 'Ё' }

    const val VOWEL_SUB = 0.4f
}

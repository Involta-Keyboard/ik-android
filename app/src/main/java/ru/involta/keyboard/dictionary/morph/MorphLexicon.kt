package ru.involta.keyboard.dictionary.morph

import java.io.File
import java.nio.ByteBuffer
import java.util.Locale

/**
 * Russian inflection lookup over the unmodified pymorphy3 OpenCorpora dictionary files
 * (see [MorphData]). Dictionary words only: unknown words get no forms (no suffix prediction).
 *
 * `words.dawg` and `paradigms.array` are memory-mapped; only the suffix table (~16k short
 * strings) lives on the heap. Files are opened on first use. Thread-safe after loading.
 *
 * All results are lowercase and spelled as the dictionary spells them (with «ё»);
 * use [matchCase] to carry the input's capitalisation over.
 */
class MorphLexicon(private val dir: File) {

    private class Data(
        val words: BytesDawg,
        val paradigms: ByteBuffer,
        val paradigmOffsets: IntArray,
        val suffixes: Array<String>,
        val prefixes: Array<String>,
    )

    private val data: Data by lazy { load(dir) }

    /** Opens the files now instead of on the first lookup (call off the main thread). */
    fun preload() { data }

    fun isKnown(word: String): Boolean {
        val key = normalize(word) ?: return false
        return data.words.similarItems(key, SUBSTITUTES).isNotEmpty()
    }

    /** Normal forms of every lexeme [word] belongs to, in dictionary order. */
    fun lemmas(word: String): List<String> = lexemes(word).map { it.first() }.distinct()

    /** Distinct forms of all lexemes of [word]: each lexeme in paradigm order, lemma first. */
    fun forms(word: String, limit: Int = 24): List<String> {
        if (limit <= 0) return emptyList()
        val out = LinkedHashSet<String>()
        for (lexeme in lexemes(word)) {
            for (f in lexeme) {
                out.add(f)
                if (out.size >= limit) return out.toList()
            }
        }
        return out.toList()
    }

    private fun lexemes(word: String): List<List<String>> {
        val key = normalize(word) ?: return emptyList()
        val d = data
        val seen = HashSet<String>()
        val res = ArrayList<List<String>>()
        for ((fixedWord, payloads) in d.words.similarItems(key, SUBSTITUTES)) {
            for (p in payloads) {
                if (p.size < 4) continue
                val paraId = ((p[0].toInt() and 0xFF) shl 8) or (p[1].toInt() and 0xFF)
                val idx = ((p[2].toInt() and 0xFF) shl 8) or (p[3].toInt() and 0xFF)
                if (paraId >= d.paradigmOffsets.size) continue
                val base = d.paradigmOffsets[paraId]
                val n = d.paradigms.getShort(base - 2).toInt().and(0xFFFF) / 3
                if (idx >= n) continue
                fun at(i: Int) = d.paradigms.getShort(base + 2 * i).toInt() and 0xFFFF
                val prefix = d.prefixes[at(2 * n + idx)]
                val suffix = d.suffixes[at(idx)]
                if (fixedWord.length < prefix.length + suffix.length) continue
                val stem = fixedWord.substring(prefix.length, fixedWord.length - suffix.length)
                if (!seen.add("$paraId:$stem")) continue
                res.add(List(n) { i -> d.prefixes[at(2 * n + i)] + stem + d.suffixes[at(i)] })
            }
        }
        return res
    }

    companion object {
        /** Files [MorphLexicon] needs in its directory (basenames, see [MorphData.entries]). */
        val FILES: List<String> = listOf("meta.json", "paradigms.array", "suffixes.json", "words.dawg")

        /** pymorphy3 `lang/ru/config.py` CHAR_SUBSTITUTES: an input «е» may be a stored «ё». */
        private val SUBSTITUTES = mapOf('е' to 'ё')

        private val RU = Locale.ROOT

        private fun normalize(word: String): String? {
            val w = word.trim().lowercase(RU)
            return w.ifEmpty { null }
        }

        /** Applies [pattern]'s capitalisation (UPPER, Title or lower) to [form]. */
        fun matchCase(pattern: String, form: String): String = when {
            pattern.isEmpty() || !pattern[0].isUpperCase() -> form
            pattern.length > 1 && pattern.all { !it.isLetter() || it.isUpperCase() } -> form.uppercase(RU)
            else -> form.replaceFirstChar { it.titlecase(RU) }
        }

        private fun load(dir: File): Data {
            val meta = MiniJson.parse(File(dir, "meta.json").readText()) as List<*>
            val metaMap = meta.associate { (it as List<*>)[0] as String to it[1] }
            val format = metaMap["format_version"] as? String
            require(format?.substringBefore('.') == "2") { "unsupported pymorphy dictionary format $format" }
            val options = metaMap["compile_options"] as? Map<*, *>
            val prefixes = (options?.get("paradigm_prefixes") as? List<*>)?.map { it as String }
                ?: error("meta.json has no compile_options.paradigm_prefixes")

            val suffixes = (MiniJson.parse(File(dir, "suffixes.json").readText()) as List<*>)
                .map { it as String }.toTypedArray()

            val para = mapLittleEndian(File(dir, "paradigms.array"))
            val count = para.getShort(0).toInt() and 0xFFFF
            val offsets = IntArray(count)
            var pos = 2
            for (i in 0 until count) {
                val len = para.getShort(pos).toInt() and 0xFFFF
                offsets[i] = pos + 2
                pos += 2 + 2 * len
            }
            require(pos == para.capacity()) { "paradigms.array: parsed $pos of ${para.capacity()} bytes" }

            return Data(
                words = BytesDawg.open(File(dir, "words.dawg")),
                paradigms = para,
                paradigmOffsets = offsets,
                suffixes = suffixes,
                prefixes = prefixes.toTypedArray(),
            )
        }
    }
}

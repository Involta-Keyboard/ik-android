package ru.involta.keyboard.dictionary

/**
 * JSON import/export of the personal dictionary (ТЗ p.14). A small self-contained codec,
 * so the format is unit-tested on the JVM (android's org.json is a stub there).
 * The journal is never exported: it is private working data.
 */
object DictionaryJson {
    const val FORMAT = "ik-dictionary"
    const val VERSION = 1

    fun export(words: List<LexWord>, rules: List<Rule>, settings: DictionarySettings): String {
        val root = linkedMapOf<String, Any?>(
            "format" to FORMAT,
            "version" to VERSION,
            "globalWeight" to settings.globalWeight.toDouble(),
            "words" to words.map {
                linkedMapOf(
                    "canonical" to it.canonical, "language" to it.language, "type" to it.type.name,
                    "pronunciation" to it.pronunciation, "weight" to it.weight.toDouble(),
                    "confirmations" to it.confirmations, "enabled" to it.enabled,
                )
            },
            "rules" to rules.map {
                linkedMapOf(
                    "heard" to it.heard, "correct" to it.correct, "contexts" to it.contexts,
                    "negatives" to it.negatives, "weight" to it.weight.toDouble(), "mode" to it.mode.name,
                    "confirmations" to it.confirmations, "undos" to it.undos, "enabled" to it.enabled,
                )
            },
        )
        return Json.write(root)
    }

    data class Imported(val words: List<LexWord>, val rules: List<Rule>, val globalWeight: Float?)

    /** Throws IllegalArgumentException on anything that is not our format. */
    fun import(text: String): Imported {
        val root = Json.parse(text) as? Map<*, *> ?: throw IllegalArgumentException("not a JSON object")
        require(root["format"] == FORMAT) { "unknown format ${root["format"]}" }
        val words = (root["words"] as? List<*>).orEmpty().mapNotNull { o ->
            val m = o as? Map<*, *> ?: return@mapNotNull null
            val canonical = (m["canonical"] as? String)?.trim().orEmpty()
            if (canonical.isEmpty()) return@mapNotNull null
            LexWord(
                canonical = canonical,
                language = m["language"] as? String ?: "ru",
                type = WordType.of(m["type"] as? String),
                pronunciation = m["pronunciation"] as? String ?: "",
                weight = num(m["weight"], 1.0).toFloat().coerceIn(0f, MAX_WEIGHT),
                confirmations = num(m["confirmations"], 0.0).toInt().coerceAtLeast(0),
                enabled = m["enabled"] as? Boolean ?: true,
            )
        }
        val rules = (root["rules"] as? List<*>).orEmpty().mapNotNull { o ->
            val m = o as? Map<*, *> ?: return@mapNotNull null
            val heard = (m["heard"] as? String)?.trim().orEmpty()
            val correct = (m["correct"] as? String)?.trim().orEmpty()
            if (heard.isEmpty() || correct.isEmpty()) return@mapNotNull null
            Rule(
                heard = heard, correct = correct,
                contexts = strings(m["contexts"]), negatives = strings(m["negatives"]),
                weight = num(m["weight"], 1.0).toFloat().coerceIn(0f, MAX_WEIGHT),
                mode = RuleMode.of(m["mode"] as? String),
                confirmations = num(m["confirmations"], 0.0).toInt().coerceAtLeast(0),
                undos = num(m["undos"], 0.0).toInt().coerceAtLeast(0),
                enabled = m["enabled"] as? Boolean ?: true,
            )
        }
        val gw = (root["globalWeight"] as? Number)?.toFloat()?.coerceIn(0f, MAX_WEIGHT)
        return Imported(words, rules, gw)
    }

    private fun num(o: Any?, d: Double) = (o as? Number)?.toDouble() ?: d
    private fun strings(o: Any?) = (o as? List<*>).orEmpty().filterIsInstance<String>()

    const val MAX_WEIGHT = 10f
}

/** Minimal JSON: objects → LinkedHashMap, arrays → List, numbers → Double/Long, plus String/Boolean/null. */
internal object Json {
    fun write(v: Any?): String = StringBuilder().also { write(it, v) }.toString()

    private fun write(sb: StringBuilder, v: Any?) {
        when (v) {
            null -> sb.append("null")
            is String -> str(sb, v)
            is Boolean -> sb.append(v)
            is Int, is Long -> sb.append(v)
            is Float, is Double -> {
                val d = (v as Number).toDouble()
                require(d.isFinite()) { "non-finite number" }
                if (d == Math.rint(d) && kotlin.math.abs(d) < 1e15) sb.append(d.toLong()) else sb.append(d)
            }
            is Map<*, *> -> {
                sb.append('{')
                var first = true
                for ((k, x) in v) {
                    if (!first) sb.append(',')
                    first = false
                    str(sb, k.toString()); sb.append(':'); write(sb, x)
                }
                sb.append('}')
            }
            is Iterable<*> -> {
                sb.append('[')
                var first = true
                for (x in v) {
                    if (!first) sb.append(',')
                    first = false
                    write(sb, x)
                }
                sb.append(']')
            }
            else -> str(sb, v.toString())
        }
    }

    private fun str(sb: StringBuilder, s: String) {
        sb.append('"')
        for (c in s) when {
            c == '"' -> sb.append("\\\"")
            c == '\\' -> sb.append("\\\\")
            c == '\n' -> sb.append("\\n")
            c == '\r' -> sb.append("\\r")
            c == '\t' -> sb.append("\\t")
            c < ' ' -> sb.append("\\u%04x".format(c.code))
            else -> sb.append(c)
        }
        sb.append('"')
    }

    fun parse(text: String): Any? {
        val p = Parser(text)
        val v = p.value()
        p.ws()
        require(p.i == text.length) { "trailing data at ${p.i}" }
        return v
    }

    private class Parser(val s: String) {
        var i = 0

        fun ws() { while (i < s.length && s[i].isWhitespace()) i++ }

        fun value(): Any? {
            ws()
            require(i < s.length) { "unexpected end" }
            return when (val c = s[i]) {
                '{' -> obj()
                '[' -> arr()
                '"' -> string()
                't' -> lit("true", true)
                'f' -> lit("false", false)
                'n' -> lit("null", null)
                else -> if (c == '-' || c.isDigit()) number() else throw IllegalArgumentException("bad char '$c' at $i")
            }
        }

        private fun lit(word: String, v: Any?): Any? {
            require(s.startsWith(word, i)) { "bad literal at $i" }
            i += word.length
            return v
        }

        private fun obj(): Map<String, Any?> {
            val m = LinkedHashMap<String, Any?>()
            i++
            ws()
            if (s.getOrNull(i) == '}') { i++; return m }
            while (true) {
                ws()
                require(s.getOrNull(i) == '"') { "key expected at $i" }
                val k = string()
                ws()
                require(s.getOrNull(i) == ':') { "':' expected at $i" }
                i++
                m[k] = value()
                ws()
                when (s.getOrNull(i)) {
                    ',' -> i++
                    '}' -> { i++; return m }
                    else -> throw IllegalArgumentException("',' or '}' expected at $i")
                }
            }
        }

        private fun arr(): List<Any?> {
            val l = ArrayList<Any?>()
            i++
            ws()
            if (s.getOrNull(i) == ']') { i++; return l }
            while (true) {
                l.add(value())
                ws()
                when (s.getOrNull(i)) {
                    ',' -> i++
                    ']' -> { i++; return l }
                    else -> throw IllegalArgumentException("',' or ']' expected at $i")
                }
            }
        }

        private fun string(): String {
            i++
            val sb = StringBuilder()
            while (true) {
                require(i < s.length) { "unterminated string" }
                val c = s[i++]
                when (c) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        when (val e = s[i++]) {
                            'n' -> sb.append('\n'); 't' -> sb.append('\t'); 'r' -> sb.append('\r')
                            'b' -> sb.append('\b'); 'f' -> sb.append('\u000c')
                            'u' -> { sb.append(s.substring(i, i + 4).toInt(16).toChar()); i += 4 }
                            else -> sb.append(e)
                        }
                    }
                    else -> sb.append(c)
                }
            }
        }

        private fun number(): Number {
            val start = i
            while (i < s.length && (s[i].isDigit() || s[i] in "+-.eE")) i++
            val t = s.substring(start, i)
            return if (t.any { it == '.' || it == 'e' || it == 'E' }) t.toDouble() else t.toLong()
        }
    }
}

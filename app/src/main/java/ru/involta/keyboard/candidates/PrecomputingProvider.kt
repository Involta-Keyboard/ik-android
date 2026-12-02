package ru.involta.keyboard.candidates

import ru.involta.keyboard.dictionary.CaseModel
import ru.involta.keyboard.dictionary.FormLookup
import ru.involta.keyboard.dictionary.LexiconSnapshot
import ru.involta.keyboard.dictionary.Phonetics
import ru.involta.keyboard.dictionary.RuleMode
import ru.involta.keyboard.dictionary.WordType
import ru.involta.keyboard.speech.Word
import java.util.concurrent.Executor

/** Re-decoding access to the loaded ASR model. Decodes run on [submit]'s thread, never on a touch. */
interface Redecoder {
    val supportsHotwords: Boolean

    /** Queues [task] on the ASR worker, so it interleaves with dictation instead of competing with it. */
    fun submit(task: Runnable)

    /** Worker thread only. Word times are relative to the first sample. */
    fun decode(samples: FloatArray, sampleRate: Int, hotwords: List<String>): List<Word>
}

/** A conditional autoreplacement the editor may apply (rule past its threshold, context matched). */
data class AutoFix(val wordStart: Int, val wordEnd: Int, val replacement: String, val ruleId: Long)

/** Optional extension next to [CandidateProvider]: not part of the seam yet. */
interface AutoReplacer {
    fun autoReplacements(sessionId: String): List<AutoFix>
}

/** Per-source timing of the precompute, for logs and the benchmark. */
class PrecomputeStats {
    @Volatile var lexicalMs = 0L
    @Volatile var wholePassMs = 0L
    @Volatile var sliceMs = 0L
    @Volatile var slices = 0
    @Volatile var caseModelMs = 0L
    @Volatile var doneAtMs = 0L
    override fun toString() = "lexical=${lexicalMs}ms wholePass=${wholePassMs}ms slices=$slices/${sliceMs}ms caseModel=${caseModelMs}ms"
}

/**
 * The drum's candidate sources (ТЗ p.15) behind [CandidateProvider]:
 * 02 re-decode (padded slices of likely-wrong words, and one whole pass biased by the personal
 * dictionary), 03 lexicon (case, personal words, rules, sound-alike and transliteration, morphology),
 * 04 ranking (feature ranker, optional case model). 01 n-best is absent: the runtime has none.
 *
 * Everything heavy happens after [prepare] in the background; [candidatesFor] only merges what is
 * ready with cheap lexicon rows, so it returns in well under the 100 ms drum budget.
 */
class PrecomputingProvider(
    private val snapshot: () -> LexiconSnapshot,
    private val redecoder: Redecoder?,
    private val forms: () -> FormLookup,
    private val caseModel: () -> CaseModel,
    private val cpu: Executor,
    private val log: (String) -> Unit = {},
) : CandidateProvider, AutoReplacer {

    /** Keeps the transcript and, until [close], the audio; not the [CandidateSession] itself, so close really drops the PCM. */
    inner class State(session: CandidateSession, val lex: LexiconSnapshot) {
        val sessionId = session.sessionId
        val transcriptText = session.transcript.text
        val sampleRate = session.sampleRate
        val words: List<Word> = session.transcript.words
        val texts = words.map { it.text }
        private val pools = Array(words.size) { LinkedHashMap<String, Evidence>() }
        @Volatile var wholePass: List<Word>? = null
        @Volatile var closed = false
        @Volatile var pcm: FloatArray? = session.pcm
        val stats = PrecomputeStats()

        fun evidence(i: Int, text: String): Evidence = pools[i].getOrPut(text) { Evidence(text) }

        fun <T> withPool(i: Int, f: (MutableMap<String, Evidence>) -> T): T = synchronized(pools[i]) { f(pools[i]) }

        fun poolCopy(i: Int): List<Evidence> = synchronized(pools[i]) { pools[i].values.toList() }
    }

    @Volatile private var current: State? = null

    /** Recent sessions, closed ones included (without audio): the edit log commits after close. */
    private val sessions = object : LinkedHashMap<String, State>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, State>?) = size > KEPT_SESSIONS
    }
    private val policy = object : LinkedHashMap<String, Boolean>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Boolean>?) = size > KEPT_SESSIONS * 4
    }

    fun state(sessionId: String): State? = synchronized(sessions) { sessions[sessionId] }

    /** True only for sessions prepared with learning allowed (unknown sessions: false). */
    fun learningAllowed(sessionId: String) = synchronized(policy) { policy[sessionId] } == true

    private val closedIds = java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap<String, Boolean>())

    override fun prepare(session: CandidateSession) {
        synchronized(policy) { policy[session.sessionId] = session.learningAllowed }
        current?.let { if (it.sessionId != session.sessionId) it.closed = true }
        cpu.execute {
            if (session.sessionId in closedIds) return@execute
            val st = State(session, snapshot())
            synchronized(sessions) { sessions[session.sessionId] = st }
            current = st
            val t0 = System.nanoTime()
            for (i in st.words.indices) {
                if (st.closed) return@execute
                st.withPool(i) { addLexical(st, i) }
            }
            st.stats.lexicalMs = (System.nanoTime() - t0) / 1_000_000
            runCaseModel(st)
            scheduleRedecode(st)
        }
    }

    override fun close(sessionId: String) {
        if (closedIds.size > 64) closedIds.clear()
        closedIds.add(sessionId)
        val st = state(sessionId) ?: return
        st.closed = true
        st.pcm = null
        if (current === st) current = null
    }

    // --- UI thread -----------------------------------------------------------------------

    override fun candidatesFor(span: Span, draft: String): List<Candidate> {
        val st = current
        val text = span.text
        if (text.isBlank()) return listOf(Candidate(text, setOf("current"), 0f))
        val idx = if (st == null) emptyList() else spanWords(st, span, draft)
        val pool = LinkedHashMap<String, Evidence>()
        val (lead, trail) = Alignment.punct(text)
        val core = Alignment.core(text)
        if (st != null && idx.size == 1) {
            val i = idx[0]
            val sameWord = Alignment.key(st.texts[i]) == Alignment.key(text)
            for (e in st.poolCopy(i)) {
                if (!sameWord && e.sources.all { it == "case" || it == "morph" }) continue
                pool[e.text] = e
            }
        }
        if (st != null && idx.size > 1) {
            st.wholePass?.let { wp ->
                val a = Alignment.core(Alignment.alignedByTime(wp, st.words[idx.first()].start, st.words[idx.last()].end))
                if (a.isNotEmpty()) pool.getOrPut(lead + a + trail) { Evidence(lead + a + trail) }.apply { add("asr:hotwords"); asrVotes++ }
            }
        }
        // Cheap lexicon rows for exactly what is on screen (edited text, ranges, no audio).
        val lex = st?.lex ?: snapshot()
        val ctx = contextWords(draft, span.start, span.end)
        val sentenceStart = isSentenceStart(draft, span.start)
        lexical(lex, core, lead, trail, ctx, sentenceStart) { t -> pool.getOrPut(t) { Evidence(t) } }
        return Ranker.rank(text, pool.values)
    }

    private fun spanWords(st: State, span: Span, draft: String): List<Int> {
        val a = span.audioStart
        val b = span.audioEnd
        if (a != null && b != null) return Alignment.wordsInTime(st.words, a, b)
        if (draft == st.transcriptText) return Alignment.wordsInChars(draft, st.words, span.start, span.end)
        return emptyList()
    }

    // --- Source 03: lexicon ---------------------------------------------------------------

    private fun addLexical(st: State, i: Int) {
        val w = st.texts[i]
        val (lead, trail) = Alignment.punct(w)
        val core = Alignment.core(w)
        val ctx = (maxOf(0, i - CONTEXT) until minOf(st.words.size, i + CONTEXT + 1)).filter { it != i }.map { Alignment.core(st.texts[it]) }
        val sentenceStart = i == 0 || st.texts[i - 1].trimEnd().lastOrNull() in SENTENCE_END
        lexical(st.lex, core, lead, trail, ctx, sentenceStart) { t -> st.evidence(i, t) }
    }

    /** Case, dictionary words, rules and morphology for one word or phrase. Cheap: called on the UI thread too. */
    private fun lexical(
        lex: LexiconSnapshot, core: String, lead: String, trail: String, ctx: List<String>, sentenceStart: Boolean,
        ev: (String) -> Evidence,
    ) {
        if (core.isEmpty()) return
        val gw = lex.settings.globalWeight
        // Case variants; never applied automatically (ТЗ p.14 «Омонимы»).
        val lower = core.lowercase()
        val title = lower.replaceFirstChar { it.titlecase() }
        for (v in listOf(title, lower)) if (v != core) ev(lead + v + trail).apply { add("case"); case = true }

        for (m in lex.matchWords(core)) {
            val t = lead + m.word.canonical + trail
            ev(t).apply {
                add("dict")
                dict = maxOf(dict, m.word.weight * gw * m.similarity)
            }
        }
        for (m in lex.matchRules(core, ctx)) {
            val r = m.rule
            // Homonyms: a case-only rule seen negative in this context is not offered at all.
            if (r.caseOnly && m.contextScore < 0f) continue
            val t = lead + (if (sentenceStart && !r.caseOnly) r.correct.replaceFirstChar { it.titlecase() } else r.correct) + trail
            val trust = (r.confirmations - 2 * r.undos).coerceAtLeast(0) / (r.confirmations + 1f)
            ev(t).apply {
                add(if (r.mode == RuleMode.CONDITIONAL_AUTO) "rule:auto" else "rule")
                rule = maxOf(rule, r.weight * gw * m.similarity * (1f + 0.5f * m.contextScore) * (0.5f + trust))
            }
        }
        if (!core.contains(' ')) {
            val fl = forms()
            val near = fl.forms(core).asSequence()
                .filter { Phonetics.norm(it) != Phonetics.norm(core) }
                .sortedBy { -Phonetics.spelling(it, core) }
                .take(MORPH_ROWS)
            for (f in near) ev(lead + Alignment.matchCase(f, core) + trail).apply { add("morph"); morph = true }
        }
    }

    // --- Source 04: optional case model ---------------------------------------------------

    private fun runCaseModel(st: State) {
        if (!st.lex.settings.caseModelEnabled) return
        val model = caseModel()
        val t0 = System.nanoTime()
        for (i in st.words.indices) {
            if (st.closed) return
            val core = Alignment.core(st.texts[i])
            if (!caseAmbiguous(st, i, core)) continue
            val variants = listOf(core, if (core.first().isUpperCase()) core.lowercase() else core.replaceFirstChar { it.titlecase() })
            val scores = runCatching { model.score(st.words.map { Alignment.core(it.text) }, i, variants) }.getOrNull() ?: continue
            val (lead, trail) = Alignment.punct(st.texts[i])
            st.withPool(i) { st.evidence(i, lead + variants[1] + trail).apply { add("model:case"); caseModel = scores[1] - scores[0] } }
        }
        st.stats.caseModelMs = (System.nanoTime() - t0) / 1_000_000
    }

    /** Only words where case changes meaning are worth a model call: names in the dictionary, case rules, mid-sentence capitals. */
    private fun caseAmbiguous(st: State, i: Int, core: String): Boolean {
        if (core.length < 3 || !core.first().isLetter()) return false
        val sentenceStart = i == 0 || st.texts[i - 1].trimEnd().lastOrNull() in SENTENCE_END
        if (sentenceStart) return false
        if (core.first().isUpperCase()) return true
        return st.lex.words.any { it.word.type == WordType.NAME && Phonetics.norm(it.word.canonical) == Phonetics.norm(core) } ||
            st.lex.rules.any { it.rule.caseOnly && it.heardNorm == Phonetics.norm(core) }
    }

    // --- Source 02: re-decode -------------------------------------------------------------

    /**
     * Decodes are chained, not queued: each step submits the next when it finishes, so a new
     * dictation waits behind at most one short step (one slice or one ≤20 s window), never the backlog.
     */
    private fun scheduleRedecode(st: State) {
        val rd = redecoder ?: return
        if (st.words.isEmpty()) return
        val hotwords = if (rd.supportsHotwords) st.lex.hotwords() else emptyList()
        val steps = ArrayDeque<() -> Unit>()
        if (hotwords.isNotEmpty()) {
            val parts = ArrayList<Word>()
            val t0 = LongArray(1)
            val windows = chunks(st.words, (st.pcm?.size ?: 0).toFloat() / st.sampleRate)
            for ((k, w) in windows.withIndex()) steps.add {
                if (k == 0) t0[0] = System.nanoTime()
                parts += wholeWindow(st, rd, w.first, w.second, hotwords)
                if (k == windows.lastIndex) {
                    alignWhole(st, parts, hotwords)
                    st.stats.wholePassMs = (System.nanoTime() - t0[0]) / 1_000_000
                }
            }
        }
        for (i in priorityOrder(st).take(MAX_SLICE_WORDS)) steps.add { slice(st, rd, i, hotwords) }
        steps.add { st.stats.doneAtMs = System.currentTimeMillis(); log("precompute ${st.sessionId}: ${st.stats}") }
        fun pump() {
            val step = steps.removeFirstOrNull() ?: return
            rd.submit {
                if (st.closed) return@submit
                runCatching(step).onFailure { log("precompute step: $it") }
                pump()
            }
        }
        pump()
    }

    /** Likely-wrong words first: short ones, names/terms/numbers, dictionary look-alikes, rushed words, words by long pauses. */
    fun priorityOrder(st: State): List<Int> {
        val n = st.words.size
        fun score(i: Int): Float {
            val w = st.words[i]
            val core = Alignment.core(w.text)
            var s = 0f
            if (core.length <= 3) s += 2f
            if (core.any { it.isDigit() } || Phonetics.isLatin(core)) s += 1.5f
            val sentenceStart = i == 0 || st.texts[i - 1].trimEnd().lastOrNull() in SENTENCE_END
            if (!sentenceStart && core.firstOrNull()?.isUpperCase() == true) s += 1.5f
            if (st.lex.matchWords(core).isNotEmpty() || st.lex.matchRules(core, emptyList()).isNotEmpty()) s += 2f
            if (w.end - w.start < RUSHED_SECONDS_PER_CHAR * core.length) s += 1f
            val gapBefore = if (i > 0) w.start - st.words[i - 1].end else 0f
            val gapAfter = if (i < n - 1) st.words[i + 1].start - w.end else 0f
            if (gapBefore > SEAM_PAUSE || gapAfter > SEAM_PAUSE) s += 1f
            return s
        }
        return (0 until n).sortedWith(compareByDescending<Int> { score(it) }.thenBy { it })
    }

    private fun slice(st: State, rd: Redecoder, i: Int, hotwords: List<String>) {
        val pcm = st.pcm ?: return
        val rate = st.sampleRate
        val t0 = System.nanoTime()
        val target = st.words[i]
        val a = maxOf(0f, target.start - PAD_SECONDS)
        val b = minOf(pcm.size.toFloat() / rate, target.end + PAD_SECONDS)
        val from = (a * rate).toInt().coerceIn(0, pcm.size)
        val to = (b * rate).toInt().coerceIn(from, pcm.size)
        if (to - from < rate / 10) return
        val hyp = runCatching { rd.decode(pcm.copyOfRange(from, to), rate, hotwords) }.getOrElse { log("slice $i: $it"); return }
        val ctxIdx = st.words.indices.filter { val m = (st.words[it].start + st.words[it].end) / 2; m in a..b }
        val ref = ctxIdx.map { st.texts[it] }
        val hypTexts = hyp.map { it.text }
        val pos = ctxIdx.indexOf(i)
        var text = if (pos >= 0) Alignment.alignedByText(ref, pos, hypTexts) else null
        if (text == null) text = Alignment.alignedByTime(hyp.map { Word(it.text, it.start + a, it.end + a) }, target.start, target.end)
        addAsr(st, i, text, "asr:slice", hotwords)
        // The same decode also re-heard the neighbours; words cut by the slice edges are not trusted.
        for ((k, j) in ctxIdx.withIndex()) {
            if (j == i || st.words[j].start < a + EDGE_SECONDS || st.words[j].end > b - EDGE_SECONDS) continue
            Alignment.alignedByText(ref, k, hypTexts)?.let { addAsr(st, j, it, "asr:slice", hotwords) }
        }
        st.stats.slices++
        st.stats.sliceMs += (System.nanoTime() - t0) / 1_000_000
    }

    private fun wholeWindow(st: State, rd: Redecoder, s: Float, e: Float, hotwords: List<String>): List<Word> {
        val pcm = st.pcm ?: return emptyList()
        val rate = st.sampleRate
        val from = (s * rate).toInt().coerceIn(0, pcm.size)
        val to = (e * rate).toInt().coerceIn(from, pcm.size)
        if (to - from < rate / 10) return emptyList()
        return rd.decode(pcm.copyOfRange(from, to), rate, hotwords).map { Word(it.text, it.start + s, it.end + s) }
    }

    private fun alignWhole(st: State, out: List<Word>, hotwords: List<String>) {
        st.wholePass = out
        val hypTexts = out.map { it.text }
        for (i in st.words.indices) {
            val text = Alignment.alignedByText(st.texts, i, hypTexts) ?: continue
            addAsr(st, i, text, "asr:hotwords", hotwords)
        }
    }

    /** Splits long audio at the widest pauses so no window exceeds [WHOLE_PASS_WINDOW] seconds. */
    fun chunks(words: List<Word>, total: Float): List<Pair<Float, Float>> {
        if (total <= WHOLE_PASS_WINDOW || words.isEmpty()) return listOf(0f to total)
        val out = ArrayList<Pair<Float, Float>>()
        var start = 0f
        var k = 0
        while (start < total) {
            if (total - start <= WHOLE_PASS_WINDOW) { out.add(start to total); break }
            // Cut in the widest gap between words that ends the window inside the limit.
            var best = -1
            var bestGap = -1f
            while (k < words.size - 1 && words[k + 1].start <= start + WHOLE_PASS_WINDOW) {
                val gap = words[k + 1].start - words[k].end
                if (words[k].end > start && gap >= bestGap) { bestGap = gap; best = k }
                k++
            }
            val cut = if (best >= 0) (words[best].end + words[best + 1].start) / 2 else start + WHOLE_PASS_WINDOW
            out.add(start to cut)
            start = cut
        }
        return out
    }

    private fun addAsr(st: State, i: Int, aligned: String, source: String, hotwords: List<String>) {
        val target = st.texts[i]
        val tCore = Alignment.core(target)
        var c = Alignment.core(aligned)
        if (c.isEmpty()) return // the re-decode dropped the word: no alternative, not a deletion hint
        if (c == tCore) return
        if (c.lowercase() == tCore.lowercase()) {
            // A slice starts a new "sentence", so its first word comes capitalised: only trust a
            // case change that the personal dictionary biased towards.
            if (hotwords.none { it == c }) return
        }
        if (c.length > 1 && c.first().isUpperCase() && tCore.first().isLowerCase() && hotwords.none { c.startsWith(it) || it.startsWith(c) }) {
            c = c.replaceFirstChar { it.lowercase() }
            if (c == tCore) return
        }
        // A degraded clip can put an unrelated word here; only sound-alikes or dictionary-biased words count.
        if (hotwords.none { it == c } && Phonetics.similarity(c, tCore) < ASR_MIN_SIMILARITY) return
        val (lead, trail) = Alignment.punct(target)
        st.withPool(i) { st.evidence(i, lead + c + trail).apply { add(source); asrVotes++ } }
    }

    // --- Autoreplace ---------------------------------------------------------------------

    override fun autoReplacements(sessionId: String): List<AutoFix> {
        val st = state(sessionId) ?: return emptyList()
        val out = ArrayList<AutoFix>()
        for (i in st.words.indices) {
            val core = Alignment.core(st.texts[i])
            val ctx = (maxOf(0, i - CONTEXT) until minOf(st.words.size, i + CONTEXT + 1)).filter { it != i }.map { Alignment.core(st.texts[it]) }
            val hit = st.lex.matchRules(core, ctx)
                .filter { it.exact && it.rule.mode == RuleMode.CONDITIONAL_AUTO && !it.rule.caseOnly && it.contextScore > 0f }
                .maxByOrNull { it.rule.weight } ?: continue
            out.add(AutoFix(i, i + 1, hit.rule.correct, hit.rule.id))
        }
        return out
    }

    companion object {
        const val PAD_SECONDS = 0.6f
        const val EDGE_SECONDS = 0.15f
        const val ASR_MIN_SIMILARITY = 0.4f
        const val KEPT_SESSIONS = 4
        const val MAX_SLICE_WORDS = 24
        const val WHOLE_PASS_WINDOW = 20f
        const val CONTEXT = 3
        const val MORPH_ROWS = 2
        const val SEAM_PAUSE = 0.5f
        const val RUSHED_SECONDS_PER_CHAR = 0.03f
        private val SENTENCE_END = setOf('.', '!', '?', '…')

        fun contextWords(draft: String, start: Int, end: Int): List<String> {
            val before = draft.substring(0, start.coerceIn(0, draft.length)).split(' ', '\n').filter { it.isNotBlank() }.takeLast(CONTEXT)
            val after = draft.substring(end.coerceIn(0, draft.length)).split(' ', '\n').filter { it.isNotBlank() }.take(CONTEXT)
            return (before + after).map { Alignment.core(it) }
        }

        fun isSentenceStart(draft: String, start: Int): Boolean {
            val before = draft.substring(0, start.coerceIn(0, draft.length)).trimEnd()
            return before.isEmpty() || before.last() in SENTENCE_END
        }
    }
}

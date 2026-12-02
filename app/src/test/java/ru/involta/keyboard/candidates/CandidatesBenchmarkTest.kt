package ru.involta.keyboard.candidates

import ru.involta.keyboard.dictionary.CaseModel
import ru.involta.keyboard.dictionary.DictionaryRepository
import ru.involta.keyboard.dictionary.FormLookup
import ru.involta.keyboard.dictionary.LexWord
import ru.involta.keyboard.dictionary.MemoryDictionaryStore
import ru.involta.keyboard.dictionary.Rule
import ru.involta.keyboard.dictionary.WordType
import ru.involta.keyboard.dictionary.morph.MorphLexicon
import ru.involta.keyboard.speech.Transcript
import ru.involta.keyboard.speech.Word
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.Executor
import kotlin.random.Random

/**
 * JVM latency of [CandidateProvider.candidatesFor] (the UI-thread call) and of the lexical
 * precompute per word, with a SYNTHETIC 2000-word + 500-rule dictionary. Host = the machine
 * running the unit tests (labelled in the output); phone numbers need the device.
 * With IK_MORPH_DIR set, morphology lookups are included.
 */
class CandidatesBenchmarkTest {
    @Test
    fun candidatesForStaysWithinAFewMilliseconds() {
        val rnd = Random(7)
        val abc = "абвгдежзиклмнопрстуфхцчшщэюя"
        fun word(n: Int) = String(CharArray(n) { abc[rnd.nextInt(abc.length)] })
        val store = MemoryDictionaryStore()
        repeat(2000) { store.upsertWord(LexWord(canonical = word(4 + rnd.nextInt(8)), type = WordType.TERM, pronunciation = word(6), weight = 1f + rnd.nextInt(4))) }
        repeat(500) { store.upsertRule(Rule(heard = word(5 + rnd.nextInt(5)), correct = word(6), contexts = listOf(word(4), word(5)))) }
        store.upsertWord(LexWord(canonical = "GitHub", type = WordType.BRAND, pronunciation = "гит хаб"))
        val repo = DictionaryRepository(store)
        val morphDir = System.getenv("IK_MORPH_DIR")?.let(::File)?.takeIf { it.isDirectory }
        val forms = morphDir?.let { d -> MorphLexicon(d).let { lex -> FormLookup { w -> lex.forms(w, 200) } } } ?: FormLookup.NONE

        val text = "Завтра встречаемся с романом в офисе и обсудим план проекта на гит хаб до конца недели."
        val ws = text.split(' ').mapIndexed { i, t -> Word(t, i * 0.5f, i * 0.5f + 0.4f) }
        val direct = Executor { it.run() }
        val p = PrecomputingProvider(repo::snapshot, null, { forms }, { CaseModel.NONE }, direct)
        val t0 = System.nanoTime()
        p.prepare(CandidateSession("b", Transcript(text, ws, ws.last().end, 1), FloatArray(16_000), 16_000, "ru", true))
        val prepareMs = (System.nanoTime() - t0) / 1e6

        val ranges = Alignment.charRanges(text, ws)
        val spans = ws.indices.map { i -> Span(ranges[i]!!.first, ranges[i]!!.last + 1, ws[i].text, ws[i].start, ws[i].end) } +
            Span(text.indexOf("гит хаб"), text.indexOf("гит хаб") + 7, "гит хаб")
        repeat(200) { for (s in spans) p.candidatesFor(s, text) } // warm-up
        val times = ArrayList<Double>()
        repeat(50) { for (s in spans) { val a = System.nanoTime(); p.candidatesFor(s, text); times.add((System.nanoTime() - a) / 1e6) } }
        times.sort()
        val p50 = times[times.size / 2]
        val p95 = times[(times.size * 95) / 100]
        val host = "${System.getProperty("os.name")} ${System.getProperty("os.arch")}, JVM ${System.getProperty("java.version")}"
        println("BENCH candidatesFor: dict=2001 words+500 rules morph=${morphDir != null} n=${times.size} p50=${"%.3f".format(p50)}ms p95=${"%.3f".format(p95)}ms max=${"%.3f".format(times.last())}ms; " +
            "lexical precompute ${ws.size} words=${"%.1f".format(prepareMs)}ms (${"%.2f".format(prepareMs / ws.size)}ms/word incl. JIT); host=$host")
        assertTrue("p95 $p95 ms", p95 < 20.0)
    }
}

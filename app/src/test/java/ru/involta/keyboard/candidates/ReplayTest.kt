package ru.involta.keyboard.candidates

import ru.involta.keyboard.dictionary.CaseModel
import ru.involta.keyboard.dictionary.DictionaryRepository
import ru.involta.keyboard.dictionary.FormLookup
import ru.involta.keyboard.dictionary.Json
import ru.involta.keyboard.dictionary.LexWord
import ru.involta.keyboard.dictionary.MemoryDictionaryStore
import ru.involta.keyboard.dictionary.WordType
import ru.involta.keyboard.dictionary.morph.MorphLexicon
import ru.involta.keyboard.speech.Transcript
import ru.involta.keyboard.speech.Word
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.Executor
import kotlin.math.abs

/**
 * Replays recorded sherpa-onnx outputs (GigaAM v4, beam 1 + hotwords, recorded on the Mac by a
 * stand-side script) through the provider and prints the drum per word. Runs only when
 * IK_REPLAY points at the fixture JSON. The audio of the fixture is SYNTHETIC (TTS): this shows
 * what each source returns and proves the plumbing, not quality.
 */
class ReplayTest {
    @Suppress("UNCHECKED_CAST")
    @Test
    fun printDrumPerWord() {
        val path = System.getenv("IK_REPLAY")
        assumeTrue("IK_REPLAY not set", path != null && File(path).isFile)
        val root = Json.parse(File(path!!).readText()) as Map<String, Any?>
        val hot = (root["hotwords"] as List<String>)
        val store = MemoryDictionaryStore()
        store.upsertWord(LexWord(canonical = "GitHub", type = WordType.BRAND, pronunciation = "гит хаб"))
        store.upsertWord(LexWord(canonical = "Involta", type = WordType.BRAND, pronunciation = "инволта"))
        store.upsertWord(LexWord(canonical = "Роман", type = WordType.NAME))
        store.upsertWord(LexWord(canonical = "Slack", type = WordType.BRAND, pronunciation = "слак"))
        val morphDir = System.getenv("IK_MORPH_DIR")?.let(::File)?.takeIf { it.isDirectory }
        val forms = morphDir?.let { d -> MorphLexicon(d).let { lex -> FormLookup { w -> lex.forms(w, 200) } } } ?: FormLookup.NONE
        println("REPLAY host=${root["host"]} hotwords=$hot morph=${morphDir != null}")

        for (f in root["files"] as List<Map<String, Any?>>) {
            fun words(o: Any?) = (o as List<Map<String, Any?>>).map { Word(it["text"] as String, (it["start"] as Number).toFloat(), (it["end"] as Number).toFloat()) }
            val base = words(f["words"])
            val whole = f["whole"] as Map<String, Any?>
            val slices = (f["slices"] as List<Map<String, Any?>>)
            val total = ((File(f["audio"] as String).length() - 44) / 2).toInt()
            val rd = object : Redecoder {
                override val supportsHotwords = true
                override fun submit(task: Runnable) = task.run()
                // The PCM is a ramp (sample k = k), so a slice tells where it starts.
                override fun decode(samples: FloatArray, sampleRate: Int, hotwords: List<String>): List<Word> {
                    if (samples.size >= total - 2) return words(whole["words"])
                    val from = samples[0].toInt()
                    val s = slices.minByOrNull { abs((it["from"] as Number).toInt() - from) * 4 + abs((it["to"] as Number).toInt() - from - samples.size) }!!
                    return words(s["words"])
                }
            }
            val p = PrecomputingProvider(DictionaryRepository(store)::snapshot, rd, { forms }, { CaseModel.NONE }, Executor { it.run() })
            val text = f["text"] as String
            p.prepare(CandidateSession("r", Transcript(text, base, total / 16000f, 0), FloatArray(total) { it.toFloat() }, 16_000, "ru", true))
            println("\n${f["audio"].toString().substringAfterLast('/')} «$text» final=${f["final_ms"]}ms wholePass(hotwords)=${whole["ms"]}ms")
            val ranges = Alignment.charRanges(text, base)
            for ((i, w) in base.withIndex()) {
                val r = ranges[i] ?: continue
                val t0 = System.nanoTime()
                val rows = p.candidatesFor(Span(r.first, r.last + 1, w.text, w.start, w.end), text)
                val us = (System.nanoTime() - t0) / 1000
                val slice = slices.minByOrNull { abs((it["from"] as Number).toInt() - (maxOf(0f, w.start - 0.6f) * 16000).toInt()) }
                println("  ${w.text.padEnd(12)} slice=${slice?.get("ms")}ms drum=${us}us → " + rows.joinToString(" | ") { "${it.text} ${it.sources}" })
            }
            p.close("r")
        }
    }
}

package ru.involta.keyboard.candidates

import ru.involta.keyboard.dictionary.CaseModel
import ru.involta.keyboard.dictionary.DictionaryRepository
import ru.involta.keyboard.dictionary.FormLookup
import ru.involta.keyboard.dictionary.LexWord
import ru.involta.keyboard.dictionary.MemoryDictionaryStore
import ru.involta.keyboard.dictionary.Rule
import ru.involta.keyboard.dictionary.RuleMode
import ru.involta.keyboard.dictionary.WordType
import ru.involta.keyboard.speech.Transcript
import ru.involta.keyboard.speech.Word
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.Executor

/** SYNTHETIC: hand-made transcripts and a scripted re-decoder. Proves plumbing and policy, not quality. */
class ProviderTest {
    private val direct = Executor { it.run() }

    /** Re-decoder that answers by slice start time; records the hotwords it was given. */
    private class Scripted(private val rate: Int, private val answer: (from: Float, hotwords: List<String>) -> List<Word>) : Redecoder {
        val hotwordsSeen = ArrayList<List<String>>()
        override val supportsHotwords = true
        override fun submit(task: Runnable) = task.run()
        override fun decode(samples: FloatArray, sampleRate: Int, hotwords: List<String>): List<Word> {
            hotwordsSeen.add(hotwords)
            return answer(0f, hotwords)
        }
    }

    private fun session(words: List<Word>, learning: Boolean = true) = CandidateSession(
        sessionId = "s1",
        transcript = Transcript(words.joinToString(" ") { it.text }, words, words.last().end + 0.5f, 10),
        pcm = FloatArray(((words.last().end + 0.5f) * 16_000).toInt()),
        sampleRate = 16_000, language = "ru", learningAllowed = learning,
    )

    private val roman = listOf(
        Word("Завтра", 0.16f, 0.4f), Word("встречаемся", 0.6f, 1.12f), Word("с", 1.28f, 1.3f),
        Word("романом", 1.4f, 1.76f), Word("в", 1.88f, 1.9f), Word("офисе.", 2.0f, 2.36f),
    )

    private fun provider(repo: DictionaryRepository, rd: Redecoder?, forms: FormLookup = FormLookup.NONE) =
        PrecomputingProvider(repo::snapshot, rd, { forms }, { CaseModel.NONE }, direct)

    private fun span(words: List<Word>, i: Int, text: String = words[i].text): Span {
        val draft = words.joinToString(" ") { it.text }
        val start = Alignment.charRanges(draft, words)[i]!!.first
        return Span(start, start + words[i].text.length, text, words[i].start, words[i].end)
    }

    @Test
    fun firstRowIsCurrentAtMostFiveRowsAndAsrAlternativeLeads() {
        val repo = DictionaryRepository(MemoryDictionaryStore())
        // Every slice re-decode hears «Романом» where the transcript has «романом».
        val rd = Scripted(16_000) { _, _ -> listOf(Word("с", 0.1f, 0.2f), Word("Романом", 0.3f, 0.6f), Word("в", 0.7f, 0.8f)) }
        val p = provider(repo, rd, FormLookup { listOf("роман", "романа", "роману", "романом", "романе", "романы") })
        p.prepare(session(roman))
        val rows = p.candidatesFor(span(roman, 3), roman.joinToString(" ") { it.text })
        assertEquals("романом", rows[0].text)
        assertEquals(setOf("current"), rows[0].sources)
        assertTrue(rows.size <= 5)
        assertEquals(rows.map { it.text }.distinct(), rows.map { it.text })
        // No hotwords are set, so a case-only change from a slice is not trusted; the case source still offers it.
        assertTrue(rows.any { it.text == "Романом" && "case" in it.sources })
        assertTrue(rows.any { "morph" in it.sources })
    }

    @Test
    fun dictionaryBiasedRedecodeAndSoundAlikeOfferTheBrand() {
        val store = MemoryDictionaryStore()
        store.upsertWord(LexWord(canonical = "GitHub", type = WordType.BRAND, pronunciation = "гит хаб", weight = 3f))
        val repo = DictionaryRepository(store)
        val words = listOf(Word("посмотри", 0.2f, 0.6f), Word("на", 0.7f, 0.8f), Word("гитхаб", 0.9f, 1.4f), Word("пулреквест.", 1.5f, 2.2f))
        val rd = Scripted(16_000) { _, hw ->
            if ("GitHub" in hw) listOf(Word("на", 0.1f, 0.2f), Word("GitHub", 0.3f, 0.8f)) else listOf(Word("на", 0.1f, 0.2f), Word("гитхаб", 0.3f, 0.8f))
        }
        val p = provider(repo, rd)
        p.prepare(session(words))
        assertTrue(rd.hotwordsSeen.isNotEmpty() && rd.hotwordsSeen.all { "GitHub" in it })
        val rows = p.candidatesFor(span(words, 2), words.joinToString(" ") { it.text })
        assertEquals("GitHub", rows[1].text)
        assertTrue("dict" in rows[1].sources)
        assertTrue(rows[1].sources.any { it.startsWith("asr:") })
    }

    @Test
    fun multiWordSpanMatchesThePronunciation() {
        val store = MemoryDictionaryStore()
        store.upsertWord(LexWord(canonical = "GitHub", type = WordType.BRAND, pronunciation = "гит хаб"))
        val p = provider(DictionaryRepository(store), null)
        val draft = "залей на гит хаб сегодня"
        val rows = p.candidatesFor(Span(9, 16, "гит хаб"), draft)
        assertEquals("гит хаб", rows[0].text)
        assertEquals("GitHub", rows[1].text)
    }

    @Test
    fun homonymRuleIsNotOfferedInANegativeContext() {
        val store = MemoryDictionaryStore()
        store.upsertRule(Rule(heard = "роман", correct = "Роман", contexts = listOf("встречаемся"), negatives = listOf("прочитал"), confirmations = 3, mode = RuleMode.HINT))
        val p = provider(DictionaryRepository(store), null)
        fun at(draft: String) = draft.indexOf("роман").let { Span(it, it + 5, "роман") }
        val novelDraft = "Вчера я прочитал роман"
        val novel = p.candidatesFor(at(novelDraft), novelDraft)
        assertFalse(novel.any { "rule" in it.sources })
        val nameDraft = "встречаемся с роман завтра"
        val name = p.candidatesFor(at(nameDraft), nameDraft)
        assertTrue(name.any { it.text == "Роман" && "rule" in it.sources })
    }

    @Test
    fun conditionalAutoNeedsTheContext() {
        val store = MemoryDictionaryStore()
        store.upsertRule(Rule(heard = "инволта", correct = "Involta", contexts = listOf("офис"), confirmations = 3, mode = RuleMode.CONDITIONAL_AUTO))
        val words = listOf(Word("офис", 0.1f, 0.4f), Word("инволта", 0.5f, 1.0f), Word("закрыт.", 1.1f, 1.5f))
        val p = provider(DictionaryRepository(store), null)
        p.prepare(session(words))
        assertEquals(listOf(AutoFix(1, 2, "Involta", store.rules().single().id)), p.autoReplacements("s1"))
        val other = listOf(Word("моя", 0.1f, 0.4f), Word("инволта", 0.5f, 1.0f))
        p.prepare(CandidateSession("s2", Transcript("моя инволта", other, 1.5f, 1), FloatArray(16_000), 16_000, "ru", true))
        assertTrue(p.autoReplacements("s2").isEmpty())
    }

    @Test
    fun priorityPutsShortNamesAndPauseWordsFirst() {
        val p = provider(DictionaryRepository(MemoryDictionaryStore()), null)
        p.prepare(session(roman))
        val order = p.priorityOrder(p.state("s1")!!)
        assertEquals(setOf(2, 4), order.take(2).toSet()) // «с», «в»: short words
    }

    @Test
    fun longAudioIsSplitAtPauses() {
        val p = provider(DictionaryRepository(MemoryDictionaryStore()), null)
        val words = (0 until 60).map { Word("w$it", it * 1f, it * 1f + 0.6f) }
        val chunks = p.chunks(words, 60f)
        assertTrue(chunks.all { it.second - it.first <= PrecomputingProvider.WHOLE_PASS_WINDOW + 1e-3f })
        assertEquals(0f, chunks.first().first)
        assertEquals(60f, chunks.last().second)
    }

    @Test
    fun closeDropsAudioButKeepsPolicyForTheLateCommit() {
        val p = provider(DictionaryRepository(MemoryDictionaryStore()), null)
        p.prepare(session(roman, learning = true))
        p.close("s1")
        assertEquals(null, p.state("s1")!!.pcm)
        assertTrue(p.learningAllowed("s1"))
        assertFalse(p.learningAllowed("never-prepared"))
    }
}

package ru.involta.keyboard.candidates

import ru.involta.keyboard.dictionary.CaseModel
import ru.involta.keyboard.dictionary.DictionaryJson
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
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.Executor

/** SYNTHETIC events: proves the commit/undo/privacy plumbing, not learning quality. */
class EditLogTest {
    private val direct = Executor { it.run() }
    private val words = listOf(Word("залей", 0.1f, 0.5f), Word("на", 0.6f, 0.7f), Word("гит", 0.8f, 1.0f), Word("хаб", 1.0f, 1.3f))

    private fun setup(learning: Boolean): Triple<MemoryDictionaryStore, PrecomputingProvider, LearningEditLog> {
        val store = MemoryDictionaryStore()
        val repo = DictionaryRepository(store)
        val p = PrecomputingProvider(repo::snapshot, null, { FormLookup.NONE }, { CaseModel.NONE }, direct)
        p.prepare(CandidateSession("s", Transcript("залей на гит хаб", words, 1.5f, 1), FloatArray(24_000), 16_000, "ru", learning))
        return Triple(store, p, LearningEditLog(repo, p, direct, "test-model"))
    }

    private fun drum(before: String, after: String) = EditEvent(
        "s", EditKind.DRUM_REPLACE, Span(9, 16, before, 0.8f, 1.3f), after,
        candidateIndex = 1, candidateSources = setOf("dict"), context = "залей на",
    )

    @Test
    fun committedEditTeaches() {
        val (store, _, log) = setup(learning = true)
        log.record(drum("гит хаб", "GitHub"))
        log.commit("s", "залей на GitHub")
        assertEquals("GitHub", store.rules().single().correct)
        assertEquals(1, store.journal().size)
    }

    @Test
    fun undoneEditDoesNotCount() {
        val (store, _, log) = setup(learning = true)
        log.record(drum("гит хаб", "GitHub"))
        log.record(EditEvent("s", EditKind.UNDO, Span(9, 15, "GitHub"), "гит хаб"))
        log.commit("s", "залей на гит хаб")
        assertTrue(store.rules().isEmpty())
    }

    @Test
    fun editThatDidNotSurviveToTheInsertedTextDoesNotCount() {
        val (store, _, log) = setup(learning = true)
        log.record(drum("гит хаб", "GitHub"))
        log.commit("s", "залей на гитлаб")
        assertTrue(store.rules().isEmpty())
    }

    @Test
    fun discardAndNoLearningSessionsStoreNothing() {
        val (store, _, log) = setup(learning = true)
        log.record(drum("гит хаб", "GitHub"))
        log.discard("s")
        log.commit("s", "залей на GitHub")
        assertTrue(store.rules().isEmpty())

        val (store2, _, log2) = setup(learning = false)
        log2.record(drum("гит хаб", "GitHub"))
        log2.commit("s", "залей на GitHub")
        assertTrue(store2.rules().isEmpty() && store2.words().isEmpty() && store2.journal().isEmpty())
    }

    @Test
    fun undoStack() {
        val a = drum("a", "b")
        val b = drum("c", "d")
        val u = EditEvent("s", EditKind.UNDO, Span(0, 1, "d"), "c")
        assertEquals(listOf(a), LearningEditLog.survivors(listOf(a, b, u)))
        assertEquals(emptyList<EditEvent>(), LearningEditLog.survivors(listOf(a, u, u)))
    }

    @Test
    fun jsonRoundTripAndMerge() {
        val store = MemoryDictionaryStore()
        store.upsertWord(LexWord(canonical = "GitHub", type = WordType.BRAND, pronunciation = "гит хаб", weight = 3f, confirmations = 4))
        store.upsertRule(Rule(heard = "роман", correct = "Роман", contexts = listOf("с \"кавычкой\""), negatives = listOf("прочитал"), mode = RuleMode.HINT, confirmations = 2))
        val repo = DictionaryRepository(store)
        val json = repo.export()
        val back = DictionaryJson.import(json)
        assertEquals(store.words().map { it.copy(id = 0, updatedAt = 0) }, back.words)
        assertEquals(store.rules().map { it.copy(id = 0, updatedAt = 0) }, back.rules)

        val other = DictionaryRepository(MemoryDictionaryStore())
        other.import(json)
        other.import(json)
        assertEquals(1, other.store.words().size)
        assertEquals(1, other.store.rules().size)
    }
}

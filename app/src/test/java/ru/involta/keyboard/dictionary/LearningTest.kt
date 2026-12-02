package ru.involta.keyboard.dictionary

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LearningTest {
    private fun facts(before: String, after: String, audio: Boolean = true, agreed: Boolean = false, ctx: List<String> = listOf("на", "посмотри")) =
        EditFacts(before, after, hasAudio = audio, sourceAgreed = agreed, fromDrum = true, context = ctx)

    @Test
    fun classifiesAsrErrorVersusChangeOfMind() {
        assertEquals(Verdict.ASR_ERROR, EditClassifier.classify(facts("гит хаб", "GitHub")))
        assertEquals(Verdict.ASR_ERROR, EditClassifier.classify(facts("инволта", "Involta")))
        assertEquals(Verdict.CHANGE_OF_MIND, EditClassifier.classify(facts("сегодня", "завтра")))
        assertEquals(Verdict.ASR_ERROR, EditClassifier.classify(facts("сегодня", "завтра", agreed = true)))
        assertEquals(Verdict.CASE, EditClassifier.classify(facts("роман", "Роман")))
        assertEquals(Verdict.MORPH, EditClassifier.classify(facts("романом", "роману")))
        assertEquals(Verdict.NOT_SPEECH, EditClassifier.classify(facts("гит хаб", "GitHub", audio = false)))
    }

    @Test
    fun firstConfirmationIsAHintThenWeightGrowsThenConditionalAuto() {
        val store = MemoryDictionaryStore()
        val l = Learner(store)
        l.learn(facts("гит хаб", "GitHub"))
        var r = store.rules().single()
        assertEquals(RuleMode.HINT, r.mode)
        assertEquals(1, r.confirmations)
        assertEquals(LearningPolicy.INITIAL_WEIGHT, r.weight, 0f)
        val w = store.words().single()
        assertEquals("GitHub", w.canonical)
        assertEquals(WordType.BRAND, w.type)
        assertEquals(listOf("гит хаб"), w.heardForms)

        l.learn(facts("гит хаб", "GitHub"))
        r = store.rules().single()
        assertEquals(RuleMode.HINT, r.mode)
        assertEquals(LearningPolicy.INITIAL_WEIGHT + LearningPolicy.WEIGHT_STEP, r.weight, 1e-6f)
        repeat(LearningPolicy.AUTO_CONFIRMATIONS - 2) { l.learn(facts("гит хаб", "GitHub")) }
        r = store.rules().single()
        assertEquals(LearningPolicy.AUTO_CONFIRMATIONS, r.confirmations)
        assertEquals(RuleMode.CONDITIONAL_AUTO, r.mode)
    }

    @Test
    fun caseOnlyRulesNeverAutoreplace() {
        val store = MemoryDictionaryStore()
        val l = Learner(store)
        repeat(6) { l.learn(facts("роман", "Роман", ctx = listOf("встречаемся", "с"))) }
        val r = store.rules().single()
        assertTrue(r.caseOnly)
        assertEquals(RuleMode.HINT, r.mode)
        assertEquals(WordType.NAME, store.words().single().type)
    }

    @Test
    fun revertingARuleCountsAsUndoAndKeepsTheContextAsNegative() {
        val store = MemoryDictionaryStore()
        val l = Learner(store)
        repeat(3) { l.learn(facts("роман", "Роман", ctx = listOf("встречаемся", "с"))) }
        l.learn(facts("Роман", "роман", ctx = listOf("прочитал", "интересный")))
        val r = store.rules().single()
        assertEquals(1, r.undos)
        assertTrue("прочитал" in r.negatives)
        assertTrue("встречаемся" in r.contexts)
    }

    @Test
    fun inconsistentCorrectionWeakensAndDemotesTheOldRule() {
        val store = MemoryDictionaryStore()
        val l = Learner(store)
        repeat(3) { l.learn(facts("инволта", "Involta")) }
        assertEquals(RuleMode.CONDITIONAL_AUTO, store.rules().single().mode)
        l.learn(facts("инволта", "Инволта"))
        val old = store.rules().first { it.correct == "Involta" }
        assertEquals(RuleMode.HINT, old.mode)
    }

    @Test
    fun changeOfMindAndMorphologyAreNotLearned() {
        val store = MemoryDictionaryStore()
        val l = Learner(store)
        l.learn(facts("сегодня", "завтра"))
        l.learn(facts("романом", "роману"))
        assertTrue(store.rules().isEmpty())
        assertTrue(store.words().isEmpty())
    }

    @Test
    fun learningSwitchedOffStoresNothing() {
        val store = MemoryDictionaryStore()
        store.saveSettings(store.settings().copy(learningEnabled = false))
        Learner(store).learn(facts("гит хаб", "GitHub"))
        assertTrue(store.rules().isEmpty())
    }
}

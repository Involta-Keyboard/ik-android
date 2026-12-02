package ru.involta.keyboard.candidates

import ru.involta.keyboard.speech.Word
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AlignmentTest {
    @Test
    fun equalWordIsTakenFromTheHypothesis() {
        val ref = listOf("встречаемся", "с", "Романом", "в", "офисе.")
        assertEquals("Романом", Alignment.alignedByText(ref, 2, listOf("Встречаемся", "с", "Романом", "в", "офисе.")))
    }

    @Test
    fun substitutionOneToOne() {
        // Live stand regression: time alignment picked «с романом в» for «Романом».
        val ref = listOf("встречаемся", "с", "Романом", "в", "офисе.")
        assertEquals("романом", Alignment.alignedByText(ref, 2, listOf("встречаемся", "с", "романом", "в", "офисе")))
        assertEquals("Романов", Alignment.alignedByText(ref, 2, listOf("встречаемся", "с", "Романов", "в", "офисе")))
    }

    @Test
    fun manyToOneRunJoins() {
        val ref = listOf("на", "гит", "хаб", "до")
        assertEquals("GitHub", Alignment.alignedByText(ref, 1, listOf("на", "GitHub", "до")))
        assertEquals("GitHub", Alignment.alignedByText(ref, 2, listOf("на", "GitHub", "до")))
    }

    @Test
    fun droppedWordIsEmpty() {
        assertEquals("", Alignment.alignedByText(listOf("request", "on", "GitHub"), 2, listOf("request", "on")))
    }

    @Test
    fun insertionRunCannotSay() {
        assertNull(Alignment.alignedByText(listOf("a", "b"), 5, listOf("a", "b")))
    }

    @Test
    fun timeFallbackTakesMidpointsInsideOnly() {
        val hyp = listOf(Word("с", 1.20f, 1.28f), Word("романом", 1.36f, 1.76f), Word("в", 1.84f, 1.9f))
        assertEquals("романом", Alignment.alignedByTime(hyp, 1.40f, 1.76f))
        assertEquals("", Alignment.alignedByTime(hyp, 3f, 4f))
    }

    @Test
    fun spanToWordsByTimeAndByChars() {
        val words = listOf(Word("Завтра", 0.16f, 0.4f), Word("встречаемся", 0.6f, 1.12f), Word("с", 1.28f, 1.3f), Word("Романом", 1.4f, 1.76f))
        assertEquals(listOf(3), Alignment.wordsInTime(words, 1.4f, 1.76f))
        assertEquals(listOf(2, 3), Alignment.wordsInTime(words, 1.28f, 1.76f))
        val text = "Завтра встречаемся с Романом"
        assertEquals(listOf(1), Alignment.wordsInChars(text, words, 7, 18))
        assertEquals(listOf(2, 3), Alignment.wordsInChars(text, words, 19, 28))
    }

    @Test
    fun punctuationAndCase() {
        assertEquals("«" to "».", Alignment.punct("«офисе»."))
        assertEquals("офисе", Alignment.core("«офисе»."))
        assertEquals("Роман", Alignment.matchCase("роман", "Книга"))
        assertEquals("GITHUB", Alignment.matchCase("github", "ABC"))
    }
}

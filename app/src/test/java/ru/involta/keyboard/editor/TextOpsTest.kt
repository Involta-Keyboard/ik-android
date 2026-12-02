package ru.involta.keyboard.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TextOpsTest {
    private val text = "Завтра встречаемся с романом в офисе. Нужно обсудить план проекта."

    private fun word(w: String, from: Int = 0): Range {
        val i = text.indexOf(w, from)
        return Range(i, i + w.length)
    }

    @Test
    fun wordAtFindsTheWholeWordAndSkipsPunctuation() {
        val r = word("романом")
        assertEquals(r, TextOps.wordAt(text, r.start))
        assertEquals(r, TextOps.wordAt(text, r.start + 3))
        // Right after the word (caret position) still means that word.
        assertEquals(r, TextOps.wordAt(text, r.end))
        val dot = text.indexOf('.')
        assertEquals(word("офисе"), TextOps.wordAt(text, dot))
        assertNull(TextOps.wordAt(text, dot + 1))
    }

    @Test
    fun joinersInsideAWordBelongToIt() {
        val t = "кто-то сказал don't"
        assertEquals(Range(0, 6), TextOps.wordAt(t, 2))
        assertEquals(Range(14, 19), TextOps.wordAt(t, 15))
        // A dash between spaces is not a word.
        assertNull(TextOps.wordAt("слово - тире", 7))
    }

    @Test
    fun deleteRemovesOneAdjacentSpace() {
        val d = TextOps.delete(text, word("романом"))
        assertEquals("Завтра встречаемся с в офисе. Нужно обсудить план проекта.", d.text)
        // Last word before a period: the space before goes, the period stays.
        val e = TextOps.delete(text, word("офисе"))
        assertEquals("Завтра встречаемся с романом в. Нужно обсудить план проекта.", e.text)
        // First word.
        assertEquals("встречаемся с романом в офисе. Нужно обсудить план проекта.", TextOps.delete(text, word("Завтра")).text)
        // Last word of the text.
        assertEquals("а б", TextOps.delete("а б в", Range(4, 5)).text)
    }

    @Test
    fun sloppySelectionTakesWholeWordsBothWays() {
        val a = word("встречаемся")
        val b = word("романом")
        assertEquals(Range(a.start, b.end), TextOps.sloppySelection(text, a, b))
        assertEquals(Range(a.start, b.end), TextOps.sloppySelection(text, b, a))
    }

    @Test
    fun sloppySelectionSnapsToTheSentenceEndWithItsPeriod() {
        val a = word("встречаемся")
        val r = TextOps.sloppySelection(text, a, word("офисе"))
        assertEquals("встречаемся с романом в офисе.", text.substring(r.start, r.end))
    }

    @Test
    fun sloppySelectionNeverCrossesACommaOrTheNextWord() {
        val t = "Я подготовлю прототип до конца недели, а ты посмотри."
        val from = t.indexOf("Я")
        val to = t.indexOf("недели")
        val r = TextOps.sloppySelection(t, Range(from, from + 1), Range(to, to + 6))
        assertEquals("Я подготовлю прототип до конца недели", t.substring(r.start, r.end))
    }

    @Test
    fun nearestWordFromWhitespace() {
        val i = text.indexOf(' ')
        assertEquals(word("Завтра"), TextOps.nearestWord(text, i + 0))
        assertEquals(word("Завтра"), TextOps.nearestWord("Завтра   встречаемся", 7))
    }

    @Test
    fun contextKeepsAFewWordsAround() {
        val c = TextOps.context(text, word("романом"), words = 1)
        assertEquals("с романом в", c)
    }
}

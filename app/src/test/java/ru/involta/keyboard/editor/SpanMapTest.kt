package ru.involta.keyboard.editor

import ru.involta.keyboard.speech.Word
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SpanMapTest {
    private val words = listOf(
        Word("Завтра", 0.0f, 0.5f),
        Word("встречаемся", 0.5f, 1.2f),
        Word("с", 1.2f, 1.3f),
        Word("романом", 1.3f, 1.9f),
        Word("в", 1.9f, 2.0f),
        Word("офисе.", 2.0f, 2.6f),
    )
    private val text = words.joinToString(" ") { it.text }

    private fun map() = SpanMap().apply { bind(text, words) }
    private fun at(t: String, w: String) = t.indexOf(w).let { Range(it, it + w.length) }

    @Test
    fun wordsMapToTheirAudioPunctuationExcluded() {
        val m = map()
        assertEquals(6, m.snapshot().size)
        val s = m.span(text, at(text, "романом"))
        assertEquals(1.3f, s.audioStart)
        assertEquals(1.9f, s.audioEnd)
        val o = m.span(text, at(text, "офисе"))
        assertEquals(2.0f, o.audioStart)
    }

    @Test
    fun rangeOfSeveralWordsSpansFirstToLast() {
        val m = map()
        val s = m.span(text, at(text, "встречаемся с романом"))
        assertEquals(0.5f, s.audioStart)
        assertEquals(1.9f, s.audioEnd)
    }

    @Test
    fun editsBeforeShiftEditsInsideDrop() {
        val m = map()
        // "Завтра" → "Послезавтра": exact whole-word replacement keeps the audio and shifts the rest.
        val r = at(text, "Завтра")
        m.onEdit(r.start, r.end - r.start, "Послезавтра".length)
        val t2 = text.replaceRange(r.start, r.end, "Послезавтра")
        assertEquals(1.3f, m.span(t2, at(t2, "романом")).audioStart)
        assertEquals(0.0f, m.span(t2, at(t2, "Послезавтра")).audioStart)
        // A letter typed inside "романом" cuts that word loose.
        val i = t2.indexOf("романом") + 3
        m.onEdit(i, 0, 1)
        val t3 = t2.substring(0, i) + "x" + t2.substring(i)
        assertNull(m.span(t3, at(t3, "ромxаном")).audioStart)
        // Neighbours are untouched.
        assertEquals(1.9f, m.span(t3, at(t3, "в офисе").let { Range(it.start, it.start + 1) }).audioStart)
    }

    @Test
    fun rangeWithNewTextHasNoAudio() {
        val m = map()
        val r = text.indexOf(" с ").let { Range(it + 1, it + 2) }
        val t2 = text.replaceRange(r.end, r.end, " новым")
        m.onEdit(r.end, 0, " новым".length)
        assertNull(m.span(t2, at(t2, "с новым романом")).audioStart)
        assertEquals(1.3f, m.span(t2, at(t2, "романом")).audioStart)
    }

    @Test
    fun deletionDropsTheWordAndShiftsTheRest() {
        val m = map()
        val d = TextOps.delete(text, at(text, "романом"))
        m.onEdit(d.removed.start, d.removed.end - d.removed.start, 0)
        assertEquals(5, m.snapshot().size)
        assertEquals(1.9f, m.span(d.text, at(d.text, "в ").let { Range(it.start, it.start + 1) }).audioStart)
    }

    @Test
    fun bindSkipsWordsTheUserAlreadyChanged() {
        val draft = text.replace("романом", "Ромой")
        val m = SpanMap().apply { bind(draft, words) }
        assertEquals(5, m.snapshot().size)
        assertNull(m.span(draft, at(draft, "Ромой")).audioStart)
        assertEquals(2.0f, m.span(draft, at(draft, "офисе")).audioStart)
    }

    @Test
    fun restoreBringsBackTheMapExactly() {
        val m = map()
        val saved = m.snapshot()
        m.onEdit(0, text.length, 3)
        assertEquals(0, m.snapshot().size)
        m.restore(saved)
        assertEquals(saved, m.snapshot())
    }
}

package ru.involta.keyboard.speech

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PseudoStreamStabilizerTest {
    private val rate = 16_000

    private fun seconds(s: Float) = FloatArray((s * rate).toInt())

    /** Words spaced 0.5 s apart starting at [from] (window-relative). */
    private fun words(vararg texts: String, from: Float = 0f) =
        texts.mapIndexed { i, t -> Word(t, from + i * 0.5f, from + i * 0.5f + 0.4f) }

    @Test
    fun decodeIsDueEveryStep() {
        val st = PseudoStreamStabilizer(step = 0.8f)
        assertFalse(st.feed(seconds(0.5f)))
        assertTrue(st.feed(seconds(0.4f)))
        st.apply(emptyList())
        assertFalse(st.feed(seconds(0.5f)))
        assertTrue(st.feed(seconds(0.3f)))
    }

    @Test
    fun wordsAgreeingAcrossTwoHypothesesBecomeStable() {
        val st = PseudoStreamStabilizer()
        st.feed(seconds(1f))
        val first = st.apply(words("завтра", "встре"))
        assertEquals("", first.stable)
        assertEquals("завтра встре", first.partial)

        st.feed(seconds(1f))
        val second = st.apply(words("Завтра", "встречаемся", "с"))
        assertEquals("Завтра", second.stable) // agreement ignores case and punctuation
        assertEquals("встречаемся с", second.partial)
    }

    @Test
    fun firstTextIsRecordedOnce() {
        var now = 0L
        val st = PseudoStreamStabilizer(clock = { now })
        st.feed(seconds(1f))
        now = 700_000_000
        assertEquals(700L, st.apply(words("да")).firstTextMs)
        now = 2_000_000_000
        assertEquals(700L, st.apply(words("да", "нет")).firstTextMs)
    }

    @Test
    fun longWindowCommitsStableWordsAndSlidesTheWindow() {
        val st = PseudoStreamStabilizer(maxWindow = 3f, commitMargin = 1f)
        st.feed(seconds(4f))
        val hyp = words("раз", "два", "три", "четыре", "пять")
        st.apply(hyp)
        val p = st.apply(hyp)
        // Stable words ending before 4 - 1 = 3 s are committed because the window exceeds 3 s.
        assertEquals(5, st.committed.size)
        assertEquals(2.4f, st.windowStart, 1e-4f)
        assertEquals("раз два три четыре пять", p.stable)
        assertEquals("", p.partial)
        assertEquals(4 * rate - (st.windowStart * rate).toInt(), st.window().size)
    }

    @Test
    fun seamDuplicateAfterCommitIsDropped() {
        val st = PseudoStreamStabilizer(maxWindow = 3f, commitMargin = 1f)
        st.feed(seconds(4f))
        val hyp = words("я", "подготовлю", "прототип", "до", "конца")
        st.apply(hyp)
        st.apply(hyp)
        assertEquals(5, st.committed.size)
        st.feed(seconds(1f))
        // The next window hears the last committed word again: «…до конца» + «конца недели».
        val p = st.apply(words("конца", "недели"))
        assertEquals("я подготовлю прототип до конца", p.stable)
        assertEquals("недели", p.partial)
    }

    @Test
    fun firstTextNeedsARealWord() {
        var now = 0L
        val st = PseudoStreamStabilizer(clock = { now })
        st.feed(seconds(1f))
        now = 300_000_000
        assertNull(st.apply(emptyList()).firstTextMs)
        assertNull(st.apply(listOf(Word(".", 0f, 0.2f))).firstTextMs)
        now = 900_000_000
        assertEquals(900L, st.apply(words("да")).firstTextMs)
        assertNull(st.firstTextMsFor(""))
        assertNull(st.firstTextMsFor(" . "))
        assertEquals(900L, st.firstTextMsFor("Да."))
    }

    @Test
    fun trailingSilenceDoesNotHoldTheWindowOpen() {
        // Speech in the first 2.8 s of the window, silence after (engine test of the same name).
        val toks = listOf("▁раз", "▁два", "▁три", "▁четыре", "▁пять", "▁шесть", "▁семь", "▁восемь")
        val ts = toks.indices.map { it * 0.35f }
        val st = PseudoStreamStabilizer(maxWindow = 15f, commitMargin = 2f)
        repeat(8) {
            st.feed(seconds(0.8f))
            val w = st.duration - st.windowStart
            st.apply(WordGrouping.fromTokens(toks, ts, 0f, WordGrouping.lastWordEnd(ts, 0f, w)))
        }
        assertEquals(8, st.committed.size)
        assertEquals(2.45f + 0.5f, st.windowStart, 1e-3f)
        assertTrue(st.duration - st.windowStart < 4f)
    }

    @Test
    fun windowAndAllAudioCoverWhatWasFed() {
        val st = PseudoStreamStabilizer()
        assertNull(st.firstTextMs)
        st.feed(FloatArray(100) { 0.5f })
        st.feed(FloatArray(60) { -0.5f }, 50)
        assertEquals(150, st.allAudio().size)
        assertEquals(150, st.window().size)
    }
}

class WordGroupingTest {
    @Test
    fun groupsSentencePieceAndSpacePrefixedTokens() {
        val w = WordGrouping.fromTokens(
            listOf(" За", "в", "тра", " в", "ст", "ре", "чаемся", "."),
            listOf(0.16f, 0.28f, 0.36f, 0.60f, 0.72f, 0.80f, 0.9f, 1.2f), 0f, 1.5f)
        assertEquals(listOf("Завтра", "встречаемся."), w.map { it.text })
        assertEquals(0.16f, w[0].start, 1e-4f)
        assertEquals(0.60f, w[0].end, 1e-4f)
        assertEquals(1.5f, w[1].end, 1e-4f)
    }

    @Test
    fun lastWordEndsShortlyAfterItsLastToken() {
        assertEquals(1.4f, WordGrouping.lastWordEnd(listOf(0.1f, 0.9f), 0f, 4f), 1e-4f)
        assertEquals(4f, WordGrouping.lastWordEnd(listOf(0.1f, 3.8f), 0f, 4f), 1e-4f)
        assertEquals(10.7f, WordGrouping.lastWordEnd(listOf(0.2f), 10f, 15f), 1e-4f)
        assertEquals(4f, WordGrouping.lastWordEnd(emptyList(), 0f, 4f), 1e-4f)
    }

    @Test
    fun handlesUnderscoreMarkerAndOffset() {
        val w = WordGrouping.fromTokens(listOf("▁hel", "lo", "▁world"), listOf(0f, 0.1f, 0.3f), 2f, 3f)
        assertEquals(listOf("hello", "world"), w.map { it.text })
        assertEquals(2.3f, w[1].start, 1e-4f)
    }
}

class FinalMergeTest {
    @Test
    fun finalReplacesUntouchedDraft() {
        assertEquals("Финальный текст.", FinalMerge.resolve("финальный текст", "финальный текст", "Финальный текст."))
    }

    @Test
    fun finalNeverOverwritesUserEdits() {
        assertEquals("финальный текст!", FinalMerge.resolve("финальный текст!", "финальный текст", "Финальный текст."))
    }
}

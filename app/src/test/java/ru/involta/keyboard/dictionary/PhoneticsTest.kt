package ru.involta.keyboard.dictionary

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneticsTest {
    private fun assertAlike(a: String, b: String) {
        val s = Phonetics.similarity(a, b)
        assertTrue("$a ~ $b: $s (keys ${Phonetics.key(a)} / ${Phonetics.key(b)})", s >= LexiconSnapshot.threshold(Phonetics.key(a).length))
    }

    private fun assertDifferent(a: String, b: String) {
        val s = Phonetics.similarity(a, b)
        assertTrue("$a !~ $b: $s", s < 0.6f)
    }

    @Test
    fun transliterationMapsCyrillicToLatin() {
        assertEquals("git hab".replace(" ", ""), Phonetics.toLatin("гит хаб"))
        assertEquals("involta", Phonetics.toLatin("Инволта"))
        assertEquals("jira", Phonetics.toLatin("джира"))
        assertEquals("elka", Phonetics.toLatin("ёлка"))
    }

    @Test
    fun crossScriptSoundAlikes() {
        assertAlike("гит хаб", "GitHub")
        assertAlike("гитхаб", "GitHub")
        assertAlike("инволта", "Involta")
        assertAlike("пул реквест", "pull request")
        assertAlike("джира", "Jira")
        assertAlike("слак", "Slack")
        assertAlike("кубернетис", "Kubernetes")
    }

    @Test
    fun unrelatedWordsStayApart() {
        assertDifferent("сегодня", "завтра")
        assertDifferent("роман", "GitHub")
        assertDifferent("план", "Involta")
    }

    @Test
    fun voicingAndVowelsFold() {
        assertEquals(Phonetics.key("гидхаб"), Phonetics.key("гитхап"))
        assertTrue(Phonetics.similarity("Романом", "Романов") > 0.8f)
    }

    @Test
    fun spellingIgnoresCaseAndYo() {
        assertEquals(1f, Phonetics.spelling("Ёлка", "елка"), 0f)
    }
}

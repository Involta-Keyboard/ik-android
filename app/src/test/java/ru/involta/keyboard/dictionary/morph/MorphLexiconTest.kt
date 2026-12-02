package ru.involta.keyboard.dictionary.morph

import java.io.File
import java.security.MessageDigest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Test

/**
 * Compares [MorphLexicon] with reference vectors produced by pymorphy3 2.0.6 over the same
 * pymorphy3-dicts-ru data (`src/test/resources/morph/reference.tsv`, dictionary parses only).
 * Runs only when `IK_MORPH_DIR` (system property or env) names the unpacked data directory.
 */
class MorphLexiconTest {

    companion object {
        private var dir: File? = null
        private lateinit var lex: MorphLexicon

        @BeforeClass
        @JvmStatic
        fun setUp() {
            val path = System.getProperty("IK_MORPH_DIR") ?: System.getenv("IK_MORPH_DIR")
            dir = path?.let(::File)?.takeIf { d -> MorphLexicon.FILES.all { File(d, it).isFile } }
            dir?.let { lex = MorphLexicon(it) }
        }
    }

    private class Ref(val word: String, val known: Boolean, val lemmas: Set<String>, val forms: Set<String>)

    private fun refs(): List<Ref> {
        val text = javaClass.getResourceAsStream("/morph/reference.tsv")!!.reader(Charsets.UTF_8).readText()
        return text.lines().filter { it.isNotBlank() && !it.startsWith("#") }.map { line ->
            val c = line.split('\t')
            fun set(s: String) = if (s.isEmpty()) emptySet() else s.split('|').toSet()
            Ref(c[0], c[1] == "true", set(c[2]), set(c[3]))
        }
    }

    private fun requireData() = assumeTrue("IK_MORPH_DIR not set", dir != null)

    @Test
    fun matchesPymorphyReference() {
        requireData()
        val refs = refs()
        assertTrue(refs.size >= 30)
        for (r in refs) {
            assertEquals("isKnown(${r.word})", r.known, lex.isKnown(r.word))
            assertEquals("lemmas(${r.word})", r.lemmas, lex.lemmas(r.word).toSet())
            val all = lex.forms(r.word, Int.MAX_VALUE)
            assertEquals("forms(${r.word}) distinct", all.size, all.toSet().size)
            assertEquals("forms(${r.word})", r.forms, all.toSet())
            val capped = lex.forms(r.word)
            assertTrue(capped.size <= 24)
            assertEquals(all.take(24), capped)
            if (all.isNotEmpty()) assertTrue(all.first() in r.lemmas)
        }
    }

    @Test
    fun yoAndUnknown() {
        requireData()
        assertEquals(lex.forms("ёлка"), lex.forms("елка"))
        assertTrue("ёлками" in lex.forms("Ёлки", 100))
        assertTrue(lex.forms("фывапролдж").isEmpty())
        assertFalse(lex.isKnown(""))
        assertTrue(lex.forms("").isEmpty())
    }

    @Test
    fun caseMatching() {
        assertEquals("Роману", MorphLexicon.matchCase("Романом", "роману"))
        assertEquals("РОМАНУ", MorphLexicon.matchCase("РОМАНОМ", "роману"))
        assertEquals("роману", MorphLexicon.matchCase("романом", "роману"))
        assertEquals("В", MorphLexicon.matchCase("В", "в"))
    }

    @Test
    fun dataSpecMatchesFiles() {
        assertEquals(MorphLexicon.FILES.sorted(), MorphData.entries.map { it.name }.sorted())
        requireData()
        for (e in MorphData.entries) {
            val f = File(dir, e.name)
            assertEquals(e.name, e.size, f.length())
            val sha = MessageDigest.getInstance("SHA-256").digest(f.readBytes()).joinToString("") { "%02x".format(it) }
            assertEquals(e.name, e.sha256, sha)
        }
    }

    @Test
    fun loadAndLatency() {
        requireData()
        val rt = Runtime.getRuntime()
        fun used(): Long { repeat(3) { System.gc(); Thread.sleep(50) }; return rt.totalMemory() - rt.freeMemory() }
        val before = used()
        val fresh = MorphLexicon(dir!!)
        val t0 = System.nanoTime()
        fresh.preload()
        val loadMs = (System.nanoTime() - t0) / 1e6
        val heapKb = (used() - before) / 1024
        val words = refs().map { it.word }
        val f0 = System.nanoTime()
        words.forEach { fresh.forms(it) }
        val firstPassUs = (System.nanoTime() - f0) / 1e3 / words.size
        val rounds = 200
        val t1 = System.nanoTime()
        repeat(rounds) { words.forEach { fresh.forms(it) } }
        val warmUs = (System.nanoTime() - t1) / 1e3 / (rounds * words.size)
        println("MORPH load=%.1f ms heap=%d KB forms(): first pass %.1f us/word, warm %.2f us/word"
            .format(loadMs, heapKb, firstPassUs, warmUs))
        assertTrue(heapKb < 16 * 1024)
    }
}

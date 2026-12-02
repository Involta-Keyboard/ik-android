package ru.involta.keyboard.editor

import ru.involta.keyboard.candidates.Candidate
import ru.involta.keyboard.candidates.CaseOnlyProvider
import ru.involta.keyboard.candidates.Span
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DrumModelAndUndoTest {
    private fun c(t: String) = Candidate(t, setOf("test"), 0f)

    @Test
    fun p10RowsAreCurrentThenCandidatesThenManual() {
        val d = DrumModel.build("романом", listOf(c("романом"), c("Романом"), c("Ромой"), c("романа")), DrumStyle.CONTRACT_P10)
        assertEquals(listOf("романом", "Романом", "Ромой", "романа", DrumModel.MANUAL_P10), d.rows.map { it.text })
        assertEquals(0, d.initial)
        assertEquals(DrumRow.Kind.MANUAL, d.rows.last().kind)
    }

    @Test
    fun mockup03aRowsAreDeleteCurrentCandidatesReplace() {
        val d = DrumModel.build("романом", listOf(c("романом"), c("Романом")), DrumStyle.MOCKUP_03A)
        assertEquals(listOf(DrumModel.DELETE_03A, "романом", "Романом", DrumModel.MANUAL_03A), d.rows.map { it.text })
        assertEquals(1, d.initial)
        assertEquals(DrumRow.Kind.DELETE, d.rows.first().kind)
    }

    @Test
    fun candidatesAreFiniteDedupedAndKeepTheirOrder() {
        val many = listOf("a", "b", "b", " ", "c", "d", "e", "f").map { c(it) }
        val d = DrumModel.build("a", many, DrumStyle.CONTRACT_P10)
        assertEquals(listOf("a", "b", "c", "d", "e", DrumModel.MANUAL_P10), d.rows.map { it.text })
        // candidateIndex = position among candidate rows, 0 = the current text, in both styles.
        assertEquals(2, d.rows[2].candidateIndex)
    }

    @Test
    fun currentTextLeadsEvenIfTheProviderForgotIt() {
        val d = DrumModel.build("Ромой", listOf(c("Рома")), DrumStyle.CONTRACT_P10)
        assertEquals("Ромой", d.rows.first().text)
    }

    @Test
    fun caseOnlyFallbackGivesCurrentAndCaseVariant() {
        val cands = CaseOnlyProvider.candidatesFor(Span(0, 7, "романом"), "романом")
        val d = DrumModel.build("романом", cands, DrumStyle.CONTRACT_P10)
        assertEquals(listOf("романом", "Романом", DrumModel.MANUAL_P10), d.rows.map { it.text })
    }

    @Test
    fun undoRestoresTextAndSelectionAndRefusesForeignText() {
        val u = UndoStack()
        val a = Snapshot("с романом в", 2, 9)
        val b = Snapshot("с Романом в", 9, 9)
        u.push(UndoStack.Entry(a, b, "x"))
        val c2 = Snapshot("с Ромой в", 7, 7)
        u.push(UndoStack.Entry(b, c2, "y"))
        assertEquals(b, u.pop("с Ромой в")?.before)
        assertEquals(a, u.pop("с Романом в")?.before)
        assertNull(u.pop("с романом в"))
        // Typing changed the text: the stack is dropped, not applied to text it did not produce.
        u.push(UndoStack.Entry(a, b, "x"))
        assertNull(u.undoable("с Романом в!"))
        assertEquals(0, u.size)
    }
}

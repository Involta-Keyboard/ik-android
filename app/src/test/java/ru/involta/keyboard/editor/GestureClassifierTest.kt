package ru.involta.keyboard.editor

import ru.involta.keyboard.editor.GestureClassifier.Phase
import ru.involta.keyboard.editor.GestureClassifier.Target
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Synthetic motion sequences in dp (density 1), 8 ms apart like a 120 Hz touch panel. */
class GestureClassifierTest {
    private val m = GestureMetrics(1f)

    private fun run(target: Target, vararg points: Pair<Float, Float>, inSystemZone: Boolean = false): GestureClassifier {
        val c = GestureClassifier(m)
        val (x0, y0) = points.first()
        c.down(x0, y0, 0, target, inSystemZone)
        for ((i, p) in points.drop(1).withIndex()) c.move(p.first, p.second, (i + 1) * 8L)
        return c
    }

    private fun path(from: Pair<Float, Float>, dx: Float, dy: Float, steps: Int = 10) =
        (0..steps).map { from.first + dx * it / steps to from.second + dy * it / steps }.toTypedArray()

    @Test
    fun stillTouchIsATap() {
        val c = run(Target.WORD, 100f to 100f, 104f to 103f, 106f to 105f)
        assertEquals(Phase.PENDING, c.phase)
        assertEquals(Phase.TAP, c.up(106f, 105f, 40))
    }

    @Test
    fun slopIsTheBoundary() {
        // 9.9 dp is still a tap, 10 dp decides.
        assertEquals(Phase.PENDING, run(Target.WORD, 0f to 0f, 0f to -9.9f).phase)
        assertEquals(Phase.DRUM, run(Target.WORD, 0f to 0f, 0f to -10f).phase)
    }

    @Test
    fun upOnAWordOpensTheDrum() {
        val c = run(Target.WORD, *path(200f to 300f, 3f, -60f))
        assertEquals(Phase.DRUM, c.phase)
        assertTrue(c.drumTravel(240f) > 0)
    }

    @Test
    fun downOnAWordIsDeletePreviewArmedOnlyPastTheThreshold() {
        val c = run(Target.WORD, *path(200f to 300f, 0f, 30f))
        assertEquals(Phase.DELETE, c.phase)
        assertFalse(c.deleteArmed(300f + 49f))
        assertTrue(c.deleteArmed(300f + 50f))
        // Back above the threshold: neutral zone, nothing is deleted on release.
        c.move(200f, 320f, 200)
        assertFalse(c.deleteArmed(320f))
        assertEquals(Phase.DELETE, c.up(200f, 320f, 210))
    }

    @Test
    fun directionIsFixedOnceDecided() {
        // Starts downward (delete preview), then goes far up: still delete, never the drum.
        val c = run(Target.WORD, 0f to 0f, 0f to 12f, 0f to -80f)
        assertEquals(Phase.DELETE, c.phase)
        assertFalse(c.deleteArmed(-80f))
    }

    @Test
    fun horizontalAndDiagonalSelect() {
        assertEquals(Phase.SELECT, run(Target.WORD, *path(0f to 0f, 40f, 0f)).phase)
        assertEquals(Phase.SELECT, run(Target.WORD, *path(0f to 0f, 30f, -30f)).phase)
        assertEquals(Phase.SELECT, run(Target.NONE, *path(0f to 0f, -30f, 20f)).phase)
    }

    @Test
    fun dominanceIs1_3() {
        // |dy| = 1.3 |dx| is vertical; just below it is a diagonal selection.
        assertEquals(Phase.DRUM, run(Target.WORD, 0f to 0f, 10f to -13f).phase)
        assertEquals(Phase.SELECT, run(Target.WORD, 0f to 0f, 10f to -12.9f).phase)
    }

    @Test
    fun verticalOutsideAWordScrolls() {
        assertEquals(Phase.SCROLL, run(Target.NONE, *path(0f to 0f, 0f, 80f)).phase)
        assertEquals(Phase.SCROLL, run(Target.NONE, *path(0f to 0f, 2f, -80f)).phase)
    }

    @Test
    fun selectedRangeTakesVerticalGesturesLikeAWord() {
        assertEquals(Phase.DRUM, run(Target.RANGE, *path(0f to 0f, 0f, -30f)).phase)
        assertEquals(Phase.DELETE, run(Target.RANGE, *path(0f to 0f, 0f, 30f)).phase)
    }

    @Test
    fun secondFingerTurnsWordGesturesIntoTwoFingerScroll() {
        val c = run(Target.WORD, *path(0f to 0f, 0f, -30f))
        assertEquals(Phase.DRUM, c.phase)
        assertEquals(Phase.TWO_FINGER, c.pointerDown())
        val pending = run(Target.WORD, 0f to 0f)
        assertEquals(Phase.TWO_FINGER, pending.pointerDown())
        // A one-finger scroll already handed to the text view stays a scroll.
        val scroll = run(Target.NONE, *path(0f to 0f, 0f, 60f))
        assertEquals(Phase.SCROLL, scroll.pointerDown())
    }

    @Test
    fun systemGestureZoneIsLeftAlone() {
        val c = run(Target.WORD, *path(2f to 300f, 0f, -60f), inSystemZone = true)
        assertEquals(Phase.PASS_THROUGH, c.phase)
        assertEquals(Phase.PASS_THROUGH, c.up(2f, 240f, 100))
    }

    @Test
    fun drumTrackStepsOncePer42dpAndClamps() {
        val t = DrumTrack(m.drumStep, m.drumHysteresis, initial = 0, min = 0, max = 3)
        assertFalse(t.update(41f))
        assertEquals(0, t.index)
        // Boundary + hysteresis.
        assertFalse(t.update(43f))
        assertTrue(t.update(46f))
        assertEquals(1, t.index)
        assertTrue(t.update(42f * 3 + 10f))
        assertEquals(3, t.index)
        // Finite list: no wrap past the last row.
        assertFalse(t.update(1000f))
        assertEquals(3, t.index)
        // Down scrolls back, and never below the first row (p.10: no delete inside the drum).
        assertTrue(t.update(0f))
        assertEquals(0, t.index)
        assertFalse(t.update(-500f))
        assertEquals(0, t.index)
    }

    @Test
    fun drumTrackHysteresisStopsFlickerOnABoundary() {
        val t = DrumTrack(m.drumStep, m.drumHysteresis, initial = 0, min = 0, max = 4)
        t.update(50f)
        assertEquals(1, t.index)
        // Jitter just under the boundary does not drop back to row 0.
        assertFalse(t.update(41f))
        assertFalse(t.update(39f))
        assertEquals(1, t.index)
        assertTrue(t.update(37f))
        assertEquals(0, t.index)
    }

    @Test
    fun mockup03aDrumReachesDeleteRowGoingDown() {
        val t = DrumTrack(m.drumStep, m.drumHysteresis, initial = 1, min = 0, max = 4)
        assertTrue(t.update(-50f))
        assertEquals(0, t.index)
    }
}

package ru.involta.keyboard.editor

import kotlin.math.abs
import kotlin.math.hypot

/**
 * Decides what one touch in the draft means (ТЗ p.10): the direction is fixed once the
 * finger leaves the touch slop, before anything is applied, and never changes afterwards.
 * Pure: fed with coordinates in px and times in ms, so it is unit-tested without views.
 */
class GestureClassifier(private val m: GestureMetrics) {

    /** What was under the finger at touch down. */
    enum class Target { WORD, RANGE, NONE }

    enum class Phase {
        /** Inside the slop: nothing decided yet. */
        PENDING,
        /** Released inside the slop: cursor + keyboard. */
        TAP,
        /** Vertical outside a word (or a flick): the document scrolls. */
        SCROLL,
        /** Horizontal or diagonal: sloppy word selection. */
        SELECT,
        /** Up on a word or a selected range: the drum. */
        DRUM,
        /** Down on a word or a selected range: delete preview. */
        DELETE,
        /** A second finger: two-finger scroll, word gestures are off for this touch. */
        TWO_FINGER,
        /** Started in a system gesture zone: left to the platform and the text view. */
        PASS_THROUGH,
    }

    var phase = Phase.PENDING
        private set
    var target = Target.NONE
        private set
    var downX = 0f
        private set
    var downY = 0f
        private set
    private var downT = 0L

    /** Finger y when the drum activated; drum travel is measured from here. */
    var drumOriginY = 0f
        private set

    fun down(x: Float, y: Float, t: Long, target: Target, inSystemZone: Boolean = false) {
        this.target = target
        downX = x
        downY = y
        downT = t
        phase = if (inSystemZone) Phase.PASS_THROUGH else Phase.PENDING
    }

    /** Returns the phase after this move; it changes at most once, from PENDING. */
    fun move(x: Float, y: Float, t: Long): Phase {
        if (phase != Phase.PENDING) return phase
        val dx = x - downX
        val dy = y - downY
        if (hypot(dx, dy) < m.touchSlop) return phase
        val vertical = abs(dy) >= m.dominance * abs(dx)
        phase = when {
            !vertical -> Phase.SELECT
            target == Target.NONE -> Phase.SCROLL
            isFlick(dy, t) -> Phase.SCROLL
            dy < 0 -> Phase.DRUM.also { drumOriginY = y }
            else -> Phase.DELETE
        }
        return phase
    }

    private fun isFlick(dy: Float, t: Long): Boolean {
        if (m.flickScrollPerMs <= 0f) return false
        val ms = (t - downT).coerceAtLeast(1L)
        return abs(dy) / ms >= m.flickScrollPerMs
    }

    /** A second pointer turns any undecided or word gesture into a two-finger scroll. */
    fun pointerDown(): Phase {
        if (phase != Phase.PASS_THROUGH && phase != Phase.SCROLL) phase = Phase.TWO_FINGER
        return phase
    }

    fun up(x: Float, y: Float, t: Long): Phase {
        if (phase == Phase.PENDING) {
            move(x, y, t)
            if (phase == Phase.PENDING) phase = Phase.TAP
        }
        return phase
    }

    /** Delete preview is armed past the threshold; moving back above it disarms (neutral zone). */
    fun deleteArmed(y: Float): Boolean = phase == Phase.DELETE && y - downY >= m.deleteThreshold

    /** Upward travel since the drum activated, px; negative when the finger went back down. */
    fun drumTravel(y: Float): Float = drumOriginY - y
}

/**
 * Row under the drum's centre line as a function of finger travel. One row per [step]; the
 * first change needs a whole step either way; a row changes only once the finger is
 * [hysteresis] past the boundary, so it does not flicker on the edge. Finite and clamped:
 * no wrap (ТЗ p.10).
 */
class DrumTrack(
    private val step: Float,
    private val hysteresis: Float,
    val initial: Int,
    val min: Int,
    val max: Int,
) {
    init {
        require(initial in min..max)
    }

    var index = initial
        private set

    /** Truncation toward zero: (-step, step) stays on the initial row. */
    private fun rowFor(travelUp: Float) = (initial + (travelUp / step).toInt()).coerceIn(min, max)

    /** Returns true when the row changed (haptic tick). */
    fun update(travelUp: Float): Boolean {
        val target = rowFor(travelUp)
        if (target == index) return false
        val back = if (target > index) hysteresis else -hysteresis
        if (rowFor(travelUp - back) == index) return false
        index = target
        return true
    }
}

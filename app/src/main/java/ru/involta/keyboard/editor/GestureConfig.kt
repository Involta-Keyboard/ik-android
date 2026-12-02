package ru.involta.keyboard.editor

/**
 * Every gesture-recognition knob of the draft editor (ТЗ p.10, «Настройка распознавания
 * жеста»). Start values are the spec's ranges; they are not approved and get tuned on the
 * prototype. Distances are dp, converted once per view by [GestureMetrics].
 */
object GestureConfig {
    /** Movement below this is still a tap (spec: 8–12 dp). */
    const val TOUCH_SLOP_DP = 10f

    /** A direction wins when its component is this many times the other one (spec: 1.3×). */
    const val DOMINANCE = 1.3f

    /** Downward travel from the touch point that arms deletion (spec: 40–60 dp). */
    const val DELETE_THRESHOLD_DP = 50f

    /** Finger travel per drum row and the drum's row height (spec: 40–44 dp). */
    const val DRUM_STEP_DP = 42f

    /** Extra travel past a row boundary before the row changes back; stops flicker on the edge. */
    const val DRUM_HYSTERESIS_DP = 4f

    /** Rows visible in the fixed drum viewport: the centre row and two on each side. */
    const val DRUM_VISIBLE_ROWS = 5

    /** Candidate rows offered, the current text included (spec: 3–5, finite, no wrap). */
    const val DRUM_MAX_CANDIDATES = 5

    /** A touch counts as "on a word" within this distance of its glyphs. */
    const val WORD_HIT_TOLERANCE_DP = 6f

    /** Sloppy selection: the band at the top and bottom of the draft that auto-scrolls. */
    const val AUTOSCROLL_EDGE_DP = 48f

    /** Auto-scroll speed at the very edge, dp per second. */
    const val AUTOSCROLL_MAX_DP_PER_S = 900f

    /**
     * A vertical flick on a word faster than this scrolls the document instead of starting a
     * word gesture. 0 = off: deliberate drum/delete starts were not yet measured against flicks.
     */
    const val FLICK_SCROLL_DP_PER_S = 0f

    /** How long the undo chip stays after an applied gesture. */
    const val UNDO_CHIP_MS = 5_000L
}

/** [GestureConfig] in pixels for one display density. */
class GestureMetrics(density: Float) {
    val touchSlop = GestureConfig.TOUCH_SLOP_DP * density
    val dominance = GestureConfig.DOMINANCE
    val deleteThreshold = GestureConfig.DELETE_THRESHOLD_DP * density
    val drumStep = GestureConfig.DRUM_STEP_DP * density
    val drumHysteresis = GestureConfig.DRUM_HYSTERESIS_DP * density
    val wordHitTolerance = GestureConfig.WORD_HIT_TOLERANCE_DP * density
    val autoscrollEdge = GestureConfig.AUTOSCROLL_EDGE_DP * density
    val autoscrollMaxPerMs = GestureConfig.AUTOSCROLL_MAX_DP_PER_S * density / 1000f

    /** px per ms; 0 = off. */
    val flickScrollPerMs = GestureConfig.FLICK_SCROLL_DP_PER_S * density / 1000f
}

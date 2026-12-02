package ru.involta.keyboard.ui

import android.graphics.RectF
import android.os.Build
import android.os.SystemClock
import android.util.Log
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import ru.involta.keyboard.editor.DrumModel
import ru.involta.keyboard.editor.DrumRow
import ru.involta.keyboard.editor.DrumTrack
import ru.involta.keyboard.editor.GestureClassifier
import ru.involta.keyboard.editor.GestureClassifier.Phase
import ru.involta.keyboard.editor.GestureClassifier.Target
import ru.involta.keyboard.editor.GestureMetrics
import ru.involta.keyboard.editor.Range
import ru.involta.keyboard.editor.TextOps

/**
 * The gesture contract of the draft (ТЗ p.10) on top of the EditText's own touch handling.
 *
 * Touch down goes to the EditText; moves are held back until [GestureClassifier] decides.
 * Tap and scroll are then left to the EditText (cursor placement, scrolling); word gestures
 * cancel the EditText's touch and run here: drum, delete preview, sloppy selection, range
 * operations. A second finger scrolls the document. Touches that start in a system gesture
 * zone are not word gestures.
 */
class DraftGestures(
    private val view: DraftEditText,
    private val overlay: DraftOverlay,
    private val sink: Sink,
) : View.OnTouchListener {

    interface Sink {
        /** Word gestures run only after Stop, while the draft is editable. */
        fun gesturesEnabled(): Boolean

        /** A gesture is about to change text or selection: close any open range edit first. */
        fun beforeGesture()

        /** Short tap; the EditText has placed the cursor at [offset]. */
        fun onTap(offset: Int)

        /** Rows for the drum, in their frozen order. Called on the UI thread; must be fast. */
        fun drumFor(range: Range, isRange: Boolean): DrumModel

        fun onDrumRelease(range: Range, isRange: Boolean, model: DrumModel, row: DrumRow)
        fun onDelete(range: Range, isRange: Boolean)
        fun onSelecting(range: Range)
        fun onSelected(range: Range)
    }

    private val m = GestureMetrics(view.resources.displayMetrics.density)
    private val classifier = GestureClassifier(m)
    private var downRange: Range? = null
    private var drum: DrumModel? = null
    private var track: DrumTrack? = null
    private var selectAnchor: Range? = null
    private var downAt = 0L
    private var drumActivatedAt = 0L
    private var lastX = 0f
    private var lastY = 0f
    private var twoFingerY = 0f
    private var autoScrolling = false

    init {
        overlay.onDrumDrawn = { now ->
            Log.i(TAG, "drum visible: down→visible=%dms activation→visible=%dms".format(now - downAt, now - drumActivatedAt))
        }
    }

    override fun onTouch(v: View, e: MotionEvent): Boolean {
        if (!sink.gesturesEnabled()) {
            if (e.actionMasked == MotionEvent.ACTION_DOWN) classifier.down(e.x, e.y, e.eventTime, Target.NONE, inSystemZone = true)
            return passThroughTap(e)
        }
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                // Inline drafts sit inside the keyboard view, whose swipe-down would hide the keyboard.
                view.parent?.requestDisallowInterceptTouchEvent(true)
                downAt = e.eventTime
                lastX = e.x
                lastY = e.y
                val (target, range) = hitTest(e.x, e.y)
                downRange = range
                classifier.down(e.x, e.y, e.eventTime, target, inSystemZone(e))
                return false
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                val before = classifier.phase
                if (classifier.pointerDown() == Phase.TWO_FINGER) {
                    if (before == Phase.PENDING || before == Phase.PASS_THROUGH) cancelTextView(e)
                    resetVisuals()
                    twoFingerY = avgY(e)
                }
                return classifier.phase != Phase.SCROLL && classifier.phase != Phase.PASS_THROUGH
            }
            MotionEvent.ACTION_MOVE -> {
                lastX = e.x
                lastY = e.y
                return onMove(e)
            }
            MotionEvent.ACTION_UP -> {
                lastX = e.x
                lastY = e.y
                return onUp(e)
            }
            MotionEvent.ACTION_POINTER_UP -> {
                // Re-base on the remaining fingers at the next move, so the document does not jump.
                twoFingerY = Float.NaN
                return classifier.phase !in PASS_PHASES
            }
            MotionEvent.ACTION_CANCEL -> {
                resetVisuals()
                return false
            }
        }
        return classifier.phase !in PASS_PHASES
    }

    private fun onMove(e: MotionEvent): Boolean {
        val before = classifier.phase
        val phase = classifier.move(e.x, e.y, e.eventTime)
        if (before == Phase.PENDING && phase != Phase.PENDING) start(phase, e)
        return when (phase) {
            Phase.PENDING -> true
            Phase.SCROLL, Phase.PASS_THROUGH -> false
            Phase.TWO_FINGER -> {
                val y = avgY(e)
                if (!twoFingerY.isNaN()) scrollBy(twoFingerY - y)
                twoFingerY = y
                true
            }
            Phase.DRUM -> {
                val t = track ?: return true
                if (t.update(classifier.drumTravel(e.y))) {
                    overlay.setDrumIndex(t.index)
                    tick()
                }
                true
            }
            Phase.DELETE -> {
                val r = downRange ?: return true
                overlay.showDelete(rectsFor(r), e.y, classifier.deleteArmed(e.y))
                true
            }
            Phase.SELECT -> {
                updateSelection(e.x, e.y)
                updateAutoScroll()
                true
            }
            Phase.TAP -> true
        }
    }

    private fun start(phase: Phase, e: MotionEvent) {
        if (phase == Phase.SCROLL || phase == Phase.PASS_THROUGH) return
        cancelTextView(e)
        sink.beforeGesture()
        val range = downRange
        when (phase) {
            Phase.DRUM -> if (range != null) {
                drumActivatedAt = e.eventTime
                val t0 = SystemClock.uptimeMillis()
                val model = sink.drumFor(range, classifier.target == Target.RANGE)
                val ms = SystemClock.uptimeMillis() - t0
                drum = model
                track = model.track(m)
                overlay.highlight(rectsFor(range))
                overlay.showDrum(model, model.initial, rectsFor(range).first())
                Log.i(TAG, "drum open rows=${model.rows.size} candidates=${ms}ms range=${range.start}..${range.end}")
            }
            Phase.DELETE -> if (range != null) overlay.showDelete(rectsFor(range), e.y, false)
            Phase.SELECT -> {
                val text = view.text
                val at = view.getOffsetForPosition(classifier.downX, classifier.downY)
                selectAnchor = TextOps.nearestWord(text, at)
                updateSelection(e.x, e.y)
            }
            else -> Unit
        }
    }

    private fun onUp(e: MotionEvent): Boolean {
        val wasPending = classifier.phase == Phase.PENDING
        val phase = classifier.up(e.x, e.y, e.eventTime)
        if (wasPending && phase != Phase.TAP) start(phase, e)
        stopAutoScroll()
        val range = downRange
        val consumed = when (phase) {
            Phase.TAP -> {
                // The EditText gets this UP and places the cursor; then the keyboard opens.
                view.post { sink.onTap(view.selectionStart) }
                false
            }
            Phase.SCROLL -> false
            Phase.PASS_THROUGH -> passThroughTap(e)
            Phase.DRUM -> {
                val model = drum
                val t = track
                if (range != null && model != null && t != null) {
                    sink.onDrumRelease(range, classifier.target == Target.RANGE, model, model.rows[t.index])
                }
                true
            }
            Phase.DELETE -> {
                if (range != null && classifier.deleteArmed(e.y)) sink.onDelete(range, classifier.target == Target.RANGE)
                true
            }
            Phase.SELECT -> {
                selectionRange(e.x, e.y)?.let { sink.onSelected(it) }
                true
            }
            Phase.TWO_FINGER, Phase.PENDING -> true
        }
        resetVisuals()
        return consumed
    }

    /** Taps outside word gestures (recording, system zones) still open the keyboard. */
    private fun passThroughTap(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_UP) {
            val dx = e.x - classifier.downX
            val dy = e.y - classifier.downY
            if (dx * dx + dy * dy < m.touchSlop * m.touchSlop) view.post { sink.onTap(view.selectionStart) }
        }
        return false
    }

    private fun resetVisuals() {
        drum = null
        track = null
        selectAnchor = null
        stopAutoScroll()
        overlay.clear()
    }

    private fun cancelTextView(e: MotionEvent) {
        val c = MotionEvent.obtain(e)
        c.action = MotionEvent.ACTION_CANCEL
        view.onTouchEvent(c)
        c.recycle()
    }

    // --- selection -----------------------------------------------------------------------

    private fun selectionRange(x: Float, y: Float): Range? {
        val anchor = selectAnchor ?: return null
        val text = view.text
        val current = TextOps.nearestWord(text, view.getOffsetForPosition(x, y)) ?: return null
        return TextOps.sloppySelection(text, anchor, current)
    }

    private fun updateSelection(x: Float, y: Float) {
        val r = selectionRange(x, y) ?: return
        if (r.start == view.selectionStart && r.end == view.selectionEnd) return
        sink.onSelecting(r)
    }

    private val autoScroll = object : Runnable {
        override fun run() {
            if (!autoScrolling || classifier.phase != Phase.SELECT) {
                autoScrolling = false
                return
            }
            val v = edgeSpeed(lastY)
            if (v == 0f) {
                autoScrolling = false
                return
            }
            if (scrollBy(v * 16f)) updateSelection(lastX, lastY)
            view.postOnAnimation(this)
        }
    }

    private fun updateAutoScroll() {
        if (edgeSpeed(lastY) != 0f && !autoScrolling) {
            autoScrolling = true
            view.postOnAnimation(autoScroll)
        }
    }

    private fun stopAutoScroll() {
        autoScrolling = false
        view.removeCallbacks(autoScroll)
    }

    /** px/ms; negative scrolls up. Grows linearly inside the edge band. */
    private fun edgeSpeed(y: Float): Float {
        val band = m.autoscrollEdge
        return when {
            y < band -> -m.autoscrollMaxPerMs * ((band - y) / band).coerceIn(0f, 1f)
            y > view.height - band -> m.autoscrollMaxPerMs * ((y - (view.height - band)) / band).coerceIn(0f, 1f)
            else -> 0f
        }
    }

    // --- geometry ------------------------------------------------------------------------

    private fun maxScroll(): Int {
        val layout = view.layout ?: return 0
        return (layout.height + view.totalPaddingTop + view.totalPaddingBottom - view.height).coerceAtLeast(0)
    }

    /** Returns true when the document moved. */
    private fun scrollBy(dy: Float): Boolean {
        val to = (view.scrollY + dy).toInt().coerceIn(0, maxScroll())
        if (to == view.scrollY) return false
        view.scrollTo(view.scrollX, to)
        return true
    }

    private fun avgY(e: MotionEvent): Float {
        var s = 0f
        for (i in 0 until e.pointerCount) s += e.getY(i)
        return s / e.pointerCount
    }

    /** What lies under (x, y): the selected range, a word, or nothing (spaces, margins, below the text). */
    private fun hitTest(x: Float, y: Float): Pair<Target, Range?> {
        val layout = view.layout ?: return Target.NONE to null
        val text = view.text
        val ly = y - view.totalPaddingTop + view.scrollY
        if (ly < 0 || ly > layout.height || text.isEmpty()) return Target.NONE to null
        val line = layout.getLineForVertical(ly.toInt())
        val lx = x - view.totalPaddingLeft + view.scrollX
        val tol = m.wordHitTolerance
        if (lx < layout.getLineLeft(line) - tol || lx > layout.getLineRight(line) + tol) return Target.NONE to null
        val off = layout.getOffsetForHorizontal(line, lx)
        val s = view.selectionStart
        val e = view.selectionEnd
        if (s in 0 until e && off in s..e) {
            val first = layout.getLineForOffset(s)
            val last = layout.getLineForOffset(e)
            if (line in first..last) return Target.RANGE to Range(s, e)
        }
        val word = TextOps.wordAt(text, off) ?: return Target.NONE to null
        if (layout.getLineForOffset(word.start) != line) return Target.NONE to null
        val left = layout.getPrimaryHorizontal(word.start)
        val right = if (layout.getLineForOffset(word.end) == line || word.end == text.length) {
            layout.getPrimaryHorizontal(word.end).let { if (it <= left) layout.getLineRight(line) else it }
        } else {
            layout.getLineRight(line)
        }
        if (lx < left - tol || lx > right + tol) return Target.NONE to null
        return Target.WORD to word
    }

    /** One rect per line of [range], in this view's coordinates. */
    private fun rectsFor(range: Range): List<RectF> {
        val layout = view.layout ?: return emptyList()
        val dx = (view.totalPaddingLeft - view.scrollX).toFloat()
        val dy = (view.totalPaddingTop - view.scrollY).toFloat()
        val first = layout.getLineForOffset(range.start)
        var last = layout.getLineForOffset(range.end)
        if (last > first && layout.getLineStart(last) == range.end) last--
        val out = ArrayList<RectF>()
        for (line in first..last) {
            val l = if (line == first) layout.getPrimaryHorizontal(range.start) else layout.getLineLeft(line)
            var r = if (line == last) layout.getPrimaryHorizontal(range.end) else layout.getLineRight(line)
            if (line == last && r <= l) r = layout.getLineRight(line)
            val pad = m.wordHitTolerance / 2
            out.add(RectF(l + dx - pad, layout.getLineTop(line) + dy, r + dx + pad, layout.getLineBottom(line) + dy))
        }
        return out
    }

    private fun inSystemZone(e: MotionEvent): Boolean {
        if (Build.VERSION.SDK_INT < 29) return false
        val insets = view.rootWindowInsets ?: return false
        val g = if (Build.VERSION.SDK_INT >= 30) insets.getInsets(WindowInsets.Type.systemGestures())
        else @Suppress("DEPRECATION") insets.systemGestureInsets
        val loc = IntArray(2)
        view.getLocationInWindow(loc)
        val root = view.rootView
        val wx = e.x + loc[0]
        val wy = e.y + loc[1]
        return wx < g.left || wx > root.width - g.right || wy > root.height - g.bottom || wy < g.top
    }

    private fun tick() {
        val c = if (Build.VERSION.SDK_INT >= 34) HapticFeedbackConstants.SEGMENT_FREQUENT_TICK else HapticFeedbackConstants.CLOCK_TICK
        view.performHapticFeedback(c)
    }

    companion object {
        const val TAG = "IKSession"
        private val PASS_PHASES = setOf(Phase.SCROLL, Phase.PASS_THROUGH, Phase.TAP)
    }
}

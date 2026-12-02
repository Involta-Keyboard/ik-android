package ru.involta.keyboard.ime

import android.content.Context
import android.graphics.Typeface
import android.os.SystemClock
import android.text.Editable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextWatcher
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.util.Log
import ru.involta.keyboard.candidates.Candidate
import ru.involta.keyboard.candidates.CandidateProvider
import ru.involta.keyboard.candidates.CandidateSession
import ru.involta.keyboard.candidates.CaseOnlyProvider
import ru.involta.keyboard.candidates.EditEvent
import ru.involta.keyboard.candidates.EditKind
import ru.involta.keyboard.candidates.EditLog
import ru.involta.keyboard.candidates.Span
import ru.involta.keyboard.editor.DrumModel
import ru.involta.keyboard.editor.DrumRow
import ru.involta.keyboard.editor.DrumStyle
import ru.involta.keyboard.editor.Range
import ru.involta.keyboard.editor.Snapshot
import ru.involta.keyboard.editor.SpanMap
import ru.involta.keyboard.editor.TextOps
import ru.involta.keyboard.editor.UndoStack
import ru.involta.keyboard.speech.SessionAudio
import ru.involta.keyboard.speech.Transcript
import ru.involta.keyboard.ui.DraftEditorView
import ru.involta.keyboard.ui.DraftGestures

/**
 * What the draft's gestures do to the text (ТЗ p.7, p.8, p.10): one gesture = one
 * transaction on the undo stack and one [EditEvent]; the drum asks the [CandidateProvider];
 * draft ranges stay mapped to recognised words through [SpanMap].
 *
 * A range opened for typing (manual replacement, sloppy selection) stays a "pending edit"
 * until it is confirmed (Enter for manual, or any next gesture, hiding the keyboard, «Далее»),
 * and only then becomes one transaction.
 */
class DraftEditing(
    private val context: Context,
    private val editor: DraftEditorView,
    private val host: Host,
) : DraftGestures.Sink, TextWatcher {

    interface Host {
        fun showKeyboard()
        fun hideKeyboard()
        /** The draft changed under the keyboard: re-read text and selection. */
        fun resync()
    }

    private class PendingEdit(
        val kind: EditKind,
        val start: Int,
        val originalEnd: Int,
        var end: Int,
        val before: Snapshot,
        val beforeSpan: Span,
        /** Manual replacement: Enter confirms, Back restores the original. */
        val manual: Boolean,
    )

    private val draft get() = editor.draft
    private val spans = SpanMap()
    private val undo = UndoStack()
    private var provider: CandidateProvider = CaseOnlyProvider
    private var log: EditLog = Candidates.editLog(context)
    private var sessionId: String? = null
    private var learningAllowed = false
    private var drumStyle = DrumStyle.CONTRACT_P10
    private var applying = false
    private var pending: PendingEdit? = null

    /** Word gestures run only after Stop. */
    var enabled = false

    init {
        draft.addTextChangedListener(this)
        draft.setOnTouchListener(DraftGestures(draft, editor.overlay, this))
    }

    // --- session -------------------------------------------------------------------------

    fun begin(sessionId: String, learningAllowed: Boolean, style: DrumStyle) {
        this.sessionId = sessionId
        this.learningAllowed = learningAllowed
        drumStyle = style
        provider = Candidates.provider(context)
        log = Candidates.editLog(context)
        enabled = false
        pending = null
        undo.clear()
        spans.clear()
    }

    /** Final transcript landed and is in the draft: map words and let the sources precompute. */
    fun onFinal(t: Transcript, audio: SessionAudio, language: String) {
        val sid = sessionId ?: return
        spans.bind(draft.text.toString(), t.words)
        val session = CandidateSession(sid, t, audio.pcm, audio.sampleRate, language, learningAllowed)
        runCatching { provider.prepare(session) }.onFailure { Log.e(TAG, "candidate prepare failed", it) }
        Log.i(TAG, "candidates prepare session=$sid words=${t.words.size} mapped=${spans.snapshot().size} learning=$learningAllowed")
    }

    /** «Далее» inserted [committed], or the session ended without it (null): learning only on insert. */
    fun end(committed: String?) {
        val sid = sessionId ?: return
        if (committed != null) {
            finalizePending()
            if (learningAllowed) log.commit(sid, committed) else log.discard(sid)
        } else {
            log.discard(sid)
        }
        runCatching { provider.close(sid) }
        sessionId = null
        enabled = false
        pending = null
        undo.clear()
        spans.clear()
        editor.hideUndo()
        editor.overlay.clear()
    }

    /** Before «Далее»: a range still open for typing becomes a transaction. */
    fun beforeCommit() = finalizePending()

    fun onKeyboardHidden() = finalizePending()

    /** Enter on the inner keyboard; true when it confirmed a manual replacement. */
    fun onEnter(): Boolean {
        val p = pending ?: return false
        if (!p.manual) return false
        finalizePending()
        draft.setSelection(p.end.coerceAtMost(draft.length()))
        host.hideKeyboard()
        return true
    }

    /** Back during a manual replacement cancels it and keeps the original word (ТЗ p.7). */
    fun onBack(): Boolean {
        val p = pending ?: return false
        if (!p.manual) return false
        pending = null
        restore(p.before)
        host.hideKeyboard()
        Log.i(TAG, "manual replace cancelled")
        return true
    }

    // --- gestures ------------------------------------------------------------------------

    override fun gesturesEnabled() = enabled

    override fun beforeGesture() = finalizePending()

    override fun onTap(offset: Int) {
        val p = pending
        if (p != null && offset !in p.start..p.end) finalizePending()
        host.showKeyboard()
    }

    override fun drumFor(range: Range, isRange: Boolean): DrumModel {
        val text = draft.text.toString()
        val span = spans.span(text, range)
        val t0 = SystemClock.elapsedRealtimeNanos()
        val candidates: List<Candidate> = runCatching { provider.candidatesFor(span, text) }
            .onFailure { Log.e(TAG, "candidatesFor failed", it) }
            .getOrElse { CaseOnlyProvider.candidatesFor(span, text) }
        val us = (SystemClock.elapsedRealtimeNanos() - t0) / 1000
        Log.i(TAG, "candidatesFor ${us}us n=${candidates.size} audio=${span.audioStart}..${span.audioEnd}")
        return DrumModel.build(span.text, candidates, drumStyle)
    }

    override fun onDrumRelease(range: Range, isRange: Boolean, model: DrumModel, row: DrumRow) {
        when (row.kind) {
            DrumRow.Kind.DELETE -> onDelete(range, isRange)
            DrumRow.Kind.MANUAL -> startPending(range, if (isRange) EditKind.RANGE_REPLACE else EditKind.MANUAL_REPLACE, manual = true)
            DrumRow.Kind.CANDIDATE -> {
                val old = draft.text.substring(range.start, range.end)
                if (row.text == old) return
                val kind = if (isRange) EditKind.RANGE_REPLACE else EditKind.DRUM_REPLACE
                transaction(kind, range, row.text, row.candidateIndex, row.sources) { TextOps.replace(it, range, row.text) }
            }
        }
    }

    override fun onDelete(range: Range, isRange: Boolean) {
        transaction(if (isRange) EditKind.RANGE_DELETE else EditKind.DELETE, range, "") { TextOps.delete(it, range) }
    }

    override fun onSelecting(range: Range) {
        draft.setSelection(range.start, range.end)
    }

    override fun onSelected(range: Range) {
        startPending(range, EditKind.RANGE_REPLACE, manual = false)
    }

    // --- transactions --------------------------------------------------------------------

    private fun snapshot() = Snapshot(draft.text.toString(), draft.selectionStart, draft.selectionEnd, spans.snapshot())

    private fun transaction(
        kind: EditKind,
        range: Range,
        replacement: String,
        candidateIndex: Int? = null,
        sources: Set<String> = emptySet(),
        edit: (String) -> ru.involta.keyboard.editor.Edited,
    ) {
        val before = snapshot()
        val beforeSpan = spans.span(before.text, range)
        val ed = edit(before.text)
        applying = true
        draft.text.replace(ed.removed.start, ed.removed.end, ed.inserted)
        draft.setSelection(ed.cursor.coerceIn(0, draft.length()))
        applying = false
        host.resync()
        val label = label(kind, beforeSpan.text, replacement)
        undo.push(UndoStack.Entry(before, snapshot(), label))
        record(EditEvent(sid(), kind, beforeSpan, replacement, candidateIndex, sources, TextOps.context(before.text, range)))
        showUndo(label)
        Log.i(TAG, "edit $kind ${range.start}..${range.end} row=$candidateIndex")
    }

    private fun startPending(range: Range, kind: EditKind, manual: Boolean) {
        val before = snapshot()
        pending = PendingEdit(kind, range.start, range.end, range.end, before, spans.span(before.text, range), manual)
        draft.setSelection(range.start, range.end)
        host.showKeyboard()
    }

    private fun finalizePending() {
        val p = pending ?: return
        pending = null
        val text = draft.text.toString()
        if (text == p.before.text) return
        val end = p.end.coerceIn(p.start, text.length)
        val replaced = text.substring(p.start, end)
        // The whole range was replaced at once: re-map it as one edit, so a word typed over a
        // recognised word keeps that word's audio.
        spans.restore(p.before.anchors)
        spans.onEdit(p.start, p.originalEnd - p.start, end - p.start)
        val kind = when {
            replaced.isNotEmpty() -> p.kind
            p.kind == EditKind.MANUAL_REPLACE -> EditKind.DELETE
            else -> EditKind.RANGE_DELETE
        }
        val label = label(kind, p.beforeSpan.text, replaced)
        undo.push(UndoStack.Entry(p.before, snapshot(), label))
        record(EditEvent(sid(), kind, p.beforeSpan, replaced, context = TextOps.context(p.before.text, Range(p.start, p.originalEnd))))
        showUndo(label)
        Log.i(TAG, "edit $kind ${p.start}..${p.originalEnd} typed")
    }

    private fun undoLast() {
        val current = draft.text.toString()
        val e = undo.pop(current)
        if (e == null) {
            editor.hideUndo()
            return
        }
        pending = null
        // What the undo changes, in the text as it was before the undo.
        val p = commonPrefix(current, e.before.text)
        val q = commonSuffix(current, e.before.text, p)
        restore(e.before)
        record(EditEvent(
            sid(), EditKind.UNDO,
            Span(p, current.length - q, current.substring(p, current.length - q)),
            e.before.text.substring(p, e.before.text.length - q),
            context = e.label,
        ))
        Log.i(TAG, "undo ${e.label}")
        val next = undo.undoable(draft.text.toString())
        if (next != null) showUndo(next.label) else editor.hideUndo()
    }

    /** Puts the draft back to [s] exactly: text, selection and word map. */
    private fun restore(s: Snapshot) {
        val cur = draft.text.toString()
        val p = commonPrefix(cur, s.text)
        val q = commonSuffix(cur, s.text, p)
        applying = true
        draft.text.replace(p, cur.length - q, s.text.substring(p, s.text.length - q))
        draft.setSelection(s.selStart.coerceIn(0, draft.length()), s.selEnd.coerceIn(0, draft.length()))
        applying = false
        spans.restore(s.anchors)
        host.resync()
    }

    private fun commonPrefix(a: String, b: String): Int {
        var i = 0
        while (i < a.length && i < b.length && a[i] == b[i]) i++
        return i
    }

    private fun commonSuffix(a: String, b: String, prefix: Int): Int {
        var i = 0
        while (i < a.length - prefix && i < b.length - prefix && a[a.length - 1 - i] == b[b.length - 1 - i]) i++
        return i
    }

    private fun sid() = sessionId.orEmpty()

    private fun record(e: EditEvent) {
        if (!learningAllowed || sessionId == null) return
        runCatching { log.record(e) }.onFailure { Log.e(TAG, "edit log failed", it) }
    }

    private fun label(kind: EditKind, before: String, after: String): String = when (kind) {
        EditKind.DELETE, EditKind.RANGE_DELETE -> "Удалено «${short(before)}»"
        else -> "«${short(before)}» → «${short(after)}»"
    }

    private fun short(s: String) = if (s.length <= 24) s else s.take(11) + "…" + s.takeLast(11)

    private fun showUndo(label: String) {
        val sb = SpannableStringBuilder(label).append("   ")
        val from = sb.length
        sb.append(UNDO)
        sb.setSpan(StyleSpan(Typeface.BOLD), from, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        sb.setSpan(ForegroundColorSpan(0xFF8AB4F8.toInt()), from, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        editor.showUndo(sb) { undoLast() }
    }

    // --- typing --------------------------------------------------------------------------

    override fun beforeTextChanged(s: CharSequence, start: Int, count: Int, after: Int) {
        if (!applying && enabled) {
            val p = pending
            if (p != null && start >= p.start && start + count <= p.end) {
                p.end += after - count
            } else {
                if (p != null) finalizePending()
                // Typing outside a gesture breaks the chain: undo would no longer restore exactly.
                if (undo.size > 0) {
                    undo.clear()
                    editor.hideUndo()
                }
            }
        }
        spans.onEdit(start, count, after)
    }

    override fun onTextChanged(s: CharSequence, start: Int, before: Int, count: Int) = Unit
    override fun afterTextChanged(s: Editable) = Unit

    companion object {
        const val TAG = "IKSession"
        private const val UNDO = "Отменить"
    }
}

package ru.involta.keyboard.editor

/** Draft state a gesture transaction can return to: text, selection and the word map. */
data class Snapshot(val text: String, val selStart: Int, val selEnd: Int, val anchors: List<SpanMap.Anchor> = emptyList())

/**
 * One gesture = one transaction (ТЗ p.10). Undo is offered only while the draft is still
 * exactly what the transaction left: any other edit (typing) breaks the chain and clears it,
 * so an undo never lands on text it did not produce.
 */
class UndoStack(private val limit: Int = 50) {
    data class Entry(val before: Snapshot, val after: Snapshot, val label: String)

    private val entries = ArrayDeque<Entry>()

    fun push(entry: Entry) {
        entries.addLast(entry)
        while (entries.size > limit) entries.removeFirst()
    }

    fun peek(): Entry? = entries.lastOrNull()

    /** The latest transaction if the draft still holds its result, else null (and the stack is dropped). */
    fun undoable(currentText: String): Entry? {
        val top = entries.lastOrNull() ?: return null
        if (top.after.text != currentText) {
            entries.clear()
            return null
        }
        return top
    }

    /** Pops the transaction to undo; the caller restores [Entry.before]. */
    fun pop(currentText: String): Entry? = undoable(currentText)?.also { entries.removeLast() }

    fun clear() = entries.clear()

    val size get() = entries.size
}

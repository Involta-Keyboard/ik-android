package ru.involta.keyboard.ui

import android.content.Context
import android.view.ActionMode
import android.view.Menu
import android.view.MenuItem
import android.widget.EditText

/**
 * The independent draft. It lives inside the IME window, which never takes window focus,
 * so like the platform ExtractEditText it pretends to be focused to show its cursor and
 * selection. Keys reach it through [DraftInputConnection], never through the system IMM.
 */
class DraftEditText(context: Context) : EditText(context) {
    var active = false
        set(value) {
            field = value
            refreshDrawableState()
            invalidate()
        }
    var onSelection: ((Int, Int) -> Unit)? = null

    init {
        showSoftInputOnFocus = false
        isFocusable = true
        isFocusableInTouchMode = true
        // No popup menus in the editor (ТЗ p.8).
        val noMenu = object : ActionMode.Callback {
            override fun onCreateActionMode(mode: ActionMode, menu: Menu) = false
            override fun onPrepareActionMode(mode: ActionMode, menu: Menu) = false
            override fun onActionItemClicked(mode: ActionMode, item: MenuItem) = false
            override fun onDestroyActionMode(mode: ActionMode) {}
        }
        customSelectionActionModeCallback = noMenu
        customInsertionActionModeCallback = noMenu
    }

    override fun hasWindowFocus() = active || super.hasWindowFocus()
    override fun isFocused() = active || super.isFocused()
    override fun hasFocus() = active || super.hasFocus()
    override fun onCheckIsTextEditor() = true

    override fun onSelectionChanged(selStart: Int, selEnd: Int) {
        super.onSelectionChanged(selStart, selEnd)
        onSelection?.invoke(selStart, selEnd)
    }
}

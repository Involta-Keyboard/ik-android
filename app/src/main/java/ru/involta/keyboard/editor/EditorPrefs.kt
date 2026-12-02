package ru.involta.keyboard.editor

import android.content.Context
import rkr.simplekeyboard.inputmethod.compat.PreferenceManagerCompat

/**
 * The Q12 switch (private docs, ask the owner). Default: p.10 drum rows and mechanics with the 03A
 * look (matte panel, serif text, bottom bar). Read at each dictation start.
 */
object EditorPrefs {
    private const val KEY_DRUM = "ik_drum_style"
    private const val KEY_LOOK = "ik_editor_look"
    val DEFAULT_DRUM = DrumStyle.CONTRACT_P10
    val DEFAULT_LOOK = EditorLook.MOCKUP_03A

    private fun prefs(context: Context) = PreferenceManagerCompat.getDeviceSharedPreferences(context)

    fun drumStyle(context: Context): DrumStyle =
        runCatching { DrumStyle.valueOf(prefs(context).getString(KEY_DRUM, null) ?: DEFAULT_DRUM.name) }.getOrDefault(DEFAULT_DRUM)

    fun look(context: Context): EditorLook =
        runCatching { EditorLook.valueOf(prefs(context).getString(KEY_LOOK, null) ?: DEFAULT_LOOK.name) }.getOrDefault(DEFAULT_LOOK)

    fun setDrumStyle(context: Context, value: DrumStyle) = prefs(context).edit().putString(KEY_DRUM, value.name).apply()
    fun setLook(context: Context, value: EditorLook) = prefs(context).edit().putString(KEY_LOOK, value.name).apply()
}

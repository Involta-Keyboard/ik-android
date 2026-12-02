package ru.involta.keyboard.ime

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.inputmethodservice.ExtractEditText
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.Toast
import ru.involta.keyboard.audio.MicSource
import ru.involta.keyboard.audio.PcmSource
import ru.involta.keyboard.audio.WavFileSource
import ru.involta.keyboard.settings.MainActivity
import ru.involta.keyboard.settings.MicPermissionActivity
import ru.involta.keyboard.speech.AsrRuntime
import ru.involta.keyboard.speech.FinalMerge
import ru.involta.keyboard.editor.EditorPrefs
import ru.involta.keyboard.speech.Partial
import ru.involta.keyboard.speech.SessionAudio
import ru.involta.keyboard.speech.SpeechEngine
import ru.involta.keyboard.speech.Transcript
import ru.involta.keyboard.ui.DraftEditorView
import ru.involta.keyboard.ui.DraftInputConnection
import ru.involta.keyboard.ui.VoiceEntryStrip
import rkr.simplekeyboard.inputmethod.BuildConfig
import rkr.simplekeyboard.inputmethod.R
import rkr.simplekeyboard.inputmethod.latin.InputView
import rkr.simplekeyboard.inputmethod.latin.LatinIME
import rkr.simplekeyboard.inputmethod.latin.settings.Settings
import rkr.simplekeyboard.inputmethod.latin.utils.ResourceUtils
import rkr.simplekeyboard.inputmethod.compat.PreferenceManagerCompat
import java.io.File
import java.util.UUID

/**
 * Dictation session inside the IME: entry strip → full-screen draft (recording, editing)
 * → safe commit into the bound field, or recovery when that field is gone.
 *
 * While a session is open the keyboard's input connection is the draft's
 * ([draftInputConnection]); the app's field is touched exactly once, by [onNext].
 */
class DictationController(private val ime: LatinIME) :
    DraftEditorView.Actions, VoiceEntryStrip.Listener, InputView.SwipeDownListener {

    enum class State { IDLE, RECORDING, EDITING, RECOVERY }

    var state = State.IDLE
        private set
    private var fullscreen = false
    private val guard = CommitGuard()
    private var generation = 0L
    private var inputFinished = true

    private var engine: SpeechEngine? = null
    private var source: PcmSource? = null
    private var draftAtStop: String? = null
    private var startedAt = 0L
    private var keyboardShown = false

    private var editor: DraftEditorView? = null
    private var editing: DraftEditing? = null
    private var draftIc: InputConnection? = null
    private var extractHost: FrameLayout? = null
    private var strip: VoiceEntryStrip? = null
    private var inlineHost: FrameLayout? = null
    private var column: LinearLayout? = null
    private var keyboard: View? = null
    private var insetLeft = 0
    private var insetTop = 0
    private var insetRight = 0
    private var insetBottom = 0
    private var lastConfigChangeAt = -CommitGuard.CONFIG_CHANGE_WINDOW_MS * 2

    private val main = Handler(Looper.getMainLooper())
    private val ticker = object : Runnable {
        override fun run() {
            editor?.setTimer(SystemClock.elapsedRealtime() - startedAt)
            main.postDelayed(this, 250)
        }
    }

    fun isActive() = state != State.IDLE
    fun usesFullscreen() = isActive() && fullscreen
    fun draftInputConnection(): InputConnection? = if (isActive()) draftIc else null

    /** Height of what the IME shows in normal typing: strip, keyboard and bottom inset. */
    fun imeColumnHeight(keyboardHeight: Int): Int = column?.height?.takeIf { it > 0 } ?: keyboardHeight


    // --- views -------------------------------------------------------------------------

    /**
     * Our own extract view (ТЗ p.3). Android 16 requires an ExtractEditText with
     * `inputExtractEditText` inside it; ours is GONE, never focused and never shown, so the
     * stock extract editor cannot edit the app's text. The draft editor sits next to it.
     */
    fun createExtractView(): View {
        val host = extractHost()
        (host.parent as? ViewGroup)?.removeView(host)
        return host
    }

    private fun extractHost(): FrameLayout =
        extractHost ?: FrameLayout(ime).also { host ->
            host.addView(ExtractEditText(ime).apply {
                id = android.R.id.inputExtractEditText
                visibility = View.GONE
                isFocusable = false
                isEnabled = false
            }, FrameLayout.LayoutParams(0, 0))
            extractHost = host
        }

    fun onInputViewCreated(view: View) {
        strip = view.findViewById<VoiceEntryStrip>(R.id.voice_entry_strip)?.also { it.listener = this }
        inlineHost = view.findViewById(R.id.draft_inline_host)
        column = view.findViewById(R.id.ime_column)
        keyboard = view.findViewById(R.id.keyboard_frame)
        (view as? InputView)?.setSwipeDownListener(this)
        view.setOnApplyWindowInsetsListener { _, insets -> onInsets(insets) }
        view.requestApplyInsets()
        applyStripColors()
        if (isActive()) attachEditor()
        applyLayout()
    }

    private fun applyStripColors() {
        val prefs = PreferenceManagerCompat.getDeviceSharedPreferences(ime)
        val bg = Settings.readKeyboardColor(prefs, ime)
        val fg = if (ResourceUtils.isBrightColor(bg)) 0xFF202124.toInt() else 0xFFE8EAED.toInt()
        strip?.setColors(bg, fg)
        // The frame paints the keyboard colour under the cutout and system bars as well.
        keyboard?.setBackgroundColor(bg)
    }

    /**
     * The IME window is edge to edge (LatinIME.layoutEdgeToEdge): backgrounds fill it, content
     * is padded by system bar and cutout insets on every side.
     */
    private fun onInsets(insets: WindowInsets): WindowInsets {
        val l: Int
        val t: Int
        val r: Int
        val b: Int
        if (Build.VERSION.SDK_INT >= 30) {
            val i = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            l = i.left; t = i.top; r = i.right; b = i.bottom
        } else {
            @Suppress("DEPRECATION")
            l = insets.systemWindowInsetLeft
            @Suppress("DEPRECATION")
            t = insets.systemWindowInsetTop
            @Suppress("DEPRECATION")
            r = insets.systemWindowInsetRight
            @Suppress("DEPRECATION")
            b = insets.systemWindowInsetBottom
        }
        // InputMethodService.getMaxWidth() already excludes the navigation bar and cutout, so the
        // keyboard's width matches the frame once its side padding is applied.
        insetLeft = l; insetTop = t; insetRight = r; insetBottom = b
        applyInsets()
        Log.i(TAG, "insets l=$l t=$t r=$r b=$b maxWidth=${ime.maxWidth}")
        return if (Build.VERSION.SDK_INT >= 30) WindowInsets.CONSUMED else insets.consumeSystemWindowInsets()
    }

    private fun applyInsets() {
        strip?.setPadding(insetLeft, 0, insetRight, 0)
        keyboard?.setPadding(insetLeft, 0, insetRight, insetBottom)
        editor?.setSystemInsets(insetLeft, insetTop, insetRight, insetBottom)
    }

    private fun ensureEditor(): DraftEditorView =
        editor ?: DraftEditorView(ime).also {
            it.actions = this
            it.draft.onSelection = { s, e -> if (state == State.EDITING || state == State.RECOVERY) ime.onDraftSelectionChanged(s, e) }
            editor = it
            editing = DraftEditing(ime, it, editingHost)
            it.setSystemInsets(insetLeft, insetTop, insetRight, insetBottom)
        }

    private val editingHost = object : DraftEditing.Host {
        override fun showKeyboard() = showDraftKeyboard()
        override fun hideKeyboard() = hideDraftKeyboard()
        override fun resync() = ime.resyncKeyboardInput()
    }

    private fun attachEditor() {
        val ed = ensureEditor()
        val target: ViewGroup = (if (fullscreen) extractHost() else inlineHost) ?: return
        if (ed.parent === target) return
        (ed.parent as? ViewGroup)?.removeView(ed)
        target.addView(ed, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    private fun detachEditor() {
        editor?.let { (it.parent as? ViewGroup)?.removeView(it) }
    }

    private fun applyLayout() {
        val active = isActive()
        val inline = active && !fullscreen
        inlineHost?.visibility = if (inline) View.VISIBLE else View.GONE
        column?.layoutParams = column?.layoutParams?.also {
            it.height = if (inline) ViewGroup.LayoutParams.MATCH_PARENT else ViewGroup.LayoutParams.WRAP_CONTENT
        }
        val showKeys = !active || keyboardShown
        keyboard?.visibility = if (showKeys) View.VISIBLE else View.GONE
        strip?.let {
            it.mode = if (active) VoiceEntryStrip.Mode.GRIP else VoiceEntryStrip.Mode.ENTRY
            it.visibility = when {
                active -> if (keyboardShown) View.VISIBLE else View.GONE
                FieldPolicy.dictationAllowed(ime.currentInputEditorInfo) -> View.VISIBLE
                else -> View.GONE
            }
        }
        editor?.bottomInsetEnabled = !(active && keyboardShown)
        column?.requestLayout()
        ime.applySystemBarAppearance(active)
        Log.d(TAG, "layout state=$state keyboard=$keyboardShown fullscreen=$fullscreen")
    }

    // --- session -----------------------------------------------------------------------

    private fun currentField(): FieldSnapshot? {
        if (inputFinished) return null
        val ei = ime.currentInputEditorInfo ?: return null
        return FieldSnapshot.of(ei, generation)
    }

    private fun debugWav(): File? =
        if (BuildConfig.DEBUG) File(ime.filesDir, "debug_source.wav").takeIf { it.exists() } else null

    override fun onDictate() {
        if (isActive()) return
        val ei = ime.currentInputEditorInfo
        if (!FieldPolicy.dictationAllowed(ei)) return
        val wav = debugWav()
        if (wav == null && ime.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            MicPermissionActivity.launch(ime)
            return
        }
        if (!AsrRuntime.isModelInstalled(ime)) {
            Toast.makeText(ime, R.string.ik_model_missing, Toast.LENGTH_LONG).show()
            ime.startActivity(Intent(ime, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        }
        val field = currentField() ?: return
        guard.bind(field)
        fullscreen = FieldPolicy.fullscreenAllowed(ei!!.imeOptions)
        val ed = ensureEditor()
        ed.look = EditorPrefs.look(ime)
        ed.clear()
        ed.showRecording()
        ed.setNextEnabled(true)
        val sessionId = UUID.randomUUID().toString()
        editing?.begin(sessionId, learningAllowed(ei), EditorPrefs.drumStyle(ime))
        draftIc = DraftInputConnection(ed.draft, ed.draft.onCreateInputConnection(EditorInfo())!!).also {
            it.onEnter = { editing?.onEnter() == true }
        }
        keyboardShown = false
        state = State.RECORDING
        attachEditor()
        applyLayout()
        if (fullscreen) ime.setExtractViewShown(true)
        ime.updateFullscreenMode()
        ime.resyncKeyboardInput()
        Log.i(TAG, "session start pkg=${field.packageName} field=${field.fieldId} fullscreen=$fullscreen source=${if (wav != null) "wav" else "mic"}")
        startCapture(wav)
    }

    private fun startCapture(wav: File?) {
        val eng = AsrRuntime.newEngine(ime)
        engine = eng
        eng.start(object : SpeechEngine.Listener {
            override fun onPartial(partial: Partial) = main.post {
                if (engine === eng && state == State.RECORDING) editor?.setLive(partial.stable, partial.partial)
            }.let { }

            override fun onFinal(transcript: Transcript, audio: SessionAudio) = main.post {
                if (engine === eng) applyFinal(transcript, audio)
            }.let { }

            override fun onError(error: Throwable) = main.post {
                if (engine !== eng) return@post
                Toast.makeText(ime, ime.getString(R.string.ik_asr_error, error.message), Toast.LENGTH_LONG).show()
                if (state == State.RECORDING) stopRecording()
            }.let { }
        })
        val src: PcmSource = if (wav != null) WavFileSource(wav) else MicSource()
        source = src
        src.start(object : PcmSource.Sink {
            override fun onPcm(samples: FloatArray, n: Int) = eng.acceptPcm(samples, n)
            override fun onLevel(rms: Float) {
                main.post { editor?.pushLevel(rms) }
            }

            override fun onError(error: Throwable) {
                main.post {
                    Toast.makeText(ime, R.string.ik_mic_error, Toast.LENGTH_LONG).show()
                    if (state == State.RECORDING) stopRecording()
                }
            }
        })
        startedAt = SystemClock.elapsedRealtime()
        main.post(ticker)
    }

    private fun stopRecording() {
        if (state != State.RECORDING) return
        source?.stop()
        source = null
        main.removeCallbacks(ticker)
        val ed = editor ?: return
        // The grey tail turns black in place: the text does not move after Stop (ТЗ p.6).
        val text = ed.plainText()
        ed.setPlain(text)
        draftAtStop = text
        state = State.EDITING
        ed.showEditing()
        editing?.enabled = true
        applyLayout()
        ime.resyncKeyboardInput()
        engine?.stop()
    }

    private fun applyFinal(t: Transcript, audio: SessionAudio) {
        val at = draftAtStop ?: return
        draftAtStop = null
        val ed = editor ?: return
        val current = ed.plainText()
        val resolved = FinalMerge.resolve(current, at, t.text)
        if (resolved != current) {
            ed.setPlain(resolved, if (ed.draft.selectionStart >= current.length) resolved.length else ed.draft.selectionStart)
            ime.resyncKeyboardInput()
        }
        Log.i(TAG, "final applied=${resolved == t.text} chars=${t.text.length}")
        editing?.onFinal(t, audio, LANGUAGE)
    }

    private fun enterRecovery() {
        if (state == State.RECORDING) stopRecording()
        if (state == State.IDLE) return
        state = State.RECOVERY
        keyboardShown = false
        editor?.showRecovery(ime.getString(R.string.ik_recovery))
        applyLayout()
        Log.i(TAG, "session detached: field changed or lost; draft kept for recovery")
    }

    private fun finish(committed: String? = null) {
        editing?.end(committed)
        source?.stop()
        source = null
        engine?.cancel()
        engine = null
        main.removeCallbacks(ticker)
        state = State.IDLE
        guard.release()
        draftAtStop = null
        draftIc = null
        editor?.draft?.active = false
        editor?.clear()
        detachEditor()
        keyboardShown = false
        applyLayout()
        ime.setExtractViewShown(false)
        ime.updateFullscreenMode()
        ime.resyncKeyboardInput()
    }

    // --- editor actions ----------------------------------------------------------------

    override fun onStop() = stopRecording()

    override fun onCancel() = finish()

    override fun onNext() {
        if (state == State.RECORDING) stopRecording()
        if (state != State.EDITING) return
        val text = editor?.plainText().orEmpty()
        if (text.isBlank()) {
            finish()
            return
        }
        editing?.beforeCommit()
        editor?.setNextEnabled(false)
        val outcome = guard.commitOnce(currentField()) {
            val ic = ime.appInputConnection
            ic != null && ic.commitText(text, 1)
        }
        Log.i(TAG, "commit outcome=$outcome chars=${text.length}")
        when (outcome) {
            CommitOutcome.COMMITTED -> finish(committed = text)
            else -> enterRecovery()
        }
    }

    override fun onCopy() {
        val text = editor?.plainText().orEmpty()
        val cm = ime.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("draft", text))
        Toast.makeText(ime, R.string.ik_copied, Toast.LENGTH_SHORT).show()
        finish()
    }

    private fun showDraftKeyboard() {
        if (state != State.EDITING && state != State.RECOVERY) return
        if (!keyboardShown) {
            keyboardShown = true
            applyLayout()
            ime.resyncKeyboardInput()
        }
    }

    override fun onGripDown() = hideDraftKeyboard()

    override fun onSwipeDown(): Boolean {
        Log.i(TAG, "swipe down on keyboard active=${isActive()}")
        if (isActive()) {
            hideDraftKeyboard()
        } else {
            ime.requestHideSelf(0)
        }
        return true
    }

    private fun hideDraftKeyboard() {
        editing?.onKeyboardHidden()
        if (!keyboardShown) return
        keyboardShown = false
        applyLayout()
    }

    /** Back: first hides the draft keyboard, then stops recording; otherwise the IME hides. */
    fun handleBack(): Boolean {
        if (!isActive()) return false
        if (editing?.onBack() == true) return true
        if (keyboardShown) {
            hideDraftKeyboard()
            return true
        }
        if (state == State.RECORDING) {
            stopRecording()
            return true
        }
        return false
    }

    // --- IME lifecycle -----------------------------------------------------------------

    fun onStartInput(ei: EditorInfo?, restarting: Boolean) {
        if (!restarting) generation++
        inputFinished = ei == null
        if (!isActive() || guard.matches(currentField())) return
        if (guard.rebindAfterConfigChange(currentField(), msSinceConfigChange())) {
            Log.i(TAG, "session re-bound to the same field after a configuration change")
            return
        }
        enterRecovery()
    }

    fun onFinishInput() {
        inputFinished = true
        stopUnlessRotating()
    }

    /** Rotation: the app's activity is usually recreated; keep recording through it. */
    fun onConfigurationChanged() {
        lastConfigChangeAt = SystemClock.uptimeMillis()
    }

    private fun msSinceConfigChange() = SystemClock.uptimeMillis() - lastConfigChangeAt

    private fun stopUnlessRotating() {
        if (state != State.RECORDING) return
        if (msSinceConfigChange() > CommitGuard.CONFIG_CHANGE_WINDOW_MS) {
            stopRecording()
            return
        }
        // Give the recreated field a moment; if the keyboard is not back by then, stop.
        main.postDelayed({
            if (state == State.RECORDING && (inputFinished || !ime.isInputViewShown)) stopRecording()
        }, CommitGuard.CONFIG_CHANGE_WINDOW_MS)
    }

    fun onStartInputView() {
        applyStripColors()
        applyLayout()
        if (isActive()) {
            if (fullscreen) ime.setExtractViewShown(true)
            ime.updateFullscreenMode()
            ime.resyncKeyboardInput()
        }
    }

    /** The microphone runs only while the keyboard is visible. */
    fun onWindowHidden() = stopUnlessRotating()

    fun onDestroy() {
        finish()
        AsrRuntime.release()
    }

    /** No learning from password fields or fields that ask for none (ТЗ p.14). */
    private fun learningAllowed(ei: EditorInfo): Boolean =
        !FieldPolicy.isSensitive(ei.inputType) && ei.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING == 0

    companion object {
        const val TAG = "IKSession"
        /** GigaAM v4 RU+EN; the draft language until a language switch exists. */
        private const val LANGUAGE = "ru"
    }
}

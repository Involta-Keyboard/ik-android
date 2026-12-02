package ru.involta.keyboard.speech

import android.util.Log
import java.util.concurrent.ExecutorService
import java.util.concurrent.atomic.AtomicInteger

/**
 * [SpeechEngine] over an [OfflineDecoder] using [PseudoStreamStabilizer].
 * All state lives on [worker]; [decoder] is resolved there too, so a cold model load
 * delays the first text but never blocks the UI or the capture thread.
 */
class PseudoStreamingEngine(
    private val worker: ExecutorService,
    private val decoder: () -> OfflineDecoder,
    private val sampleRate: Int = 16_000,
    private val step: Float = 0.8f,
) : SpeechEngine {

    @Volatile private var listener: SpeechEngine.Listener? = null
    @Volatile private var cancelled = false
    @Volatile private var latest: Partial? = null
    @Volatile private var finalTranscript: Transcript? = null
    private var state: PseudoStreamStabilizer? = null
    private val pending = AtomicInteger(0)
    private var decodes = 0
    private var decodeMsTotal = 0L

    override val capabilities: Capabilities
        get() = Capabilities(timestamps = true, nbest = false, hotwords = false, trueStreaming = false, punctuation = true)

    override fun start(listener: SpeechEngine.Listener) {
        this.listener = listener
        cancelled = false
        worker.execute {
            state = PseudoStreamStabilizer(step = step, sampleRate = sampleRate)
            runCatching { decoder() }.onFailure { fail(it) }
        }
    }

    override fun acceptPcm(samples: FloatArray, n: Int) {
        val copy = samples.copyOf(n)
        pending.incrementAndGet()
        worker.execute {
            val left = pending.decrementAndGet()
            val st = state ?: return@execute
            if (cancelled) return@execute
            // Decode only on the newest chunk: a slow decode must not queue a decode per chunk.
            if (st.feed(copy) && left == 0) decodeWindow(st)
        }
    }

    private fun decodeWindow(st: PseudoStreamStabilizer) {
        val window = st.window()
        if (window.isEmpty()) return
        try {
            val t0 = System.nanoTime()
            val words = decoder().decode(window, sampleRate)
            val ms = (System.nanoTime() - t0) / 1_000_000
            decodes++
            decodeMsTotal += ms
            val p = st.apply(words)
            latest = p
            Log.i(TAG, "partial window=%.2fs decode=%dms rtf=%.3f first_text=%sms".format(
                window.size.toFloat() / sampleRate, ms, ms / 1000f / (window.size.toFloat() / sampleRate), p.firstTextMs))
            if (!cancelled) listener?.onPartial(p)
        } catch (t: Throwable) {
            fail(t)
        }
    }

    override fun partial(): Partial? = latest

    override fun stop() {
        worker.execute {
            val st = state ?: return@execute
            if (cancelled) return@execute
            try {
                val audio = st.allAudio()
                val t0 = System.nanoTime()
                val words = if (audio.isEmpty()) emptyList() else decoder().decode(audio, sampleRate)
                val ms = (System.nanoTime() - t0) / 1_000_000
                val seconds = audio.size.toFloat() / sampleRate
                val t = Transcript(words.joinToString(" ") { it.text }, words, seconds, ms)
                finalTranscript = t
                Log.i(TAG, "final audio=%.2fs decode=%dms rtf=%.3f first_text=%sms partial_decodes=%d partial_avg=%dms".format(
                    seconds, ms, if (seconds > 0) ms / 1000f / seconds else 0f, st.firstTextMsFor(t.text),
                    decodes, if (decodes > 0) decodeMsTotal / decodes else 0))
                if (!cancelled) listener?.onFinal(t, SessionAudio(audio, sampleRate))
            } catch (t: Throwable) {
                fail(t)
            } finally {
                state = null // the engine keeps no audio after finalising; the listener owns it now
            }
        }
    }

    override fun final(): Transcript? = finalTranscript

    override fun alternatives(wordIndex: Int): List<String> = emptyList()

    override fun cancel() {
        cancelled = true
        listener = null
        worker.execute { state = null }
    }

    private fun fail(t: Throwable) {
        Log.e(TAG, "speech engine failed", t)
        if (!cancelled) listener?.onError(t)
    }

    companion object {
        const val TAG = "IKAsr"
    }
}

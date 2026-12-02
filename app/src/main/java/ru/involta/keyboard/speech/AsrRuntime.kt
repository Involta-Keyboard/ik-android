package ru.involta.keyboard.speech

import android.content.Context
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Owns the loaded model and the single ASR worker thread for the IME process.
 * The model is loaded lazily on the worker on first use and kept until [release].
 */
object AsrRuntime {
    val worker: ExecutorService = Executors.newSingleThreadExecutor { r -> Thread(r, "ik-asr") }
    private var decoder: SherpaTransducerDecoder? = null
    val spec = Models.GIGAAM_V4

    fun isModelInstalled(context: Context) = ModelStore(context).isInstalled(spec)

    /** Worker thread only. */
    fun decoder(context: Context): OfflineDecoder {
        decoder?.let { return it }
        val store = ModelStore(context)
        check(store.isInstalled(spec)) { "model ${spec.id} is not installed" }
        val threads = Runtime.getRuntime().availableProcessors().coerceIn(1, 4)
        val dir = store.dir(spec)
        return SherpaTransducerDecoder(dir, threads, SherpaTransducerDecoder.installBpeVocab(context, dir)).also { decoder = it }
    }

    /** Worker thread only. The decoder if it is already loaded; never triggers a load. */
    fun loadedDecoder(): OfflineDecoder? = decoder

    fun newEngine(context: Context): SpeechEngine {
        val app = context.applicationContext
        return PseudoStreamingEngine(worker, { decoder(app) })
    }

    fun release() {
        worker.execute {
            decoder?.release()
            decoder = null
        }
    }
}

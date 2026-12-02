package ru.involta.keyboard.candidates

import android.content.Context
import android.util.Log
import ru.involta.keyboard.dictionary.CaseModel
import ru.involta.keyboard.dictionary.DictionaryRepository
import ru.involta.keyboard.dictionary.FormLookup
import ru.involta.keyboard.dictionary.MemoryDictionaryStore
import ru.involta.keyboard.dictionary.SqliteDictionaryStore
import ru.involta.keyboard.dictionary.morph.MorphStore
import ru.involta.keyboard.speech.AsrRuntime
import ru.involta.keyboard.speech.SherpaTransducerDecoder
import ru.involta.keyboard.speech.Word
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * The one place the editor gets its drum sources and edit log from. Process-wide singletons:
 * the IME and the settings screen share the dictionary.
 */
object Candidates {
    const val TAG = "IKCandidates"

    private var repo: DictionaryRepository? = null
    private var provider: PrecomputingProvider? = null
    private var log: LearningEditLog? = null

    /** Cheap background work (lexicon precompute, case model); decodes go to the ASR worker. */
    private val cpu: ExecutorService = Executors.newSingleThreadExecutor { r -> Thread(r, "ik-candidates").apply { priority = Thread.MIN_PRIORITY } }

    /** Dictionary writes and learning. */
    private val learning: ExecutorService = Executors.newSingleThreadExecutor { r -> Thread(r, "ik-dictionary") }

    @Synchronized fun repository(context: Context): DictionaryRepository = repo ?: run {
        val store = runCatching { SqliteDictionaryStore(context.applicationContext) }
            .onFailure { Log.e(TAG, "dictionary database unavailable, memory only", it) }
            .getOrElse { MemoryDictionaryStore() }
        DictionaryRepository(store).also { repo = it }
    }

    @Synchronized fun provider(context: Context): CandidateProvider = providerImpl(context)

    @Synchronized fun editLog(context: Context): EditLog = log ?: LearningEditLog(
        repository(context), providerImpl(context), learning, AsrRuntime.spec.id,
    ).also { log = it }

    /**
     * The micro case model (rubert-tiny2, MIT) is evaluated but not shipped: running it next to sherpa
     * needs an NDK shim over sherpa's bundled ONNX Runtime. Until then the switch stays disabled.
     */
    val caseModelAvailable: Boolean get() = CaseModelHook.AVAILABLE

    /** Optional rows the editor may apply automatically (rules past their threshold, context matched). */
    @Synchronized fun autoReplacer(context: Context): AutoReplacer = providerImpl(context)

    private fun providerImpl(context: Context): PrecomputingProvider = provider ?: run {
        val app = context.applicationContext
        val r = repository(app)
        PrecomputingProvider(
            snapshot = r::snapshot,
            redecoder = SherpaRedecoder,
            forms = { MorphHook.lookup(app) },
            caseModel = { CaseModelHook.model(app, r.store.settings().caseModelEnabled) },
            cpu = cpu,
            log = { Log.i(TAG, it) },
        ).also { provider = it }
    }
}

/** Re-decoding through the already loaded ASR model on its single worker thread. */
private object SherpaRedecoder : Redecoder {
    override val supportsHotwords: Boolean
        get() = (AsrRuntime.loadedDecoder() as? SherpaTransducerDecoder)?.hotwordsEnabled == true

    override fun submit(task: Runnable) = AsrRuntime.worker.execute(task)

    override fun decode(samples: FloatArray, sampleRate: Int, hotwords: List<String>): List<Word> {
        // Never load the model for the drum: if dictation released it, there is nothing to re-decode with.
        val d = AsrRuntime.loadedDecoder() as? SherpaTransducerDecoder ?: return emptyList()
        return d.decode(samples, sampleRate, hotwords)
    }
}

/** Morphology data is an optional download; until it is installed the drum has no form rows. */
internal object MorphHook {
    fun lookup(context: Context): FormLookup = MorphStore(context).lookup()
}

/** The micro case model: see CaseModel; off unless the user enables it and its file is installed. */
internal object CaseModelHook {
    const val AVAILABLE = false

    @Suppress("UNUSED_PARAMETER")
    fun model(context: Context, enabled: Boolean): CaseModel = CaseModel.NONE
}

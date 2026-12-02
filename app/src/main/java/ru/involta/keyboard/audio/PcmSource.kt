package ru.involta.keyboard.audio

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.SystemClock
import java.io.DataInputStream
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

/** 16 kHz mono PCM producer; [Sink] callbacks come from the source's own thread. */
interface PcmSource {
    fun start(sink: Sink)
    fun stop()

    interface Sink {
        fun onPcm(samples: FloatArray, n: Int)
        fun onLevel(rms: Float)
        fun onError(error: Throwable)
    }

    companion object {
        const val SAMPLE_RATE = 16_000
        const val CHUNK = SAMPLE_RATE / 10 // 100 ms

        fun rms(buf: FloatArray, n: Int): Float {
            var acc = 0.0
            for (i in 0 until n) acc += buf[i] * buf[i]
            return if (n == 0) 0f else sqrt(acc / n).toFloat()
        }
    }
}

/** Microphone via AudioRecord; runs only between start() and stop(). */
class MicSource : PcmSource {
    @Volatile private var running = false
    private var thread: Thread? = null

    @SuppressLint("MissingPermission") // checked by the caller before start()
    override fun start(sink: PcmSource.Sink) {
        running = true
        thread = Thread({
            var rec: AudioRecord? = null
            try {
                val min = AudioRecord.getMinBufferSize(
                    PcmSource.SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
                rec = AudioRecord(
                    MediaRecorder.AudioSource.VOICE_RECOGNITION, PcmSource.SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
                    maxOf(min, PcmSource.CHUNK * 2 * 4))
                check(rec.state == AudioRecord.STATE_INITIALIZED) { "AudioRecord not initialised" }
                rec.startRecording()
                val shorts = ShortArray(PcmSource.CHUNK)
                val floats = FloatArray(PcmSource.CHUNK)
                while (running) {
                    val n = rec.read(shorts, 0, shorts.size)
                    if (n < 0) error("AudioRecord.read=$n")
                    for (i in 0 until n) floats[i] = shorts[i] / 32768f
                    sink.onLevel(PcmSource.rms(floats, n))
                    sink.onPcm(floats, n)
                }
            } catch (t: Throwable) {
                if (running) sink.onError(t)
            } finally {
                rec?.run { runCatching { stop() }; release() }
            }
        }, "ik-mic").apply { start() }
    }

    override fun stop() {
        running = false
        thread?.join(500)
        thread = null
    }
}

/**
 * Debug-only stand-in for the microphone: plays a 16 kHz mono 16-bit WAV in real time,
 * then keeps sending silence, like a mic during a pause, until stop().
 */
class WavFileSource(private val file: File) : PcmSource {
    @Volatile private var running = false
    private var thread: Thread? = null

    override fun start(sink: PcmSource.Sink) {
        running = true
        thread = Thread({
            try {
                val pcm = readWav16kMono(file)
                val buf = FloatArray(PcmSource.CHUNK)
                var pos = 0
                val t0 = SystemClock.elapsedRealtime()
                var sent = 0L
                while (running) {
                    val n = PcmSource.CHUNK
                    for (i in 0 until n) buf[i] = if (pos + i < pcm.size) pcm[pos + i] else 0f
                    pos += n
                    sink.onLevel(PcmSource.rms(buf, n))
                    sink.onPcm(buf, n)
                    sent += n
                    val due = t0 + sent * 1000 / PcmSource.SAMPLE_RATE
                    val wait = due - SystemClock.elapsedRealtime()
                    if (wait > 0) Thread.sleep(wait)
                }
            } catch (_: InterruptedException) {
            } catch (t: Throwable) {
                if (running) sink.onError(t)
            }
        }, "ik-wav").apply { start() }
    }

    override fun stop() {
        running = false
        thread?.interrupt()
        thread?.join(500)
        thread = null
    }

    companion object {
        fun readWav16kMono(file: File): FloatArray {
            DataInputStream(FileInputStream(file).buffered()).use { s ->
                val header = ByteArray(12)
                s.readFully(header)
                require(String(header, 0, 4) == "RIFF" && String(header, 8, 4) == "WAVE") { "not a WAV" }
                var channels = 0
                var rate = 0
                var bits = 0
                while (true) {
                    val id = ByteArray(4).also { s.readFully(it) }
                    val size = Integer.reverseBytes(s.readInt())
                    val body = ByteArray(size).also { s.readFully(it) }
                    if (size % 2 == 1) s.skipBytes(1)
                    val bb = ByteBuffer.wrap(body).order(ByteOrder.LITTLE_ENDIAN)
                    when (String(id)) {
                        "fmt " -> { bb.short; channels = bb.short.toInt(); rate = bb.int; bb.int; bb.short; bits = bb.short.toInt() }
                        "data" -> {
                            require(channels == 1 && rate == PcmSource.SAMPLE_RATE && bits == 16) {
                                "need 16 kHz mono 16-bit, got ${rate}Hz ${channels}ch ${bits}bit"
                            }
                            return FloatArray(size / 2) { bb.short / 32768f }
                        }
                    }
                }
            }
        }
    }
}

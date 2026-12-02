package ru.involta.keyboard.speech

import android.content.Context
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

data class ModelFile(val name: String, val sha256: String, val size: Long)

data class ModelSpec(
    val id: String,
    val title: String,
    val license: String,
    val baseUrl: String,
    val files: List<ModelFile>,
) {
    val totalBytes: Long get() = files.sumOf { it.size }
}

object Models {
    /** sherpa-onnx export of GigaAM v4 e2e RNNT (MIT), pinned to an HF revision; sha256 = HF LFS oids. */
    val GIGAAM_V4 = ModelSpec(
        id = "gigaam-v4-e2e-rnnt-ru-en-2026-11-28",
        title = "GigaAM v4 e2e RNNT (RU+EN), int8",
        license = "MIT",
        baseUrl = "https://huggingface.co/csukuangfj/sherpa-onnx-nemo-transducer-punct-giga-am-v4-ru-en-2026-11-28/" +
            "resolve/963201ca6ea635f0c37efa8b1d1ab62f9b47cdb1/",
        files = listOf(
            ModelFile("tokens.txt", "4af4f59269ff664ea6a55838b12fa0cb5e07bd5e019202b4d38b3fbc9275e923", 9_982),
            ModelFile("decoder.onnx", "af4b2b18119edd8886f7f1707e425fdf6d33b04fecee10694946c097b75073d2", 4_600_143),
            ModelFile("joiner.onnx", "5dd00da87105cefba92ee239a04d6e1fdb8b22c3e8240223aa435da732828aee", 2_712_927),
            ModelFile("encoder.int8.onnx", "fb46dc31e87e4984dae9a2505dceb2cb9bf7b45dc12992dd09425dc0a773ce9d", 240_077_125),
        ),
    )
}

/**
 * App-private model storage (no backup). A model counts as installed only after every
 * file has been hashed against its pin; the marker records that verification.
 */
class ModelStore(context: Context) {
    private val root = File(context.applicationContext.noBackupFilesDir, "models")

    fun dir(spec: ModelSpec) = File(root, spec.id)
    private fun marker(spec: ModelSpec) = File(dir(spec), ".verified")

    fun isInstalled(spec: ModelSpec): Boolean {
        val m = marker(spec)
        if (!m.exists()) return false
        val expected = spec.files.joinToString("\n") { "${it.name} ${it.sha256}" }
        return m.readText() == expected && spec.files.all { File(dir(spec), it.name).length() == it.size }
    }

    fun delete(spec: ModelSpec) {
        dir(spec).deleteRecursively()
    }

    /** Downloads and verifies every file; throws on network or hash failure. */
    fun download(spec: ModelSpec, progress: (done: Long, total: Long) -> Unit, cancelled: () -> Boolean) {
        val d = dir(spec).apply { mkdirs() }
        marker(spec).delete()
        var doneBefore = 0L
        for (f in spec.files) {
            val target = File(d, f.name)
            if (target.length() == f.size && sha256(target) == f.sha256) {
                doneBefore += f.size
                progress(doneBefore, spec.totalBytes)
                continue
            }
            val part = File(d, f.name + ".part")
            val md = MessageDigest.getInstance("SHA-256")
            var attempt = 0
            while (true) {
                try {
                    fetch(spec.baseUrl + f.name, part, md, { got -> progress(doneBefore + got, spec.totalBytes) }, cancelled)
                    break
                } catch (e: java.io.IOException) {
                    // Resumes from the bytes already on disk (HTTP Range); gives up after a few tries.
                    if (++attempt >= 5 || cancelled()) throw e
                    Thread.sleep(1000L * attempt)
                }
            }
            val hex = md.digest().toHex()
            if (hex != f.sha256) {
                part.delete()
                error("sha256 mismatch for ${f.name}: $hex")
            }
            check(part.renameTo(target)) { "rename failed for ${f.name}" }
            doneBefore += f.size
        }
        marker(spec).writeText(spec.files.joinToString("\n") { "${it.name} ${it.sha256}" })
    }

    /** Appends to [part] from its current length; [md] ends up covering the whole file. */
    private fun fetch(url: String, part: File, md: MessageDigest, progress: (Long) -> Unit, cancelled: () -> Boolean) {
        md.reset()
        var have = part.length()
        if (have > 0) part.inputStream().use { input -> update(md, input) }
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.instanceFollowRedirects = true
        conn.connectTimeout = 15_000
        conn.readTimeout = 30_000
        if (have > 0) conn.setRequestProperty("Range", "bytes=$have-")
        try {
            val code = conn.responseCode
            if (code == 200 && have > 0) {
                // Server ignored the range: start over.
                md.reset()
                part.delete()
                have = 0
            } else if (code != 200 && code != 206) {
                error("HTTP $code for $url")
            }
            conn.inputStream.use { input ->
                java.io.FileOutputStream(part, true).use { out ->
                    val buf = ByteArray(1 shl 16)
                    var got = have
                    while (true) {
                        if (cancelled()) throw InterruptedException("cancelled")
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        md.update(buf, 0, n)
                        got += n
                        progress(got)
                    }
                }
            }
        } finally {
            conn.disconnect()
        }
    }

    companion object {
        private fun update(md: MessageDigest, input: java.io.InputStream) {
            val buf = ByteArray(1 shl 16)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }

        fun sha256(file: File): String {
            val md = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buf = ByteArray(1 shl 16)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    md.update(buf, 0, n)
                }
            }
            return md.digest().toHex()
        }

        private fun ByteArray.toHex() = joinToString("") { "%02x".format(it) }
    }
}

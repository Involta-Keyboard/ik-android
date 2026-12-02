package ru.involta.keyboard.dictionary.morph

import android.content.Context
import ru.involta.keyboard.dictionary.FormLookup
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.zip.ZipInputStream

/**
 * Optional morphology download (Q17 default: OpenCorpora as a separate CC BY-SA data file, sha256-pinned).
 * Same discipline as the ASR model: app-private no-backup storage, pinned URL and sha256, a
 * `.verified` marker written only after every extracted file matched its own sha256.
 * The files are extracted byte-for-byte and never modified.
 */
class MorphStore(context: Context) {
    private val root = File(context.applicationContext.noBackupFilesDir, "morph")
    val dir = File(root, MorphData.version)
    private val marker = File(dir, ".verified")

    fun isInstalled(): Boolean {
        if (!marker.isFile || marker.readText() != expectedMarker()) return false
        return MorphData.entries.all { File(dir, it.name).length() == it.size }
    }

    fun delete() {
        root.deleteRecursively()
        cached = null
    }

    /** Downloads the wheel, verifies it, extracts the needed entries; throws on any mismatch. */
    fun download(progress: (Long, Long) -> Unit, cancelled: () -> Boolean) {
        dir.mkdirs()
        marker.delete()
        val wheel = File(root, "wheel.part")
        val md = MessageDigest.getInstance("SHA-256")
        val conn = URL(MorphData.url).openConnection() as HttpURLConnection
        conn.connectTimeout = 15_000
        conn.readTimeout = 30_000
        try {
            check(conn.responseCode == 200) { "HTTP ${conn.responseCode}" }
            conn.inputStream.use { input ->
                wheel.outputStream().use { out ->
                    val buf = ByteArray(1 shl 16)
                    var got = 0L
                    while (true) {
                        if (cancelled()) throw InterruptedException("cancelled")
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        md.update(buf, 0, n)
                        got += n
                        progress(got, MorphData.size)
                    }
                }
            }
        } finally {
            conn.disconnect()
        }
        val hex = hex(md.digest())
        if (hex != MorphData.sha256 || wheel.length() != MorphData.size) {
            wheel.delete()
            error("sha256 mismatch for the morphology package: $hex")
        }
        val wanted = MorphData.entries.associateBy { it.path }
        ZipInputStream(wheel.inputStream().buffered()).use { zip ->
            while (true) {
                val e = zip.nextEntry ?: break
                val spec = wanted[e.name] ?: continue
                val target = File(dir, spec.name)
                val emd = MessageDigest.getInstance("SHA-256")
                target.outputStream().use { out ->
                    val buf = ByteArray(1 shl 16)
                    while (true) {
                        val n = zip.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        emd.update(buf, 0, n)
                    }
                }
                check(hex(emd.digest()) == spec.sha256) { "sha256 mismatch for ${spec.name}" }
            }
        }
        wheel.delete()
        check(MorphData.entries.all { File(dir, it.name).length() == it.size }) { "morphology package is incomplete" }
        marker.writeText(expectedMarker())
        cached = null
    }

    /** Form lookup over the installed data, or [FormLookup.NONE]. Forms keep «е» when the input has no «ё». */
    fun lookup(): FormLookup {
        cached?.let { return it }
        if (!isInstalled()) return FormLookup.NONE.also { cached = it }
        val lex = MorphLexicon(dir)
        val f = FormLookup { word ->
            val forms = runCatching { lex.forms(word, FORMS_LIMIT) }.getOrDefault(emptyList())
            if (word.contains('ё') || word.contains('Ё')) forms else forms.map { it.replace('ё', 'е').replace('Ё', 'Е') }.distinct()
        }
        cached = f
        return f
    }

    private fun expectedMarker() = MorphData.entries.joinToString("\n") { "${it.name} ${it.sha256}" }

    companion object {
        /** Wide enough to reach the second lexeme of «встречу» (встретить, встреча); the drum ranks them. */
        const val FORMS_LIMIT = 200

        @Volatile private var cached: FormLookup? = null

        private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
    }
}

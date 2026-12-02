package ru.involta.keyboard.dictionary.morph

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel

/**
 * Read-only port of the parts of DAWG-Python (dawg_python 0.7.2, `wrapper.py` + `dawgs.py`)
 * that pymorphy3 uses for exact word lookup in `words.dawg` (a RecordDAWG with format ">HH").
 *
 * File layout (little-endian, as written by the dawgdic C++ builder on x86/arm):
 *   u32 dictUnitCount, dictUnitCount x u32 units,
 *   u32 guideUnitCount, guideUnitCount x (u8 child, u8 sibling).
 * A key is stored as `utf8(word) + 0x01 + base64(payload)`; one key may carry several payloads.
 *
 * The file is memory-mapped, so it costs no Java heap.
 */
internal class BytesDawg private constructor(private val buf: ByteBuffer) {
    private val unitCount: Int = buf.getInt(0)
    private val guideBase: Int = 4 + 4 * unitCount + 4
    private val guideCount: Int = buf.getInt(4 + 4 * unitCount)

    private fun unit(index: Int): Int = buf.getInt(4 + 4 * index)

    private fun hasValue(index: Int): Boolean = unit(index) and HAS_LEAF_BIT != 0

    /** Returns the child index for [label] or -1. Mirrors `Dictionary.follow_char`. */
    private fun followChar(label: Int, index: Int): Int {
        val base = unit(index)
        val next = index xor offset(base) xor label
        if (next < 0 || next >= unitCount) return -1
        if (unit(next) and LABEL_MASK != label) return -1
        return next
    }

    private fun followBytes(bytes: ByteArray, start: Int): Int {
        var index = start
        for (b in bytes) {
            index = followChar(b.toInt() and 0xFF, index)
            if (index < 0) return -1
        }
        return index
    }

    private fun guideChild(index: Int): Int = buf.get(guideBase + 2 * index).toInt() and 0xFF
    private fun guideSibling(index: Int): Int = buf.get(guideBase + 2 * index + 1).toInt() and 0xFF

    /** All payloads (base64-decoded) under the separator node [index]; port of `Completer`. */
    private fun payloads(index: Int): List<ByteArray> {
        val res = ArrayList<ByteArray>(2)
        if (guideCount == 0) return res
        val key = ByteArrayBuilder()
        val stack = IntArrayStack()
        stack.push(index)
        var lastIndex = ROOT

        fun follow(label: Int, from: Int): Int {
            val next = followChar(label, from)
            if (next < 0) return -1
            key.add(label)
            stack.push(next)
            return next
        }

        fun findTerminal(start: Int): Boolean {
            var i = start
            while (!hasValue(i)) {
                val label = guideChild(i)
                i = followChar(label, i)
                if (i < 0) return false
                key.add(label)
                stack.push(i)
            }
            lastIndex = i
            return true
        }

        fun next(): Boolean {
            if (stack.isEmpty()) return false
            var i = stack.peek()
            if (lastIndex != ROOT) {
                val childLabel = guideChild(i)
                if (childLabel != 0) {
                    i = follow(childLabel, i)
                    if (i < 0) return false
                } else {
                    while (true) {
                        val siblingLabel = guideSibling(i)
                        if (key.size > 0) key.pop()
                        stack.pop()
                        if (stack.isEmpty()) return false
                        i = stack.peek()
                        if (siblingLabel != 0) {
                            i = follow(siblingLabel, i)
                            if (i < 0) return false
                            break
                        }
                    }
                }
            }
            return findTerminal(i)
        }

        while (next()) res.add(Base64Lite.decode(key.bytes, key.size))
        return res
    }

    /**
     * Port of `BytesDAWG.similar_items`: every stored variant of [key] where any char listed in
     * [replaces] may also be read as its replacement (pymorphy3 for Russian: 'е' -> 'ё').
     * The exact spelling, when stored, comes first.
     */
    fun similarItems(key: String, replaces: Map<Char, Char>): List<Pair<String, List<ByteArray>>> {
        if (key.isEmpty()) return emptyList()
        val steps = Array(key.length) { key[it].toString().toByteArray(Charsets.UTF_8) }
        val repl = HashMap<Int, ByteArray>()
        for ((i, c) in key.withIndex()) {
            val r = replaces[c] ?: continue
            repl[i] = r.toString().toByteArray(Charsets.UTF_8)
        }
        return similar("", key, ROOT, steps, repl, replaces)
    }

    private fun similar(
        currentPrefix: String,
        key: String,
        startIndex: Int,
        steps: Array<ByteArray>,
        repl: Map<Int, ByteArray>,
        replaces: Map<Char, Char>,
    ): List<Pair<String, List<ByteArray>>> {
        val res = ArrayList<Pair<String, List<ByteArray>>>()
        val startPos = currentPrefix.length
        var wordPos = startPos
        var index = startIndex
        while (wordPos < key.length) {
            val rb = repl[wordPos]
            if (rb != null) {
                val nextIndex = followBytes(rb, index)
                if (nextIndex > 0) {
                    val prefix = currentPrefix + key.substring(startPos, wordPos) + replaces.getValue(key[wordPos])
                    res += similar(prefix, key, nextIndex, steps, repl, replaces)
                }
            }
            index = followBytes(steps[wordPos], index)
            if (index <= 0) return res
            wordPos++
        }
        val sep = followChar(PAYLOAD_SEPARATOR, index)
        if (sep > 0) res.add(0, (currentPrefix + key.substring(startPos)) to payloads(sep))
        return res
    }

    companion object {
        private const val ROOT = 0
        private const val PAYLOAD_SEPARATOR = 0x01
        private const val HAS_LEAF_BIT = 1 shl 8
        private const val EXTENSION_BIT = 1 shl 9
        private const val LABEL_MASK = (1 shl 31) or 0xFF

        /** `units.offset`: (base >> 10) << ((base & EXTENSION_BIT) >> 6), 32-bit unsigned. */
        private fun offset(base: Int): Int = (base ushr 10) shl ((base and EXTENSION_BIT) ushr 6)

        fun open(file: File): BytesDawg = BytesDawg(mapLittleEndian(file))
    }
}

internal fun mapLittleEndian(file: File): ByteBuffer =
    RandomAccessFile(file, "r").use { raf ->
        raf.channel.map(FileChannel.MapMode.READ_ONLY, 0, raf.length()).order(ByteOrder.LITTLE_ENDIAN)
    }

private class ByteArrayBuilder {
    var bytes = ByteArray(16)
    var size = 0
    fun add(b: Int) {
        if (size == bytes.size) bytes = bytes.copyOf(size * 2)
        bytes[size++] = b.toByte()
    }
    fun pop() { size-- }
}

private class IntArrayStack {
    private var a = IntArray(32)
    private var n = 0
    fun push(v: Int) {
        if (n == a.size) a = a.copyOf(n * 2)
        a[n++] = v
    }
    fun pop() { n-- }
    fun peek(): Int = a[n - 1]
    fun isEmpty(): Boolean = n == 0
}

/** Minimal standard-alphabet base64 decoder (java.util.Base64 needs API 26, minSdk is 24). */
internal object Base64Lite {
    private val table = IntArray(128) { -1 }.also { t ->
        val abc = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
        for (i in abc.indices) t[abc[i].code] = i
    }

    fun decode(src: ByteArray, len: Int): ByteArray {
        val out = ByteArray(len / 4 * 3)
        var o = 0
        var acc = 0
        var bits = 0
        for (i in 0 until len) {
            val c = src[i].toInt() and 0x7F
            if (c == '='.code || c == '\n'.code) continue
            val v = table[c]
            require(v >= 0) { "bad base64 byte $c" }
            acc = (acc shl 6) or v
            bits += 6
            if (bits >= 8) {
                bits -= 8
                out[o++] = (acc shr bits).toByte()
                acc = acc and ((1 shl bits) - 1)
            }
        }
        return if (o == out.size) out else out.copyOf(o)
    }
}

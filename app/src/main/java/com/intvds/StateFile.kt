package com.intvds

import java.io.ByteArrayOutputStream
import java.util.zip.Inflater

/**
 * RetroArch save-state files, so states move between INTVDS and RetroArch's FreeIntv core.
 * Checked against RetroArch's tasks/task_save.c and libretro-common/streams/rzip_stream.c.
 *
 * Writing: "RASTATE" + version 1, then blocks of [4-char id][u32 LE size][data, zero-padded
 * to a multiple of 8]: one "MEM " block with the core's state, then an empty "END " block.
 * That is then compressed the way RetroArch does by default (RZIP v1: zlib chunks), which
 * shrinks a FreeIntv state from about 600 KB to about 16 KB.
 *
 * Reading accepts compressed or uncompressed files, and old raw core-data files.
 */
object StateFile {

    fun encode(core: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(core.size + 32)
        out.write("RASTATE".toByteArray(Charsets.US_ASCII))
        out.write(1)
        block(out, "MEM ", core)
        block(out, "END ", ByteArray(0))
        return rzip(out.toByteArray())
    }

    /** RZIP v1: "#RZIPv" 1 "#", u32 LE chunk size, u64 LE total size, then [u32 LE size][zlib] chunks. */
    private fun rzip(data: ByteArray): ByteArray {
        val chunk = 128 * 1024   // RetroArch's default chunk size
        val out = ByteArrayOutputStream(data.size / 8 + 64)
        out.write(RZIP_MAGIC); out.write(1); out.write(35)
        le(out, chunk.toLong(), 4); le(out, data.size.toLong(), 8)
        val buf = ByteArray(chunk * 2)
        var p = 0
        while (p < data.size) {
            val n = minOf(chunk, data.size - p)
            val def = java.util.zip.Deflater(6)
            def.setInput(data, p, n); def.finish()
            val c = ByteArrayOutputStream(n / 4 + 64)
            while (!def.finished()) c.write(buf, 0, def.deflate(buf))
            def.end()
            le(out, c.size().toLong(), 4)
            c.writeTo(out)
            p += n
        }
        return out.toByteArray()
    }

    private fun le(out: ByteArrayOutputStream, v: Long, bytes: Int) {
        for (i in 0 until bytes) out.write(((v shr (8 * i)) and 0xFF).toInt())
    }

    /** The core state inside a RetroArch state file, or null if it isn't one we can read. */
    fun decode(file: ByteArray): ByteArray? {
        val data = if (startsWith(file, RZIP_MAGIC) && file.size >= 20 && file[6].toInt() == 1) unzip(file) ?: return null else file
        if (!startsWith(data, "RASTATE".toByteArray(Charsets.US_ASCII))) return data   // old format: raw core data
        var p = 8
        while (p + 8 <= data.size) {
            val id = String(data, p, 4, Charsets.US_ASCII)
            val size = u32(data, p + 4).toInt()
            p += 8
            if (id == "END ") break
            if (size < 0 || size > data.size - p) return null
            if (id == "MEM ") return data.copyOfRange(p, p + size)
            p += minOf((size + 7) and 7.inv(), data.size - p)
        }
        return null
    }

    private fun block(out: ByteArrayOutputStream, id: String, data: ByteArray) {
        out.write(id.toByteArray(Charsets.US_ASCII))
        val n = data.size
        out.write(n and 0xFF); out.write((n shr 8) and 0xFF); out.write((n shr 16) and 0xFF); out.write((n shr 24) and 0xFF)
        out.write(data)
        repeat(((n + 7) and 7.inv()) - n) { out.write(0) }
    }

    /** RZIP v1: 20-byte header, then chunks of [u32 LE compressed size][zlib stream]. */
    private fun unzip(file: ByteArray): ByteArray? {
        val total = u64(file, 12)
        if (total <= 0 || total > 64L * 1024 * 1024) return null
        val out = ByteArrayOutputStream(total.toInt())
        var p = 20
        val buf = ByteArray(64 * 1024)
        while (p + 4 <= file.size && out.size() < total) {
            val n = u32(file, p).toInt()
            p += 4
            if (n <= 0 || n > file.size - p) return null
            val inf = Inflater()
            try {
                inf.setInput(file, p, n)
                while (!inf.finished()) {
                    val got = inf.inflate(buf)
                    if (got == 0 && (inf.needsInput() || inf.needsDictionary())) break
                    out.write(buf, 0, got)
                }
            } catch (_: java.util.zip.DataFormatException) {
                return null
            } finally { inf.end() }
            p += n
        }
        return if (out.size().toLong() == total) out.toByteArray() else null
    }

    private val RZIP_MAGIC = byteArrayOf(35, 82, 90, 73, 80, 118)   // "#RZIPv" (then version, "#")

    private fun startsWith(a: ByteArray, prefix: ByteArray) =
        a.size >= prefix.size && prefix.indices.all { a[it] == prefix[it] }

    private fun u32(a: ByteArray, i: Int): Long =
        (a[i].toLong() and 0xFF) or ((a[i + 1].toLong() and 0xFF) shl 8) or
            ((a[i + 2].toLong() and 0xFF) shl 16) or ((a[i + 3].toLong() and 0xFF) shl 24)

    private fun u64(a: ByteArray, i: Int): Long = u32(a, i) or (u32(a, i + 4) shl 32)
}

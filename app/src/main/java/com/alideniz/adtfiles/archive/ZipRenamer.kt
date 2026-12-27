package com.alideniz.adtfiles.archive

import com.alideniz.adtfiles.ops.TaskContext
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.io.RandomAccessFile

/**
 * Zip içindeki adları, sıkışık veriye hiç dokunmadan değiştirir: her girdinin baytları olduğu gibi kopyalanır,
 * yalnızca adın geçtiği iki başlık yeniden yazılır. Böylece şifreli, akışla yazılmış ya da başka programların
 * ürettiği zip'lerde de çalışır ve hızı arşivi kopyalamak kadardır.
 *
 * Yeni adlar her zaman UTF-8 yazılır ve UTF-8 bayrağı konur; yoksa Türkçe harfler açınca bozuk çıkardı.
 */
internal object ZipRenamer {
    private const val LOCAL = 0x04034b50L
    private const val CENTRAL = 0x02014b50L
    private const val END = 0x06054b50L
    private const val END64 = 0x06064b50L
    private const val END64_LOCATOR = 0x07064b50L
    private const val FLAG_UTF8 = 0x0800
    private const val MAX32 = 0xFFFFFFFFL
    private const val EXTRA_ZIP64 = 0x0001
    /** Info-ZIP'in "asıl ad" alanı: eski adı taşır, yeni adla çelişir. */
    private const val EXTRA_UNICODE_PATH = 0x7075

    private fun ByteArray.u16(i: Int) = (this[i].toInt() and 0xFF) or ((this[i + 1].toInt() and 0xFF) shl 8)
    private fun ByteArray.u32(i: Int) = u16(i).toLong() or (u16(i + 2).toLong() shl 16)
    private fun ByteArray.u64(i: Int) = u32(i) or (u32(i + 4) shl 32)
    private fun ByteArray.put16(i: Int, v: Int) { this[i] = v.toByte(); this[i + 1] = (v shr 8).toByte() }
    private fun ByteArray.put32(i: Int, v: Long) { put16(i, v.toInt() and 0xFFFF); put16(i + 2, (v shr 16).toInt() and 0xFFFF) }
    private fun ByteArray.put64(i: Int, v: Long) { put32(i, v and MAX32); put32(i + 4, v ushr 32) }

    private fun odd(why: String): Nothing = throw IOException("Bu zip'te ad değiştirilemiyor ($why); arşiv olduğu gibi duruyor")

    private class Central(val bytes: ByteArray, val offset: Long, /** zip64 alanındaki konumun yeri; yoksa -1 */ val offset64At: Int) {
        val nameLen = bytes.u16(28)
        val extraLen = bytes.u16(30)
        var newOffset = 0L
        val isDirName: Boolean get() = nameLen > 0 && bytes[46 + nameLen - 1].toInt().toChar().let { it == '/' || it == '\\' }
    }

    /** Ek alanlardan [EXTRA_UNICODE_PATH]'i atar. */
    private fun cleanExtra(b: ByteArray, from: Int, len: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream(len)
        var i = from
        val end = from + len
        while (i + 4 <= end) {
            val size = b.u16(i + 2)
            if (i + 4 + size > end) break
            if (b.u16(i) != EXTRA_UNICODE_PATH) out.write(b, i, 4 + size)
            i += 4 + size
        }
        if (i < end) out.write(b, i, end - i) // hizalama dolgusu vb.
        return out.toByteArray()
    }

    /**
     * [src]'yi [dst]'ye kopyalar; [names] merkezi dizindeki sıra numarasından yeni (normalleştirilmiş) yola.
     * [count] beklenen girdi sayısıdır: dizin farklı okunduysa numaralar kayar, o yüzden durulur.
     */
    fun rename(src: File, dst: File, names: Map<Int, String>, count: Int, ctx: TaskContext) {
        RandomAccessFile(src, "r").use { raf ->
            val length = raf.length()
            // --- son kayıt
            val tail = ByteArray(minOf(length, 65557L).toInt())
            raf.seek(length - tail.size)
            raf.readFully(tail)
            var e = tail.size - 22
            while (e >= 0 && !(tail.u32(e) == END && e + 22 + tail.u16(e + 20) <= tail.size)) e--
            if (e < 0) odd("dizin bulunamadı")
            val endPos = length - tail.size + e
            val end = tail.copyOfRange(e, tail.size)
            if (end.u16(4) != 0 || end.u16(6) != 0) odd("bölünmüş arşiv")
            var entries = end.u16(10).toLong()
            var cdSize = end.u32(12)
            var cdOffset = end.u32(16)
            var end64: ByteArray? = null
            if (endPos >= 20) {
                val loc = ByteArray(20)
                raf.seek(endPos - 20)
                raf.readFully(loc)
                if (loc.u32(0) == END64_LOCATOR) {
                    val at = loc.u64(8)
                    if (at < 0 || at > endPos - 76) odd("bozuk zip64 dizini")
                    val head = ByteArray((endPos - 20 - at).toInt())
                    raf.seek(at)
                    raf.readFully(head)
                    if (head.u32(0) != END64) odd("bozuk zip64 dizini")
                    entries = head.u64(32)
                    cdSize = head.u64(40)
                    cdOffset = head.u64(48)
                    end64 = head
                }
            }
            if (entries != count.toLong()) odd("girdi sayısı tutmuyor")
            if (cdOffset + cdSize > endPos || cdSize > Int.MAX_VALUE / 2) odd("dizin beklenen yerde değil")

            // --- merkezi dizin
            val cd = ByteArray(cdSize.toInt())
            raf.seek(cdOffset)
            raf.readFully(cd)
            val list = ArrayList<Central>(count)
            var p = 0
            repeat(count) {
                if (p + 46 > cd.size || cd.u32(p) != CENTRAL) odd("bozuk dizin")
                val n = cd.u16(p + 28)
                val x = cd.u16(p + 30)
                val total = 46 + n + x + cd.u16(p + 32)
                if (p + total > cd.size) odd("bozuk dizin")
                val rec = cd.copyOfRange(p, p + total)
                var off = rec.u32(42)
                var at = -1
                if (off == MAX32) {
                    // Konum zip64 alanında: önündeki boyutlar yalnızca 32 bitte sığmadıysa yazılıdır.
                    var i = 46 + n
                    while (i + 4 <= 46 + n + x) {
                        if (rec.u16(i) == EXTRA_ZIP64) {
                            at = i + 4 + (if (rec.u32(24) == MAX32) 8 else 0) + (if (rec.u32(20) == MAX32) 8 else 0)
                            if (at + 8 > i + 4 + rec.u16(i + 2)) odd("bozuk zip64 alanı")
                            off = rec.u64(at)
                            break
                        }
                        i += 4 + rec.u16(i + 2)
                    }
                    if (at < 0) odd("bozuk zip64 alanı")
                }
                list.add(Central(rec, off, at))
                p += total
            }

            // --- veri: girdiler diskteki sırayla, aralarındaki her bayt korunarak
            BufferedOutputStream(FileOutputStream(dst), 256 * 1024).use { out ->
                val order = list.indices.sortedBy { list[it].offset }
                val buf = ByteArray(256 * 1024)
                var pos = 0L
                var written = 0L
                fun copyUntil(limit: Long) {
                    raf.seek(pos)
                    while (pos < limit) {
                        ctx.ensureActive()
                        val r = raf.read(buf, 0, minOf(buf.size.toLong(), limit - pos).toInt())
                        if (r <= 0) odd("dosya erken bitti")
                        out.write(buf, 0, r)
                        pos += r
                        written += r
                        ctx.progress(pos, length, src.name)
                    }
                }
                val renamed = HashMap<Int, ByteArray>()
                for ((i, n) in names) {
                    val text = if (list[i].isDirName) "$n/" else n
                    val b = text.toByteArray(Charsets.UTF_8)
                    if (b.size > 0xFFFF) throw IOException("Ad çok uzun")
                    renamed[i] = b
                }
                val head = ByteArray(30)
                for (i in order) {
                    val c = list[i]
                    if (c.offset < pos || c.offset + 30 > cdOffset) odd("girdiler iç içe")
                    copyUntil(c.offset)
                    c.newOffset = written
                    val name = renamed[i] ?: continue
                    raf.seek(c.offset)
                    raf.readFully(head)
                    if (head.u32(0) != LOCAL) odd("bozuk girdi başlığı")
                    val n = head.u16(26)
                    val x = ByteArray(head.u16(28))
                    raf.seek(c.offset + 30 + n)
                    raf.readFully(x)
                    val extra = cleanExtra(x, 0, x.size)
                    head.put16(6, head.u16(6) or FLAG_UTF8)
                    head.put16(26, name.size)
                    head.put16(28, extra.size)
                    out.write(head)
                    out.write(name)
                    out.write(extra)
                    written += 30 + name.size + extra.size
                    pos = c.offset + 30 + n + x.size
                }
                copyUntil(cdOffset)

                // --- yeni dizin
                val newCdOffset = written
                for ((i, c) in list.withIndex()) written += writeCentral(out, c, renamed[i])
                val newCdSize = written - newCdOffset
                end64?.let { h ->
                    val at = written
                    h.put64(40, newCdSize)
                    h.put64(48, newCdOffset)
                    out.write(h)
                    val loc = ByteArray(20)
                    raf.seek(endPos - 20)
                    raf.readFully(loc)
                    loc.put64(8, at)
                    out.write(loc)
                }
                if (end.u32(12) != MAX32) { if (newCdSize >= MAX32) odd("çok büyük"); end.put32(12, newCdSize) }
                if (end.u32(16) != MAX32) { if (newCdOffset >= MAX32) odd("çok büyük"); end.put32(16, newCdOffset) }
                out.write(end)
            }
        }
    }

    private fun writeCentral(out: OutputStream, c: Central, name: ByteArray?): Int {
        val b = c.bytes
        if (c.offset64At >= 0) b.put64(c.offset64At, c.newOffset)
        else { if (c.newOffset >= MAX32) odd("çok büyük"); b.put32(42, c.newOffset) }
        if (name == null) {
            out.write(b)
            return b.size
        }
        val extra = cleanExtra(b, 46 + c.nameLen, c.extraLen)
        val comment = b.copyOfRange(46 + c.nameLen + c.extraLen, b.size)
        b.put16(8, b.u16(8) or FLAG_UTF8)
        b.put16(28, name.size)
        b.put16(30, extra.size)
        out.write(b, 0, 46)
        out.write(name)
        out.write(extra)
        out.write(comment)
        return 46 + name.size + extra.size + comment.size
    }
}

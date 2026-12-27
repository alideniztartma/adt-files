package com.alideniz.adtfiles.archive

import com.alideniz.adtfiles.ops.TaskContext
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.io.RandomAccessFile

/**
 * Zip'i, duran girdilerin sıkışık verisine hiç dokunmadan düzenler: her girdinin baytları olduğu gibi kopyalanır,
 * silinenler atlanır, adı değişenlerin yalnızca iki başlığı yeniden yazılır, eklenenler hazır bir zip'ten aynı
 * yolla alınır. Böylece şifreli, akışla yazılmış ya da başka programların ürettiği zip'lerde de çalışır, eklenen
 * dosya arşivin şifreleme türünü korur ve hızı arşivi kopyalamak kadardır.
 *
 * Yeni adlar her zaman UTF-8 yazılır ve UTF-8 bayrağı konur; yoksa Türkçe harfler açınca bozuk çıkardı.
 */
internal object ZipEditor {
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

    private fun odd(why: String): Nothing = throw IOException("Bu zip düzenlenemiyor ($why); olduğu gibi duruyor")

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

    /** Okunmuş dizin: girdiler merkezi dizindeki sırayla. */
    private class Dir(val raf: RandomAccessFile, val list: List<Central>, val start: Long, val end: ByteArray, val zip64: Boolean)

    private fun read(raf: RandomAccessFile): Dir {
        val length = raf.length()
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
        var zip64 = false
        if (endPos >= 20) {
            val loc = ByteArray(20)
            raf.seek(endPos - 20)
            raf.readFully(loc)
            if (loc.u32(0) == END64_LOCATOR) {
                val at = loc.u64(8)
                if (at < 0 || at > endPos - 76) odd("bozuk zip64 dizini")
                val head = ByteArray(56)
                raf.seek(at)
                raf.readFully(head)
                if (head.u32(0) != END64) odd("bozuk zip64 dizini")
                entries = head.u64(32)
                cdSize = head.u64(40)
                cdOffset = head.u64(48)
                zip64 = true
            }
        }
        if (cdOffset < 0 || cdSize < 0 || cdOffset + cdSize > endPos || cdSize > Int.MAX_VALUE / 2) odd("dizin beklenen yerde değil")
        val cd = ByteArray(cdSize.toInt())
        raf.seek(cdOffset)
        raf.readFully(cd)
        val list = ArrayList<Central>()
        var p = 0
        while (list.size < entries) {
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
                val f = zip64Field(rec, 46 + n, x)
                if (f >= 0) {
                    at = f + 4 + (if (rec.u32(24) == MAX32) 8 else 0) + (if (rec.u32(20) == MAX32) 8 else 0)
                    if (at + 8 > f + 4 + rec.u16(f + 2)) odd("bozuk zip64 alanı")
                    off = rec.u64(at)
                }
                if (at < 0) odd("bozuk zip64 alanı")
            }
            list.add(Central(rec, off, at))
            p += total
        }
        return Dir(raf, list, cdOffset, end, zip64)
    }

    /** Ek alanlar içinde zip64 alanının başı; yoksa -1. */
    private fun zip64Field(b: ByteArray, from: Int, len: Int): Int {
        var i = from
        while (i + 4 <= from + len) {
            if (b.u16(i) == EXTRA_ZIP64) return i
            i += 4 + b.u16(i + 2)
        }
        return -1
    }

    /**
     * [src]'yi [dst]'ye kopyalar. [names]: sıra numarası → yeni (normalleştirilmiş) yol; [drop]: silinecekler;
     * [add]: girdileri sona eklenecek hazır zip. [count] beklenen girdi sayısıdır: dizin farklı okunduysa
     * numaralar kayar, o yüzden durulur.
     */
    fun edit(src: File, dst: File, names: Map<Int, String>, drop: Set<Int>, add: File?, count: Int, ctx: TaskContext) {
        RandomAccessFile(src, "r").use { raf ->
            val dir = read(raf)
            if (dir.list.size != count) odd("girdi sayısı tutmuyor")
            BufferedOutputStream(FileOutputStream(dst), 256 * 1024).use { out ->
                val total = src.length() + (add?.length() ?: 0L)
                val w = Writer(out, ctx, total, src.name)
                val renamed = HashMap<Int, ByteArray>()
                for ((i, n) in names) {
                    val b = (if (dir.list[i].isDirName) "$n/" else n).toByteArray(Charsets.UTF_8)
                    if (b.size > 0xFFFF) throw IOException("Ad çok uzun")
                    renamed[i] = b
                }
                w.entries(dir, renamed, drop)
                val kept = dir.list.withIndex().filter { it.index !in drop }.map { (i, c) -> c to renamed[i] }
                val added = if (add == null) emptyList() else RandomAccessFile(add, "r").use { a ->
                    val more = read(a)
                    w.entries(more, emptyMap(), emptySet())
                    more.list.map { it to null }
                }
                val all = kept + added

                val cdOffset = w.written
                for ((c, name) in all) w.written += writeCentral(out, c, name)
                val cdSize = w.written - cdOffset
                val end = dir.end
                if (dir.zip64 || all.size >= 0xFFFF || cdOffset >= MAX32 || cdSize >= MAX32) {
                    val h = ByteArray(56)
                    h.put32(0, END64); h.put64(4, 44)
                    h.put16(12, 45); h.put16(14, 45)
                    h.put64(24, all.size.toLong()); h.put64(32, all.size.toLong())
                    h.put64(40, cdSize); h.put64(48, cdOffset)
                    out.write(h)
                    val loc = ByteArray(20)
                    loc.put32(0, END64_LOCATOR); loc.put64(8, w.written); loc.put32(16, 1)
                    out.write(loc)
                }
                end.put16(8, minOf(all.size, 0xFFFF)); end.put16(10, minOf(all.size, 0xFFFF))
                end.put32(12, minOf(cdSize, MAX32)); end.put32(16, minOf(cdOffset, MAX32))
                out.write(end)
            }
        }
    }

    private class Writer(private val out: OutputStream, private val ctx: TaskContext, private val total: Long, private val label: String) {
        var written = 0L
        private val buf = ByteArray(256 * 1024)
        private var seen = 0L

        /** Girdileri diskteki sırayla, aralarındaki her baytı koruyarak kopyalar; [drop] olanların baytlarını atlar. */
        fun entries(d: Dir, renamed: Map<Int, ByteArray>, drop: Set<Int>) {
            val order = d.list.indices.sortedBy { d.list[it].offset }
            var pos = 0L
            fun copyUntil(limit: Long) {
                d.raf.seek(pos)
                while (pos < limit) {
                    ctx.ensureActive()
                    val r = d.raf.read(buf, 0, minOf(buf.size.toLong(), limit - pos).toInt())
                    if (r <= 0) odd("dosya erken bitti")
                    out.write(buf, 0, r)
                    pos += r
                    written += r
                    seen += r
                    ctx.progress(seen, total, label)
                }
            }
            val head = ByteArray(30)
            for ((k, i) in order.withIndex()) {
                val c = d.list[i]
                val next = if (k + 1 < order.size) d.list[order[k + 1]].offset else d.start
                if (c.offset < pos || c.offset + 30 > d.start || next < c.offset + 30) odd("girdiler iç içe")
                copyUntil(c.offset)
                if (i in drop) { seen += next - pos; pos = next; continue }
                c.newOffset = written
                val name = renamed[i] ?: continue
                d.raf.seek(c.offset)
                d.raf.readFully(head)
                if (head.u32(0) != LOCAL) odd("bozuk girdi başlığı")
                val n = head.u16(26)
                val x = ByteArray(head.u16(28))
                d.raf.seek(c.offset + 30 + n)
                d.raf.readFully(x)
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
            copyUntil(d.start)
        }
    }

    private fun writeCentral(out: OutputStream, c: Central, newName: ByteArray?): Int {
        val b = c.bytes
        val far = c.offset64At < 0 && c.newOffset >= MAX32
        if (c.offset64At >= 0) b.put64(c.offset64At, c.newOffset) else b.put32(42, minOf(c.newOffset, MAX32))
        if (newName == null && !far) {
            out.write(b)
            return b.size
        }
        val name = newName ?: b.copyOfRange(46, 46 + c.nameLen)
        var extra = if (newName != null) cleanExtra(b, 46 + c.nameLen, c.extraLen) else b.copyOfRange(46 + c.nameLen, 46 + c.nameLen + c.extraLen)
        if (far) extra = withOffset64(extra, c.newOffset)
        val comment = b.copyOfRange(46 + c.nameLen + c.extraLen, b.size)
        if (newName != null) b.put16(8, b.u16(8) or FLAG_UTF8)
        b.put16(28, name.size)
        b.put16(30, extra.size)
        out.write(b, 0, 46)
        out.write(name)
        out.write(extra)
        out.write(comment)
        return 46 + name.size + extra.size + comment.size
    }

    /** 4 GB'tan sonra başlayan girdinin konumunu zip64 alanına yazar (varsa boyutların ardına ekler). */
    private fun withOffset64(extra: ByteArray, offset: Long): ByteArray {
        val f = zip64Field(extra, 0, extra.size)
        val sizes = if (f >= 0) extra.copyOfRange(f + 4, f + 4 + extra.u16(f + 2)) else ByteArray(0)
        val rest = if (f >= 0) extra.copyOfRange(0, f) + extra.copyOfRange(f + 4 + sizes.size, extra.size) else extra
        val field = ByteArray(4 + sizes.size + 8)
        field.put16(0, EXTRA_ZIP64); field.put16(2, sizes.size + 8)
        sizes.copyInto(field, 4)
        field.put64(4 + sizes.size, offset)
        if (field.size + rest.size > 0xFFFF) odd("ek alan çok uzun")
        return field + rest
    }
}

package com.alideniz.adtfiles.archive

import org.tukaani.xz.LZMA2Options
import org.tukaani.xz.LZMAInputStream
import org.tukaani.xz.LZMAOutputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.zip.CRC32
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/*
 * 7z dizini (başlığı): yalnızca [SevenZipBundle] için gereken kadarı. Verinin kendisini 7-Zip sıkıştırır; burada
 * tek uzun akış olarak yazılmış blokların içinde hangi dosyaların olduğu dizine işlenir.
 */

/** Dizindeki tek dosya ya da klasör. */
internal class BundleFile(val path: String, val isDir: Boolean, val size: Long, val modified: Long, var crc: Long = 0)

internal object SevenZipHeader {
    private const val END = 0x00
    private const val HEADER = 0x01
    private const val MAIN_STREAMS = 0x04
    private const val FILES = 0x05
    private const val PACK_INFO = 0x06
    private const val UNPACK_INFO = 0x07
    private const val SUBSTREAMS = 0x08
    private const val SIZE = 0x09
    private const val CRC = 0x0A
    private const val FOLDER = 0x0B
    private const val CODERS_UNPACK_SIZE = 0x0C
    private const val NUM_UNPACK_STREAM = 0x0D
    private const val EMPTY_STREAM = 0x0E
    private const val EMPTY_FILE = 0x0F
    private const val NAMES = 0x11
    private const val MTIME = 0x14
    private const val ENCODED = 0x17

    private val LZMA_ID = byteArrayOf(3, 1, 1)
    private val AES_ID = byteArrayOf(6, 0xF1.toByte(), 7, 1)
    private const val KDF_POWER = 19

    const val SIGNATURE_SIZE = 32
    private val SIGNATURE = byteArrayOf('7'.code.toByte(), 'z'.code.toByte(), 0xBC.toByte(), 0xAF.toByte(), 0x27, 0x1C)

    fun crcOf(b: ByteArray, from: Int = 0, len: Int = b.size - from): Long = CRC32().also { it.update(b, from, len) }.value

    // ---------------------------------------------------------------- yazma

    private class W {
        val out = ByteArrayOutputStream()
        fun byte(v: Int) = out.write(v)
        fun bytes(b: ByteArray) = out.write(b, 0, b.size)
        fun u32(v: Long) { for (i in 0 until 4) out.write((v ushr (8 * i)).toInt() and 0xFF) }
        fun u64(v: Long) { for (i in 0 until 8) out.write((v ushr (8 * i)).toInt() and 0xFF) }

        /** 7z'nin değişken uzunluklu sayısı: ilk baytın baştaki 1'leri kaç bayt daha geleceğini söyler. */
        fun num(v: Long) {
            var first = 0
            var mask = 0x80
            var i = 0
            while (i < 8) {
                if (v >= 0 && v < (1L shl (7 * (i + 1)))) {
                    first = first or (v ushr (8 * i)).toInt()
                    break
                }
                first = first or mask
                mask = mask shr 1
                i++
            }
            byte(first and 0xFF)
            for (k in 0 until i) byte((v ushr (8 * k)).toInt() and 0xFF)
        }

        fun bits(v: List<Boolean>) {
            var b = 0
            var m = 0x80
            for (x in v) {
                if (x) b = b or m
                m = m shr 1
                if (m == 0) { byte(b); b = 0; m = 0x80 }
            }
            if (m != 0x80) byte(b)
        }

        fun prop(id: Int, body: W.() -> Unit) {
            val w = W().apply(body)
            byte(id)
            num(w.out.size().toLong())
            bytes(w.out.toByteArray())
        }
    }

    // ---------------------------------------------------------------- okuma

    private class R(val b: ByteArray, var p: Int = 0) {
        fun byte(): Int { if (p >= b.size) bad(); return b[p++].toInt() and 0xFF }
        fun num(): Long {
            val first = byte()
            var mask = 0x80
            var v = 0L
            for (i in 0 until 8) {
                if (first and mask == 0) return v or ((first and (mask - 1)).toLong() shl (8 * i))
                v = v or (byte().toLong() shl (8 * i))
                mask = mask shr 1
            }
            return v
        }
        fun int(): Int = num().let { if (it < 0 || it > Int.MAX_VALUE) bad() else it.toInt() }
        fun u32(): Long { var v = 0L; for (i in 0 until 4) v = v or (byte().toLong() shl (8 * i)); return v }
        fun expect(id: Int) { if (byte() != id) bad() }
        fun skip(n: Int) { if (n < 0 || p + n > b.size) bad(); p += n }
        fun digests(n: Int) {
            val all = byte()
            val def = if (all != 0) n else { val from = p; skip((n + 7) / 8); (0 until n).count { b[from + it / 8].toInt() and (0x80 shr (it % 8)) != 0 } }
            skip(4 * def)
        }
    }

    private fun bad(): Nothing = throw IOException("7z dizini okunamadı")

    /** 7-Zip'in yazdığı dizinden alınan parçalar: sıkışık akışların yeri ve blokların nasıl açılacağı (olduğu gibi). */
    private class Streams(val packInfo: ByteArray, val folders: ByteArray, val folderCount: Int, val packedEnd: Long, val folderSizes: List<Long>) {
        /** Kodlanmış dizinin kendisi için. */
        var coderProps: ByteArray? = null
        var packPos = 0L
        var packSize = 0L
        var encrypted = false
    }

    private fun readStreams(r: R): Streams {
        val packFrom = r.p
        r.expect(PACK_INFO)
        val pos = r.num()
        val n = r.int()
        val sizes = ArrayList<Long>()
        while (true) {
            when (r.byte()) {
                END -> break
                SIZE -> repeat(n) { sizes.add(r.num()) }
                CRC -> r.digests(n)
                else -> bad()
            }
        }
        val pack = r.b.copyOfRange(packFrom, r.p)
        r.expect(UNPACK_INFO)
        r.expect(FOLDER)
        val count = r.int()
        if (r.byte() != 0) bad() // dışarıda duran dizin: 7-Zip yazmaz
        val defsFrom = r.p
        val outs = IntArray(count)
        val mainOut = IntArray(count)
        var simple: ByteArray? = null
        var aes = false
        for (f in 0 until count) {
            val coders = r.int()
            var ins = 0
            var totalOut = 0
            for (c in 0 until coders) {
                val flags = r.byte()
                val idAt = r.p
                r.skip(flags and 0x0F)
                if (r.b.copyOfRange(idAt, r.p).contentEquals(AES_ID)) aes = true
                var i = 1
                var o = 1
                if (flags and 0x10 != 0) { i = r.int(); o = r.int() }
                if (flags and 0x20 != 0) {
                    val len = r.int()
                    val at = r.p
                    r.skip(len)
                    if (coders == 1 && r.b.copyOfRange(idAt, idAt + (flags and 0x0F)).contentEquals(LZMA_ID)) simple = r.b.copyOfRange(at, at + len)
                }
                ins += i
                totalOut += o
            }
            val bound = HashSet<Int>()
            repeat(totalOut - 1) { r.num(); bound.add(r.int()) }
            val packed = ins - (totalOut - 1)
            if (packed > 1) repeat(packed) { r.num() }
            outs[f] = totalOut
            mainOut[f] = (0 until totalOut).firstOrNull { it !in bound } ?: bad()
        }
        r.expect(CODERS_UNPACK_SIZE)
        val folderSizes = ArrayList<Long>(count)
        for (f in 0 until count) for (o in 0 until outs[f]) { val s = r.num(); if (o == mainOut[f]) folderSizes.add(s) }
        val defs = r.b.copyOfRange(defsFrom, r.p)
        when (r.byte()) {
            END -> {}
            CRC -> { r.digests(count); r.expect(END) }
            else -> bad()
        }
        return Streams(pack, defs, count, pos + sizes.sum(), folderSizes).also {
            it.coderProps = simple
            it.encrypted = aes
            it.packPos = pos
            it.packSize = sizes.firstOrNull() ?: 0L
        }
    }

    private fun lzmaDecode(data: ByteArray, props: ByteArray, size: Int): ByteArray {
        val dict = R(props, 1).u32().toInt()
        val out = ByteArray(size)
        LZMAInputStream(ByteArrayInputStream(data), size.toLong(), props[0], dict).use { s ->
            var n = 0
            while (n < size) { val k = s.read(out, n, size - n); if (k < 0) bad(); n += k }
        }
        return out
    }

    /** Arşivin sonundaki yazılacak yeni dizin: [at] konumuna [tail], en başa [signature]. */
    class Patch(val at: Long, val tail: ByteArray, val signature: ByteArray)

    /** [plain]: çözülmüş dizin; arşiv boşsa ya da dizin zaten şifreliyse null. */
    private class Located(val signature: ByteArray, val plain: ByteArray?)

    private fun locate(read: (pos: Long, len: Int) -> ByteArray): Located {
        val sig = read(0, SIGNATURE_SIZE)
        if (!sig.copyOf(6).contentEquals(SIGNATURE)) bad()
        val s = R(sig, 12)
        val nextOffset = s.u32() or (s.u32() shl 32)
        val nextSize = s.u32() or (s.u32() shl 32)
        if (nextSize == 0L) return Located(sig, null)
        if (nextSize < 0 || nextSize > 256L * 1024 * 1024) bad()
        val raw = read(SIGNATURE_SIZE + nextOffset, nextSize.toInt())
        if (raw[0].toInt() != ENCODED) return Located(sig, raw)
        val h = readStreams(R(raw, 1))
        if (h.encrypted) return Located(sig, null)
        val data = read(SIGNATURE_SIZE + h.packPos, h.packSize.toInt())
        return Located(sig, lzmaDecode(data, h.coderProps ?: bad(), h.folderSizes.single().toInt()))
    }

    private fun patch(sig: ByteArray, header: ByteArray, packedEnd: Long, password: String?): Patch {
        val (data, rec) = encode(header, packedEnd, password)
        val start = W().apply { u64(packedEnd + data.size); u64(rec.size.toLong()); u32(crcOf(rec)) }.out.toByteArray()
        return Patch(SIGNATURE_SIZE + packedEnd, data + rec, sig.copyOf(8) + W().apply { u32(crcOf(start)) }.out.toByteArray() + start)
    }

    /**
     * Var olan bir 7z'nin dizinini [password] ile şifreler; verinin kendisine dokunmaz. 7-Zip'in Java köprüsü
     * "adları şifrele" isteğini sessizce yok sayıyor: şifreli arşivin içindeki dosya adları herkese açık kalıyordu.
     */
    fun encryptNames(read: (pos: Long, len: Int) -> ByteArray, password: String): Patch? {
        val l = locate(read)
        val plain = l.plain ?: return null
        val r = R(plain)
        r.expect(HEADER)
        val end = if (r.byte() == MAIN_STREAMS) readStreams(r).packedEnd else 0L
        return patch(l.signature, plain, end, password)
    }

    /**
     * 7-Zip'in blokları tek akış olarak yazdığı arşivin dizinini, blokların içindeki gerçek dosyaları anlatan
     * dizinle değiştirir. [blocks]: her bloktaki dosyalar, akıştaki sırayla; [empties]: klasörler ve boş dosyalar.
     */
    fun rebuild(
        read: (pos: Long, len: Int) -> ByteArray, blocks: List<List<BundleFile>>, empties: List<BundleFile>, headerPassword: String?,
    ): Patch {
        val l = locate(read)
        val r = R(l.plain ?: bad())
        r.expect(HEADER)
        r.expect(MAIN_STREAMS)
        val main = readStreams(r)
        if (main.folderCount != blocks.size) throw IOException("7z blok sayısı tutmuyor")
        for ((i, b) in blocks.withIndex()) if (main.folderSizes[i] != b.sumOf { it.size }) throw IOException("7z blok boyutu tutmuyor")

        val header = W().apply {
            byte(HEADER)
            byte(MAIN_STREAMS)
            bytes(main.packInfo)
            byte(UNPACK_INFO); byte(FOLDER); num(main.folderCount.toLong()); byte(0)
            bytes(main.folders)
            byte(END)
            byte(SUBSTREAMS)
            byte(NUM_UNPACK_STREAM)
            for (b in blocks) num(b.size.toLong())
            byte(SIZE)
            for (b in blocks) for (i in 0 until b.size - 1) num(b[i].size)
            byte(CRC); byte(1)
            for (b in blocks) for (f in b) u32(f.crc)
            byte(END)
            byte(END)

            val files = blocks.flatten() + empties
            byte(FILES)
            num(files.size.toLong())
            if (empties.isNotEmpty()) {
                val full = files.size - empties.size
                prop(EMPTY_STREAM) { bits(List(files.size) { it >= full }) }
                if (empties.any { !it.isDir }) prop(EMPTY_FILE) { bits(empties.map { !it.isDir }) }
            }
            prop(NAMES) {
                byte(0)
                for (f in files) { bytes(f.path.toByteArray(Charsets.UTF_16LE)); byte(0); byte(0) }
            }
            prop(MTIME) {
                byte(1); byte(0)
                for (f in files) u64((f.modified + 11_644_473_600_000L) * 10_000L)
            }
            byte(END)
            byte(END)
        }.out.toByteArray()

        return patch(l.signature, header, main.packedEnd, headerPassword)
    }

    private fun encode(header: ByteArray, packPos: Long, password: String?): Pair<ByteArray, ByteArray> {
        val opts = LZMA2Options(6).also { it.setDictSize(header.size.coerceIn(LZMA2Options.DICT_SIZE_MIN, 8 * 1024 * 1024)) }
        val lz = ByteArrayOutputStream()
        val enc = LZMAOutputStream(lz, opts, header.size.toLong())
        val props = W().apply { byte(enc.props); u32(opts.dictSize.toLong()) }.out.toByteArray()
        enc.write(header)
        enc.finish()
        // LZMAOutputStream(out, options, boyut) .lzma başlığı (13 bayt) da yazar; 7z'de yeri yok.
        val packed = lz.toByteArray().let { it.copyOfRange(13, it.size) }

        var data = packed
        var aesProps: ByteArray? = null
        if (password != null) {
            val iv = ByteArray(16).also { SecureRandom().nextBytes(it) }
            val cipher = Cipher.getInstance("AES/CBC/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key(password), "AES"), IvParameterSpec(iv))
            data = cipher.doFinal(packed.copyOf((packed.size + 15) / 16 * 16))
            aesProps = byteArrayOf((KDF_POWER or 0x40).toByte(), 15) + iv
        }
        val rec = W().apply {
            byte(ENCODED)
            byte(PACK_INFO); num(packPos); num(1); byte(SIZE); num(data.size.toLong()); byte(END)
            byte(UNPACK_INFO); byte(FOLDER); num(1); byte(0)
            fun coder(id: ByteArray, p: ByteArray) { byte(0x20 or id.size); bytes(id); num(p.size.toLong()); bytes(p) }
            if (aesProps == null) {
                num(1)
                coder(LZMA_ID, props)
            } else {
                // 7-Zip'in kendi yazdığı sıra; kimi programlar başka sırayı okuyamıyor.
                num(2)
                coder(AES_ID, aesProps)
                coder(LZMA_ID, props)
                num(1); num(0) // LZMA'nın girişi, AES'in çıkışı
            }
            byte(CODERS_UNPACK_SIZE)
            if (aesProps != null) num(packed.size.toLong())
            num(header.size.toLong())
            byte(CRC); byte(1); u32(crcOf(header))
            byte(END)
            byte(END)
        }.out.toByteArray()
        return data to rec
    }

    /** 7z'nin anahtar türetmesi: şifre ve sayaç 2^19 kez SHA-256'dan geçer. */
    private fun key(password: String): ByteArray {
        val pw = password.toByteArray(Charsets.UTF_16LE)
        val unit = pw.size + 8
        val batch = 1024
        val buf = ByteArray(unit * batch)
        for (i in 0 until batch) System.arraycopy(pw, 0, buf, i * unit, pw.size)
        val md = MessageDigest.getInstance("SHA-256")
        var n = 0L
        while (n < (1L shl KDF_POWER)) {
            for (i in 0 until batch) {
                val at = i * unit + pw.size
                val v = n + i
                for (k in 0 until 8) buf[at + k] = (v ushr (8 * k)).toByte()
            }
            md.update(buf)
            n += batch
        }
        return md.digest()
    }
}

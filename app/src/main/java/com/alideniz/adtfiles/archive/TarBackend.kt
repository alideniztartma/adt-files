package com.alideniz.adtfiles.archive

import com.alideniz.adtfiles.core.Space
import com.alideniz.adtfiles.core.TempFiles
import com.alideniz.adtfiles.ops.CopyEngine
import com.alideniz.adtfiles.ops.TaskContext
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorOutputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorOutputStream
import org.apache.commons.compress.compressors.gzip.GzipParameters
import org.apache.commons.compress.compressors.lz4.FramedLZ4CompressorInputStream
import org.apache.commons.compress.compressors.lz4.FramedLZ4CompressorOutputStream
import org.apache.commons.compress.compressors.lzma.LZMACompressorInputStream
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream
import org.apache.commons.compress.compressors.xz.XZCompressorOutputStream
import org.apache.commons.compress.compressors.z.ZCompressorInputStream
import org.apache.commons.compress.compressors.zstandard.ZstdCompressorInputStream
import org.apache.commons.compress.compressors.zstandard.ZstdCompressorOutputStream
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile

/** Akış sıkıştırıcı türü. */
internal enum class Comp(val label: String) { NONE("TAR"), GZ("GZip"), BZ2("BZip2"), XZ("XZ"), ZST("Zstd"), LZ4("LZ4"), LZMA("LZMA"), Z("Z") }

/**
 * commons-compress: tar, tar.* (gz/bz2/xz/zst/lz4/lzma/Z) ve tek dosyalık sıkıştırıcılar.
 * Bileşik tar.* arşivlerde içteki ".tar" katmanı gizlenir, doğrudan tar girdileri gösterilir.
 */
internal object TarBackend {

    /** Uzantıdan (tar mı, hangi sıkıştırıcı) bilgisi. null → bu arka uç değil. */
    data class Kind(val tar: Boolean, val comp: Comp, val extLen: Int)

    private val table: List<Triple<String, Boolean, Comp>> = listOf(
        Triple(".tar.gz", true, Comp.GZ), Triple(".tgz", true, Comp.GZ),
        Triple(".tar.bz2", true, Comp.BZ2), Triple(".tbz2", true, Comp.BZ2), Triple(".tbz", true, Comp.BZ2), Triple(".tb2", true, Comp.BZ2),
        Triple(".tar.xz", true, Comp.XZ), Triple(".txz", true, Comp.XZ),
        Triple(".tar.zst", true, Comp.ZST), Triple(".tzst", true, Comp.ZST), Triple(".tar.zstd", true, Comp.ZST),
        Triple(".tar.lz4", true, Comp.LZ4), Triple(".tlz4", true, Comp.LZ4),
        Triple(".tar.lzma", true, Comp.LZMA), Triple(".tlz", true, Comp.LZMA),
        Triple(".tar.z", true, Comp.Z), Triple(".taz", true, Comp.Z),
        Triple(".tar", true, Comp.NONE),
        Triple(".gz", false, Comp.GZ), Triple(".bz2", false, Comp.BZ2), Triple(".xz", false, Comp.XZ),
        Triple(".zst", false, Comp.ZST), Triple(".zstd", false, Comp.ZST), Triple(".lz4", false, Comp.LZ4),
        Triple(".lzma", false, Comp.LZMA), Triple(".z", false, Comp.Z),
    )

    fun kindOf(fileName: String): Kind? {
        val lower = fileName.lowercase()
        for ((ext, tar, comp) in table) if (lower.endsWith(ext) && lower.length > ext.length) return Kind(tar, comp, ext.length)
        return null
    }

    fun decompress(input: InputStream, comp: Comp): InputStream = when (comp) {
        Comp.NONE -> input
        Comp.GZ -> GzipCompressorInputStream(input, true)
        Comp.BZ2 -> BZip2CompressorInputStream(input, true)
        Comp.XZ -> XZCompressorInputStream(input, true)
        Comp.ZST -> ZstdCompressorInputStream(input)
        Comp.LZ4 -> FramedLZ4CompressorInputStream(input, true)
        Comp.LZMA -> LZMACompressorInputStream(input)
        Comp.Z -> ZCompressorInputStream(input)
    }

    /** 0..9 düzeyiyle sıkıştırıcı çıkış akışı. */
    fun compress(output: OutputStream, comp: Comp, level: Int): OutputStream = when (comp) {
        Comp.NONE -> output
        Comp.GZ -> GzipCompressorOutputStream(output, GzipParameters().also { it.setCompressionLevel(level.coerceIn(0, 9)) })
        Comp.BZ2 -> BZip2CompressorOutputStream(output, level.coerceIn(1, 9))
        // xz 7+ önayarları yüzlerce MB bellek ister: telefonda 6 ile sınırla
        Comp.XZ -> XZCompressorOutputStream(output, level.coerceIn(0, 6))
        Comp.ZST -> ZstdCompressorOutputStream(output, intArrayOf(1, 1, 2, 3, 5, 7, 9, 12, 15, 17)[level.coerceIn(0, 9)])
        Comp.LZ4 -> FramedLZ4CompressorOutputStream(output)
        Comp.LZMA, Comp.Z -> throw UnsupportedArchiveException("${comp.label} ile sıkıştırma desteklenmiyor")
    }

    fun compOf(type: ArchiveType): Comp = when (type) {
        ArchiveType.TAR -> Comp.NONE
        ArchiveType.TAR_GZ, ArchiveType.GZ -> Comp.GZ
        ArchiveType.TAR_BZ2, ArchiveType.BZ2 -> Comp.BZ2
        ArchiveType.TAR_XZ, ArchiveType.XZ -> Comp.XZ
        ArchiveType.TAR_LZ4, ArchiveType.LZ4 -> Comp.LZ4
        ArchiveType.TAR_ZST, ArchiveType.ZST -> Comp.ZST
        else -> throw UnsupportedArchiveException("Bu tür tar arka ucuyla oluşturulamaz")
    }

    /** Ham dosya + sayaç + açılmış (sıkıştırması çözülmüş) akış. */
    private class Source(file: File, comp: Comp) : AutoCloseable {
        val counter = CountingInputStream(BufferedInputStream(FileInputStream(file), BUF_SIZE))
        val stream: InputStream = try {
            BufferedInputStream(decompress(counter, comp), BUF_SIZE)
        } catch (e: Throwable) {
            closeQuietly(counter)
            throw e
        }

        override fun close() {
            closeQuietly(stream)
            closeQuietly(counter)
        }
    }

    /** Tek dosyalık sıkıştırılmış veri aslında tar mı? (ustar imzası, 257. bayt) */
    private fun innerIsTar(file: File, comp: Comp): Boolean {
        if (comp == Comp.NONE) return true
        return try {
            Source(file, comp).use { s ->
                val buf = ByteArray(512)
                var read = 0
                while (read < 512) {
                    val n = s.stream.read(buf, read, 512 - read)
                    if (n <= 0) break
                    read += n
                }
                read >= 262 && String(buf, 257, 5, Charsets.US_ASCII) == "ustar"
            }
        } catch (_: Throwable) {
            false
        }
    }

    /** Dosyanın gerçekte tar içerip içermediğine göre etkin tür. */
    fun effectiveKind(path: String): Kind? {
        val f = File(path)
        val k = kindOf(f.name) ?: return null
        if (k.tar) return k
        return if (innerIsTar(f, k.comp)) Kind(true, k.comp, k.extLen) else k
    }

    private fun singleName(file: File, k: Kind): String =
        file.name.substring(0, file.name.length - k.extLen).ifEmpty { "veri" }

    private fun gzipISize(file: File): Long = try {
        RandomAccessFile(file, "r").use { r ->
            if (r.length() < 18) 0L else {
                r.seek(r.length() - 4)
                val b = ByteArray(4)
                r.readFully(b)
                (b[0].toLong() and 0xFF) or ((b[1].toLong() and 0xFF) shl 8) or
                    ((b[2].toLong() and 0xFF) shl 16) or ((b[3].toLong() and 0xFF) shl 24)
            }
        }
    } catch (_: Throwable) { 0L }

    private fun tarEntryToModel(t: TarArchiveEntry, i: Int): ArchiveEntry {
        val path = normEntryPath(t.getName())
        return ArchiveEntry(
            path = path, name = nameOf(path), isDir = t.isDirectory(), size = if (t.isDirectory()) 0 else t.getSize(),
            packedSize = 0, modified = t.getModTime()?.time ?: 0L, encrypted = false,
            method = if (t.isSymbolicLink()) "symlink → ${t.getLinkName()}" else null, index = i,
        )
    }

    fun listRaw(path: String, k: Kind, ctx: TaskContext?): List<ArchiveEntry> {
        val f = File(path)
        if (!k.tar) {
            val size = if (k.comp == Comp.GZ) gzipISize(f) else 0L
            val name = singleName(f, k)
            return listOf(ArchiveEntry(name, name, false, size, f.length(), f.lastModified(), false, method = k.comp.label, index = 0))
        }
        val list = ArrayList<ArchiveEntry>()
        Source(f, k.comp).use { s ->
            val tin = TarArchiveInputStream(s.stream, "UTF-8")
            var i = 0
            while (true) {
                ctx?.ensureActive()
                val t = tin.getNextEntry() ?: break
                val e = tarEntryToModel(t, i++)
                if (e.path.isNotEmpty()) list.add(e)
            }
        }
        return list
    }

    fun open(path: String, k: Kind): ArchiveInfo {
        val raw = try { listRaw(path, k, null) } catch (e: IOException) {
            throw UnsupportedArchiveException("Arşiv okunamadı: ${e.message}")
        }
        val f = File(path)
        return ArchiveInfo(
            path = path,
            format = if (k.tar) (if (k.comp == Comp.NONE) "TAR" else "TAR.${k.comp.label}") else k.comp.label,
            entries = synthesizeDirs(raw),
            encrypted = false, headerEncrypted = false, solid = k.comp != Comp.NONE, multiVolume = false,
            comment = null,
            totalSize = raw.filter { !it.isDir }.sumOf { it.size },
            packedSize = f.length(),
            editable = k.tar && ArchiveEngine.isEditable(path),
        )
    }

    suspend fun extract(path: String, k: Kind, resolver: TargetResolver, ctx: TaskContext, done: MutableSet<String>): Int {
        val f = File(path)
        val total = f.length()
        var count = 0
        val dirTimes = HashMap<File, Long>()
        Source(f, k.comp).use { s ->
            if (!k.tar) {
                val name = singleName(f, k)
                if (done.contains(name)) return 0
                val target = resolver.target(name, false) ?: return 0
                writeEntry(s, s.stream, target, f.lastModified(), -1L, resolver, ctx, total)
                done.add(name)
                return 1
            }
            val tin = TarArchiveInputStream(s.stream, "UTF-8")
            val seenDirs = HashSet<String>()
            while (true) {
                ctx.ensureActive()
                val t = tin.getNextEntry() ?: break
                val path0 = normEntryPath(t.getName())
                if (path0.isEmpty()) continue
                ctx.progress(s.counter.count, total, nameOf(path0))
                // Üst klasörler
                var parent = parentOf(path0)
                while (parent.isNotEmpty()) {
                    if (!seenDirs.add(parent)) break
                    resolver.target(parent, true)?.let { resolver.ensureDir(it) }
                    parent = parentOf(parent)
                }
                if (t.isDirectory()) {
                    val d = resolver.target(path0, true) ?: continue
                    resolver.ensureDir(d)
                    t.getModTime()?.time?.let { if (it > 0) dirTimes[d] = it }
                    continue
                }
                if (t.isSymbolicLink() || t.isLink()) {
                    if (resolver.target(path0, false) != null) resolver.linksSkipped++
                    continue
                }
                if (!t.isFile()) continue
                val target = resolver.target(path0, false, t.getSize(), t.getModTime()?.time ?: 0L) ?: continue
                writeEntry(s, tin, target, t.getModTime()?.time ?: 0L, if (t.isSparse()) -1L else t.getSize(), resolver, ctx, total)
                // Aynı yol iki kez geçiyorsa (tar'a sonradan eklenmiş yeni sürüm) sonuncusu geçerlidir.
                if (done.add(path0)) count++
            }
            if (resolver.linksSkipped > 0) ctx.note("${resolver.linksSkipped} bağlantı (link) atlandı")
        }
        applyDirTimes(dirTimes)
        return count
    }

    /**
     * Akıştaki tek dosyayı geçici dosyaya yazıp yerine koyar. tar.* ve tek dosyalık sıkıştırıcılarda
     * açılmış toplam boyut önceden bilinmediğinden yer ve bomba denetimi yazarken yapılır.
     */
    private suspend fun writeEntry(
        s: Source, input: InputStream, target: File, modified: Long, expected: Long,
        resolver: TargetResolver, ctx: TaskContext, total: Long,
    ) {
        if (expected > 0) resolver.begin(expected, 0)
        target.parentFile?.let { resolver.ensureDir(it) }
        val part = resolver.part(target)
        try {
            var written = 0L
            FileOutputStream(part.file).use { out ->
                val buf = ByteArray(BUF_SIZE)
                while (true) {
                    ctx.ensureActive()
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    written += n
                    resolver.space.add(n.toLong())
                    resolver.checkBomb(resolver.space.written, s.counter.count)
                    ctx.progress(s.counter.count, total, target.name)
                }
            }
            if (expected >= 0 && written != expected) throw IOException("“${target.name}” eksik çıktı: arşiv bozuk olabilir")
            part.commit(modified)
        } finally {
            part.discard()
        }
    }

    /** [archive] açıldığında bayt bayt [original] ile aynı mı? (tek dosyalık sıkıştırıcılar) */
    fun sameContent(archive: File, comp: Comp, original: File, ctx: TaskContext): Boolean {
        Source(archive, comp).use { s ->
            BufferedInputStream(FileInputStream(original), BUF_SIZE).use { o ->
                val a = ByteArray(BUF_SIZE)
                val b = ByteArray(BUF_SIZE)
                while (true) {
                    ctx.ensureActive()
                    val n = readFully(s.stream, a)
                    val m = readFully(o, b)
                    if (n != m) return false
                    if (n == 0) return true
                    for (i in 0 until n) if (a[i] != b[i]) return false
                    ctx.progress(s.counter.count, archive.length(), original.name)
                }
            }
        }
    }

    private fun readFully(input: InputStream, buf: ByteArray): Int {
        var n = 0
        while (n < buf.size) {
            val r = input.read(buf, n, buf.size - n)
            if (r < 0) break
            n += r
        }
        return n
    }

    fun test(path: String, k: Kind, ctx: TaskContext): TestResult {
        val f = File(path)
        val total = f.length()
        val sink = object : OutputStream() {
            override fun write(b: Int) {}
            override fun write(b: ByteArray, off: Int, len: Int) {}
        }
        var checked = 0
        val errors = ArrayList<String>()
        try {
            Source(f, k.comp).use { s ->
                if (!k.tar) {
                    copyStream(s.stream, sink, ctx) { ctx.progress(s.counter.count, total, f.name) }
                    checked = 1
                } else {
                    val tin = TarArchiveInputStream(s.stream, "UTF-8")
                    while (true) {
                        ctx.ensureActive()
                        val t = tin.getNextEntry() ?: break
                        if (!t.isCheckSumOK()) errors.add("${t.getName()}: başlık sağlaması hatalı")
                        if (t.isFile()) {
                            copyStream(tin, sink, ctx) { ctx.progress(s.counter.count, total, nameOf(normEntryPath(t.getName()))) }
                            checked++
                        }
                    }
                }
            }
        } catch (e: IOException) {
            errors.add(e.message ?: "Okuma hatası")
        }
        return TestResult(errors.isEmpty(), checked, errors)
    }

    private fun newTarOut(out: OutputStream): TarArchiveOutputStream {
        val tos = TarArchiveOutputStream(out, "UTF-8")
        tos.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX)
        tos.setBigNumberMode(TarArchiveOutputStream.BIGNUMBER_POSIX)
        return tos
    }

    private fun putSource(tos: TarArchiveOutputStream, s: SourceItem, entryPath: String, ctx: TaskContext, onBytes: (Long) -> Unit) {
        val e = TarArchiveEntry(if (s.isDir) "$entryPath/" else entryPath)
        e.setModTime(if (s.modified > 0) s.modified else System.currentTimeMillis())
        if (!s.isDir) e.setSize(s.size)
        tos.putArchiveEntry(e)
        if (!s.isDir) {
            BufferedInputStream(FileInputStream(s.file), BUF_SIZE).use { input -> copyStream(input, tos, ctx, onBytes) }
        }
        tos.closeArchiveEntry() // boyut tutmuyorsa (dosya bu sırada değiştiyse) burada hata verir
    }

    /** tar / tar.* oluşturur. */
    fun createTar(items: List<SourceItem>, outPath: String, comp: Comp, level: Int, ctx: TaskContext): String {
        val outFile = File(outPath)
        val total = items.sumOf { it.size }
        var doneBytes = 0L
        val fos = BufferedOutputStream(FileOutputStream(outFile), BUF_SIZE)
        var tos: TarArchiveOutputStream? = null
        try {
            tos = newTarOut(compress(fos, comp, level))
            for (s in items) {
                ctx.ensureActive()
                putSource(tos, s, s.entryPath, ctx) { n ->
                    doneBytes += n
                    ctx.progress(doneBytes, total, s.file.name)
                }
            }
            tos.finish()
            tos.close()
        } catch (e: Throwable) {
            closeQuietly(tos)
            closeQuietly(fos)
            throw e
        }
        return outPath
    }

    /** Tek dosyayı gz/bz2/xz/lz4/zst ile sıkıştırır. */
    fun compressSingle(src: File, outPath: String, comp: Comp, level: Int, ctx: TaskContext): String {
        if (src.isDirectory) throw UnsupportedArchiveException("${comp.label} yalnızca tek dosya sıkıştırır; klasör için tar.* seçin")
        val outFile = File(outPath)
        val total = src.length()
        var doneBytes = 0L
        val fos = BufferedOutputStream(FileOutputStream(outFile), BUF_SIZE)
        var cos: OutputStream? = null
        try {
            cos = compress(fos, comp, level)
            BufferedInputStream(FileInputStream(src), BUF_SIZE).use { input ->
                copyStream(input, cos, ctx) { n ->
                    doneBytes += n
                    ctx.progress(doneBytes, total, src.name)
                }
            }
            cos.close()
        } catch (e: Throwable) {
            closeQuietly(cos)
            closeQuietly(fos)
            throw e
        }
        outFile.setLastModified(src.lastModified())
        return outPath
    }

    /** Tar düzenleme planı. */
    class EditPlan(
        val delete: (String) -> Boolean = { false },
        val rename: (String) -> String? = { null },
        val additions: List<Pair<SourceItem, String>> = emptyList(),
        val newDirs: List<String> = emptyList(),
    )

    /**
     * tar / tar.* arşivini yeniden yazarak düzenler (sil, yeniden adlandır, ekle, klasör oluştur).
     * Sıkıştırma türü korunur (düzey: varsayılan 5).
     */
    fun rewrite(path: String, k: Kind, plan: EditPlan, ctx: TaskContext) {
        if (!k.tar) throw UnsupportedArchiveException("Bu arşiv düzenlenemez")
        val original = File(path)
        val addBytes = plan.additions.sumOf { it.first.size }
        val total = original.length() + addBytes
        Space.require(original.absoluteFile.parentFile ?: original, total)
        val tmp = partFileFor(original)
        var kept = 0
        try {
            Source(original, k.comp).use { s ->
                val fos = BufferedOutputStream(FileOutputStream(tmp), BUF_SIZE)
                var tos: TarArchiveOutputStream? = null
                try {
                    tos = newTarOut(compress(fos, k.comp, 5))
                    val tin = TarArchiveInputStream(s.stream, "UTF-8")
                    while (true) {
                        ctx.ensureActive()
                        val t = tin.getNextEntry() ?: break
                        val p = normEntryPath(t.getName())
                        ctx.progress(s.counter.count, total, nameOf(p))
                        if (p.isEmpty() || plan.delete(p)) continue
                        if (t.isSparse()) throw UnsupportedArchiveException("Seyrek (sparse) dosya içeren tar düzenlenemez; önce çıkarıp yeniden sıkıştır")
                        val np = plan.rename(p)
                        if (np != null) t.setName(if (t.isDirectory()) "$np/" else np)
                        tos.putArchiveEntry(t)
                        if (t.isFile() && t.getSize() > 0) copyStream(tin, tos, ctx) {}
                        tos.closeArchiveEntry()
                        kept++
                    }
                    for (d in plan.newDirs) {
                        val e = TarArchiveEntry("$d/")
                        e.setModTime(System.currentTimeMillis())
                        tos.putArchiveEntry(e)
                        tos.closeArchiveEntry()
                    }
                    var doneAdd = 0L
                    val base = original.length()
                    for ((src, entryPath) in plan.additions) {
                        ctx.ensureActive()
                        putSource(tos, src, entryPath, ctx) { n ->
                            doneAdd += n
                            ctx.progress(base + doneAdd, total, src.file.name)
                        }
                    }
                    tos.finish()
                    tos.close()
                } catch (e: Throwable) {
                    closeQuietly(tos)
                    closeQuietly(fos)
                    throw e
                }
            }
            ctx.ensureActive()
            // Yenisi baştan sona okunabiliyor ve beklenen sayıda girdi içeriyorsa eskisinin yerine geçer.
            val want = kept + plan.newDirs.size + plan.additions.size
            val got = try { countEntries(tmp, k.comp, ctx) } catch (e: IOException) { throw IOException("Yeni arşiv doğrulanamadı; eskisi olduğu gibi duruyor", e) }
            if (got != want) throw IOException("Yeni arşiv doğrulanamadı; eskisi olduğu gibi duruyor")
            CopyEngine.moveOver(tmp, original)
        } finally {
            TempFiles.release(tmp)
        }
    }

    private fun countEntries(file: File, comp: Comp, ctx: TaskContext): Int = Source(file, comp).use { s ->
        val tin = TarArchiveInputStream(s.stream, "UTF-8")
        var n = 0
        while (true) {
            ctx.ensureActive()
            tin.getNextEntry() ?: break
            n++
        }
        n
    }
}

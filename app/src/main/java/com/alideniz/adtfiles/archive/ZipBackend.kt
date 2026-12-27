package com.alideniz.adtfiles.archive

import com.alideniz.adtfiles.core.Space
import com.alideniz.adtfiles.core.TempFiles
import com.alideniz.adtfiles.ops.CopyEngine
import com.alideniz.adtfiles.ops.TaskContext
import net.lingala.zip4j.ZipFile
import net.lingala.zip4j.exception.ZipException
import net.lingala.zip4j.io.outputstream.SplitOutputStream
import net.lingala.zip4j.io.outputstream.ZipOutputStream
import net.lingala.zip4j.model.FileHeader
import net.lingala.zip4j.model.ZipParameters
import net.lingala.zip4j.model.enums.AesKeyStrength
import net.lingala.zip4j.model.enums.CompressionLevel
import net.lingala.zip4j.model.enums.CompressionMethod
import net.lingala.zip4j.model.enums.EncryptionMethod
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.nio.charset.Charset

/** zip4j: karakter kodlamalı / bölünmüş zip okuma ve tüm zip oluşturma (AES-256, ZipCrypto, bölme). */
internal object ZipBackend {

    private fun charsetOf(name: String?): Charset? {
        if (name.isNullOrBlank() || name.equals("auto", true)) return null
        return try { Charset.forName(name) } catch (_: Throwable) { null }
    }

    private fun zipFile(path: String, password: String?, charset: String?): ZipFile {
        val zf = if (password != null) ZipFile(File(path), password.toCharArray()) else ZipFile(File(path))
        charsetOf(charset)?.let { zf.setCharset(it) }
        return zf
    }

    private fun methodName(h: FileHeader): String {
        val m = h.getCompressionMethod()?.name ?: "?"
        return when (h.getEncryptionMethod()) {
            EncryptionMethod.AES -> "$m AES"
            EncryptionMethod.ZIP_STANDARD, EncryptionMethod.ZIP_STANDARD_VARIANT_STRONG -> "$m ZipCrypto"
            else -> m
        }
    }

    private fun rawEntries(zf: ZipFile): List<Pair<ArchiveEntry, FileHeader>> {
        val headers = zf.getFileHeaders()
        val list = ArrayList<Pair<ArchiveEntry, FileHeader>>(headers.size)
        for ((i, h) in headers.withIndex()) {
            val path = normEntryPath(h.getFileName())
            if (path.isEmpty()) continue
            list.add(
                ArchiveEntry(
                    path = path,
                    name = nameOf(path),
                    isDir = h.isDirectory(),
                    size = h.getUncompressedSize(),
                    packedSize = h.getCompressedSize(),
                    modified = h.getLastModifiedTimeEpoch(),
                    encrypted = h.isEncrypted(),
                    crc = h.getCrc(),
                    method = methodName(h),
                    index = i,
                ) to h
            )
        }
        return list
    }

    fun open(path: String, charset: String?): ArchiveInfo {
        val zf = zipFile(path, null, charset)
        try {
            val raw = rawEntries(zf).map { it.first }
            val vols = Volumes.allVolumeFiles(path)
            return ArchiveInfo(
                path = path,
                format = "ZIP",
                entries = synthesizeDirs(raw),
                encrypted = raw.any { it.encrypted },
                headerEncrypted = false,
                solid = false,
                multiVolume = vols.size > 1,
                comment = try { zf.getComment() } catch (_: Throwable) { null }?.takeIf { it.isNotBlank() },
                totalSize = raw.filter { !it.isDir }.sumOf { it.size },
                packedSize = vols.sumOf { it.length() },
                editable = ArchiveEngine.isEditable(path),
            )
        } catch (e: ZipException) {
            throw UnsupportedArchiveException("Zip açılamadı: ${e.message}")
        } finally {
            closeQuietly(zf)
        }
    }

    /** Diske yazma hatası (yer doldu…) şifre hatasıyla karışmasın diye ayrı sarılır. */
    private class DiskException(val io: IOException) : RuntimeException(io)

    private class WriteErrors(private val out: OutputStream) : OutputStream() {
        override fun write(b: Int) = try { out.write(b) } catch (e: IOException) { throw DiskException(e) }
        override fun write(b: ByteArray, off: Int, len: Int) = try { out.write(b, off, len) } catch (e: IOException) { throw DiskException(e) }
    }

    /**
     * Girdiyi okurken çıkan hatayı anlamlandırır. Yanlış ZipCrypto şifresi 1/256 olasılıkla başlık
     * denetimini geçer ve ancak "bozuk veri" ya da CRC hatasıyla belli olur; şifrenin doğruluğu başka
     * bir girdide kanıtlanmadıysa bu, bozuk arşiv değil yanlış şifre sayılır.
     */
    private inline fun reading(e: ArchiveEntry, password: String?, passwordProven: Boolean, block: () -> Unit) {
        try {
            block()
        } catch (ex: DiskException) {
            throw ex.io
        } catch (ex: IOException) {
            val type = (ex as? ZipException)?.getType()
            if (type == ZipException.Type.UNKNOWN_COMPRESSION_METHOD) throw UnsupportedArchiveException("Desteklenmeyen sıkıştırma yöntemi")
            if (e.encrypted) {
                if (password == null) throw PasswordRequiredException()
                if (type == ZipException.Type.WRONG_PASSWORD || !passwordProven) throw WrongPasswordException()
            }
            throw IOException("“${e.name}” okunamadı: arşiv bozuk (${ex.message ?: "veri hatası"})", ex)
        }
    }

    suspend fun extract(
        path: String, password: String?, charset: String?, resolver: TargetResolver,
        ctx: TaskContext, done: MutableSet<String>,
    ): Int {
        val zf = zipFile(path, password, charset)
        try {
            val raw = rawEntries(zf)
            val dirTimes = HashMap<File, Long>()
            for (e in synthesizeDirs(raw.map { it.first })) {
                if (!e.isDir) continue
                val t = resolver.target(e.path, true) ?: continue
                resolver.ensureDir(t)
                if (e.modified > 0) dirTimes[t] = e.modified
            }
            val jobs = ArrayList<Triple<ArchiveEntry, FileHeader, File>>()
            for ((e, h) in raw) {
                if (e.isDir || done.contains(e.path)) continue
                val t = resolver.target(e.path, false, e.size, e.modified) ?: continue
                jobs.add(Triple(e, h, t))
            }
            if (jobs.any { it.first.encrypted } && password == null) throw PasswordRequiredException()
            val total = jobs.sumOf { it.first.size }
            resolver.begin(total, jobs.sumOf { it.first.packedSize })
            var doneBytes = 0L
            var count = 0
            var passwordProven = false
            for ((e, h, target) in jobs) {
                ctx.ensureActive()
                ctx.progress(doneBytes, total, e.name)
                target.parentFile?.let { resolver.ensureDir(it) }
                val part = resolver.part(target)
                try {
                    var written = 0L
                    FileOutputStream(part.file).use { fos ->
                        val out = BufferedOutputStream(fos, BUF_SIZE)
                        reading(e, password, passwordProven) {
                            zf.getInputStream(h).use { input ->
                                copyStream(input, WriteErrors(out), ctx) { n ->
                                    try { resolver.space.add(n) } catch (x: IOException) { throw DiskException(x) }
                                    written += n
                                    // Başlıkta yazandan fazlası geliyorsa boyut bilerek yanlış yazılmıştır.
                                    if (written > e.size) throw IOException("başlıktaki boyut yanlış")
                                    doneBytes += n
                                    ctx.progress(doneBytes, total, e.name)
                                }
                            }
                        }
                        out.flush()
                    }
                    if (written != e.size) throw IOException("“${e.name}” eksik çıktı: arşiv bozuk olabilir")
                    part.commit(e.modified)
                    if (e.encrypted && e.size > 0) passwordProven = true
                    done.add(e.path)
                    count++
                } finally {
                    part.discard()
                }
            }
            applyDirTimes(dirTimes)
            return count
        } finally {
            closeQuietly(zf)
        }
    }

    fun test(path: String, password: String?, charset: String?, ctx: TaskContext): TestResult {
        val zf = zipFile(path, password, charset)
        try {
            val files = rawEntries(zf).filter { !it.first.isDir }
            if (files.any { it.first.encrypted } && password == null) throw PasswordRequiredException()
            val total = files.sumOf { it.first.size }
            var doneBytes = 0L
            val errors = ArrayList<String>()
            val sink = object : OutputStream() {
                override fun write(b: Int) {}
                override fun write(b: ByteArray, off: Int, len: Int) {}
            }
            var passwordProven = false
            for ((e, h) in files) {
                ctx.ensureActive()
                try {
                    var read = 0L
                    reading(e, password, passwordProven) {
                        zf.getInputStream(h).use { input ->
                            copyStream(input, sink, ctx) { n ->
                                read += n
                                doneBytes += n
                                ctx.progress(doneBytes, total, e.name)
                            }
                        }
                    }
                    if (read != e.size) errors.add("${e.path}: eksik veri")
                    else if (e.encrypted && e.size > 0) passwordProven = true
                } catch (ex: IOException) {
                    errors.add("${e.path}: ${ex.message}")
                }
            }
            return TestResult(errors.isEmpty(), files.size, errors)
        } finally {
            closeQuietly(zf)
        }
    }

    /** Şifreyi en küçük şifreli girdiyle dener. */
    private fun checkPassword(path: String, password: String) {
        val zf = zipFile(path, password, null)
        try {
            val (e, h) = rawEntries(zf).filter { it.first.encrypted && it.first.size > 0 }.minByOrNull { it.first.size } ?: return
            reading(e, password, false) { zf.getInputStream(h).use { s -> val b = ByteArray(BUF_SIZE); while (s.read(b) >= 0) Unit } }
        } finally {
            closeQuietly(zf)
        }
    }

    /**
     * Zip düzenleme: ekleme, silme, ad değiştirme, klasör. [makePlan] ham girdilerden yeni öğe listesini verir.
     * Kopya üzerinde çalışır; sonuç beklenen adları, boyutları ve sağlamaları taşımıyorsa asıl arşive dokunulmaz.
     */
    suspend fun edit(path: String, password: String?, ctx: TaskContext, makePlan: suspend (List<ArchiveEntry>) -> List<SevenZipBackend.Upd>?) {
        val original = File(path)
        val dir = original.absoluteFile.parentFile ?: throw IOException("Geçersiz arşiv yolu")
        fun raw(p: String) = SevenZipBackend.openRaw(p, null).use { SevenZipBackend.rawEntries(it, "") }
        val before = raw(path)
        val plan = makePlan(before) ?: return
        val names = HashMap<Int, String>()
        val keep = HashSet<Int>()
        val items = ArrayList<SourceItem>()
        for (u in plan) when (u) {
            is SevenZipBackend.Upd.Keep -> keep.add(u.old)
            is SevenZipBackend.Upd.Rename -> { keep.add(u.old); names[u.old] = u.newPath }
            is SevenZipBackend.Upd.NewDir -> items.add(SourceItem(original, u.path, true, 0, u.time))
            is SevenZipBackend.Upd.NewFile -> items.add(SourceItem(u.file, u.path, false, u.file.length(), u.file.lastModified()))
        }
        val drop = before.map { it.index }.filterNotTo(HashSet()) { it in keep }
        if (names.isEmpty() && drop.isEmpty() && items.isEmpty()) return
        val adding = items.any { !it.isDir }
        val secret = adding && before.any { it.encrypted }
        if (secret) {
            // Şifreli arşive şifresiz (ya da başka şifreyle) dosya eklenmesin.
            if (password == null) throw PasswordRequiredException()
            checkPassword(path, password)
        }
        Space.require(dir, original.length() + 2 * items.sumOf { it.size })
        val tmp = TempFiles.create(dir)
        val extra = if (items.isEmpty()) null else TempFiles.create(dir)
        try {
            if (extra != null) {
                val aes = before.none { it.encrypted } || before.any { it.method?.contains("AES", true) == true }
                val opts = CompressOptions(
                    ArchiveType.ZIP, password = if (secret) password else null,
                    zipEncryption = if (aes) ZipEncryption.AES256 else ZipEncryption.ZIPCRYPTO,
                )
                create(items, extra.path, opts, ctx)
                val t = test(extra.path, opts.password, null, ctx)
                if (!t.ok) throw IOException("Eklenen dosya doğrulanamadı; arşiv olduğu gibi duruyor")
            }
            ZipEditor.edit(original, tmp, names, drop, extra, before.size, ctx)
            ctx.ensureActive()
            val after = if (keep.isEmpty() && items.isEmpty()) emptyList() else raw(tmp.path)
            val want = before.filter { it.index in keep }
            val same = after.size == want.size + items.size && want.indices.all { i ->
                val o = want[i]
                val n = after[i]
                n.path == (names[o.index] ?: o.path) && n.size == o.size && n.crc == o.crc && n.isDir == o.isDir && n.encrypted == o.encrypted
            } && items.indices.all { i ->
                val n = after[want.size + i]
                n.path == normEntryPath(items[i].entryPath) && n.isDir == items[i].isDir && n.size == items[i].size
            }
            if (!same) throw IOException("Yeni arşiv doğrulanamadı; eskisi olduğu gibi duruyor")
            CopyEngine.moveOver(tmp, original)
        } finally {
            TempFiles.release(tmp)
            TempFiles.release(extra)
        }
    }

    private fun level(l: Int): CompressionLevel = when (l.coerceIn(1, 9)) {
        1 -> CompressionLevel.FASTEST
        2 -> CompressionLevel.FASTER
        3 -> CompressionLevel.FAST
        4 -> CompressionLevel.MEDIUM_FAST
        5 -> CompressionLevel.NORMAL
        6 -> CompressionLevel.HIGHER
        7 -> CompressionLevel.MAXIMUM
        8 -> CompressionLevel.PRE_ULTRA
        else -> CompressionLevel.ULTRA
    }

    /** Zip oluşturur. Bölünmüşse parçalar "x.z01, x.z02 … x.zip"; döndürülen yol "x.zip" (açılış dosyası). */
    fun create(items: List<SourceItem>, outPath: String, opts: CompressOptions, ctx: TaskContext): String {
        val password = opts.password?.takeIf { it.isNotEmpty() }
        val store = opts.level <= 0 || opts.method == CompressMethod.STORE
        val outFile = File(outPath)
        val rawOut: OutputStream = if (opts.volumeSize > 0) {
            SplitOutputStream(outFile, opts.volumeSize.coerceAtLeast(65536L))
        } else {
            BufferedOutputStream(FileOutputStream(outFile), BUF_SIZE)
        }
        val total = items.sumOf { it.size }
        var doneBytes = 0L
        val zos = ZipOutputStream(rawOut, password?.toCharArray(), Charsets.UTF_8)
        try {
            for (s in items) {
                ctx.ensureActive()
                val p = ZipParameters()
                p.setLastModifiedFileTime(if (s.modified > 0) s.modified else System.currentTimeMillis())
                if (s.isDir) {
                    p.setFileNameInZip(s.entryPath + "/")
                    p.setCompressionMethod(CompressionMethod.STORE)
                    p.setEncryptFiles(false)
                    zos.putNextEntry(p)
                    zos.closeEntry()
                    continue
                }
                p.setFileNameInZip(s.entryPath)
                if (store) {
                    p.setCompressionMethod(CompressionMethod.STORE)
                    p.setEntrySize(s.size)
                } else {
                    p.setCompressionMethod(CompressionMethod.DEFLATE)
                    p.setCompressionLevel(level(opts.level))
                }
                // Boş dosyada şifrelenecek bir şey yok; şifreli yazılınca 7-Zip onu "bozuk" sayıyordu.
                if (password != null && s.size > 0) {
                    p.setEncryptFiles(true)
                    if (opts.zipEncryption == ZipEncryption.AES256) {
                        p.setEncryptionMethod(EncryptionMethod.AES)
                        p.setAesKeyStrength(AesKeyStrength.KEY_STRENGTH_256)
                    } else {
                        p.setEncryptionMethod(EncryptionMethod.ZIP_STANDARD)
                    }
                }
                zos.putNextEntry(p)
                BufferedInputStream(FileInputStream(s.file), BUF_SIZE).use { input ->
                    copyStream(input, zos, ctx) { n ->
                        doneBytes += n
                        ctx.progress(doneBytes, total, s.file.name)
                    }
                }
                zos.closeEntry()
            }
            zos.close()
        } catch (e: Throwable) {
            closeQuietly(zos)
            closeQuietly(rawOut)
            throw e
        }
        return outPath
    }
}

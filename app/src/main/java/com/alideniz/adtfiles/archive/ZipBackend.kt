package com.alideniz.adtfiles.archive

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

    private fun mapZipError(e: ZipException, encrypted: Boolean, password: String?): Exception {
        val t = e.getType()
        if (encrypted && (t == ZipException.Type.WRONG_PASSWORD || t == ZipException.Type.CHECKSUM_MISMATCH)) {
            return if (password == null) PasswordRequiredException() else WrongPasswordException()
        }
        if (t == ZipException.Type.UNKNOWN_COMPRESSION_METHOD) {
            return UnsupportedArchiveException("Desteklenmeyen sıkıştırma yöntemi")
        }
        return IOException(e.message ?: "Zip hatası", e)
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
                t.mkdirs()
                if (e.modified > 0) dirTimes[t] = e.modified
            }
            val jobs = ArrayList<Triple<ArchiveEntry, FileHeader, File>>()
            for ((e, h) in raw) {
                if (e.isDir || done.contains(e.path)) continue
                val t = resolver.target(e.path, false) ?: continue
                jobs.add(Triple(e, h, t))
            }
            if (jobs.any { it.first.encrypted } && password == null) throw PasswordRequiredException()
            val total = jobs.sumOf { it.first.size }
            var doneBytes = 0L
            var count = 0
            for ((e, h, target) in jobs) {
                ctx.ensureActive()
                ctx.progress(doneBytes, total, e.name)
                target.parentFile?.mkdirs()
                val tmp = partFileFor(target)
                try {
                    zf.getInputStream(h).use { input ->
                        BufferedOutputStream(FileOutputStream(tmp), BUF_SIZE).use { out ->
                            copyStream(input, out, ctx) { n ->
                                doneBytes += n
                                ctx.progress(doneBytes, total, e.name)
                            }
                        }
                    }
                    commitPart(tmp, target, e.modified)
                    done.add(e.path)
                    count++
                } catch (ex: ZipException) {
                    deleteQuietly(tmp)
                    throw mapZipError(ex, e.encrypted, password)
                } catch (ex: Throwable) {
                    deleteQuietly(tmp)
                    throw ex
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
            for ((e, h) in files) {
                ctx.ensureActive()
                try {
                    zf.getInputStream(h).use { input ->
                        copyStream(input, sink, ctx) { n ->
                            doneBytes += n
                            ctx.progress(doneBytes, total, e.name)
                        }
                    }
                } catch (ex: ZipException) {
                    val mapped = mapZipError(ex, e.encrypted, password)
                    if (mapped is WrongPasswordException || mapped is PasswordRequiredException) throw mapped
                    errors.add("${e.path}: ${ex.message}")
                } catch (ex: IOException) {
                    errors.add("${e.path}: ${ex.message}")
                }
            }
            return TestResult(errors.isEmpty(), files.size, errors)
        } finally {
            closeQuietly(zf)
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
    fun create(items: List<SourceItem>, outPath: String, opts: CompressOptions, ctx: TaskContext, created: MutableList<File>): String {
        val password = opts.password?.takeIf { it.isNotEmpty() }
        val store = opts.level <= 0 || opts.method == CompressMethod.STORE
        val outFile = File(outPath)
        created.add(outFile)
        val base = outFile.name.substringBeforeLast('.')
        // Bölünmüş parçaları da temizlik listesine ekle
        if (opts.volumeSize > 0) {
            for (i in 1..99) created.add(File(outFile.parentFile, base + ".z" + i.toString().padStart(2, '0')))
        }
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
                if (password != null) {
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

package com.alideniz.adtfiles.archive

import com.alideniz.adtfiles.core.Space
import com.alideniz.adtfiles.core.TempFiles
import com.alideniz.adtfiles.ops.CopyEngine
import com.alideniz.adtfiles.ops.TaskContext
import net.sf.sevenzipjbinding.ArchiveFormat
import net.sf.sevenzipjbinding.ExtractAskMode
import net.sf.sevenzipjbinding.ExtractOperationResult
import net.sf.sevenzipjbinding.IArchiveExtractCallback
import net.sf.sevenzipjbinding.ICryptoGetTextPassword
import net.sf.sevenzipjbinding.IInArchive
import net.sf.sevenzipjbinding.IInStream
import net.sf.sevenzipjbinding.IOutCreateCallback
import net.sf.sevenzipjbinding.IOutItem7z
import net.sf.sevenzipjbinding.IOutItemAllFormats
import net.sf.sevenzipjbinding.IOutStream
import net.sf.sevenzipjbinding.ISequentialInStream
import net.sf.sevenzipjbinding.ISequentialOutStream
import net.sf.sevenzipjbinding.PropID
import net.sf.sevenzipjbinding.SevenZip
import net.sf.sevenzipjbinding.SevenZipException
import net.sf.sevenzipjbinding.impl.OutItemFactory
import net.sf.sevenzipjbinding.impl.RandomAccessFileInStream
import net.sf.sevenzipjbinding.impl.RandomAccessFileOutStream
import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.util.Date

/** 7-Zip-JBinding üzerinden okuma / çıkarma / test / 7z oluşturma / 7z-zip düzenleme. */
internal object SevenZipBackend {

    /** Açık arşiv + kaynakları. */
    class Opened(
        val archive: IInArchive,
        val callback: OpenCallback,
        private val stream: Closeable?,
    ) : Closeable {
        val headerEncrypted: Boolean get() = callback.passwordAsked

        override fun close() {
            closeQuietly(archive)
            closeQuietly(stream)
            closeQuietly(callback)
        }
    }

    /** Arşivi açar. Başlık şifreliyse PasswordRequired / WrongPassword fırlatır. */
    fun openRaw(path: String, password: String?): Opened {
        if (!ArchiveEngine.nativeReady()) throw UnsupportedArchiveException("7-Zip yerel kütüphanesi yüklenemedi")
        val first = Volumes.firstVolume(path)
        val name = File(first).name
        val numbered = Volumes.isNumberedPart(name)
        // ".001" parçaları tek akışta birleştiriliyor: 7-Zip'e ".NNN" uzantısız ad bildir (bkz. OpenCallback.reportedName)
        val cb = OpenCallback(first, password, if (numbered) first.substring(0, first.length - 4) else first)
        var stream: Closeable? = null
        try {
            val inStream: IInStream
            if (numbered) {
                Volumes.missingPart(first)?.let { throw UnsupportedArchiveException("Eksik parça: “$it” bulunamadı") }
                val ms = MultiPartInStream(Volumes.numberedParts(first))
                stream = ms
                inStream = ms
            } else {
                inStream = cb.getStream(first) ?: throw IOException("Dosya açılamadı: $name")
            }
            val arc = SevenZip.openInArchive(null, inStream, cb)
            return Opened(arc, cb, stream)
        } catch (e: SevenZipException) {
            closeQuietly(stream)
            closeQuietly(cb)
            if (cb.passwordAsked) {
                if (password.isNullOrEmpty()) throw PasswordRequiredException() else throw WrongPasswordException()
            }
            throw UnsupportedArchiveException(
                if (numbered) "Arşiv açılamadı: ${Volumes.numberedParts(first).size} parça bulundu, son parçalar eksik ya da dosya bozuk olabilir"
                else "Arşiv açılamadı ya da biçim desteklenmiyor",
            )
        } catch (e: Throwable) {
            closeQuietly(stream)
            closeQuietly(cb)
            throw e
        }
    }

    private fun bool(a: IInArchive, i: Int, p: PropID): Boolean =
        (try { a.getProperty(i, p) } catch (_: Throwable) { null }) as? Boolean ?: false

    private fun long(a: IInArchive, i: Int, p: PropID): Long {
        val v = try { a.getProperty(i, p) } catch (_: Throwable) { null }
        return when (v) {
            is Long -> v
            is Int -> v.toLong() and 0xFFFFFFFFL
            is Number -> v.toLong()
            else -> 0L
        }
    }

    private fun time(a: IInArchive, i: Int): Long =
        ((try { a.getProperty(i, PropID.LAST_MODIFICATION_TIME) } catch (_: Throwable) { null }) as? Date)?.time ?: 0L

    /** Ham girdiler (sentez yok). */
    fun rawEntries(op: Opened, fallbackName: String): List<ArchiveEntry> {
        val a = op.archive
        val n = a.getNumberOfItems()
        val list = ArrayList<ArchiveEntry>(n)
        for (i in 0 until n) {
            var path = normEntryPath(try { a.getStringProperty(i, PropID.PATH) } catch (_: Throwable) { null })
            if (path.isEmpty()) path = if (n == 1) fallbackName else "${fallbackName}_$i"
            val crcRaw = try { a.getProperty(i, PropID.CRC) } catch (_: Throwable) { null }
            val crc = when (crcRaw) {
                is Int -> crcRaw.toLong() and 0xFFFFFFFFL
                is Long -> crcRaw
                else -> null
            }
            list.add(
                ArchiveEntry(
                    path = path,
                    name = nameOf(path),
                    isDir = bool(a, i, PropID.IS_FOLDER),
                    size = long(a, i, PropID.SIZE),
                    packedSize = long(a, i, PropID.PACKED_SIZE),
                    modified = time(a, i),
                    encrypted = bool(a, i, PropID.ENCRYPTED),
                    crc = crc,
                    method = try { a.getStringProperty(i, PropID.METHOD) } catch (_: Throwable) { null },
                    index = i,
                )
            )
        }
        return list
    }

    fun open(path: String, password: String?, fallbackName: String): ArchiveInfo {
        openRaw(path, password).use { op ->
            val raw = rawEntries(op, fallbackName)
            val a = op.archive
            val solid = (try { a.getArchiveProperty(PropID.SOLID) } catch (_: Throwable) { null }) as? Boolean ?: false
            val comment = try { a.getStringArchiveProperty(PropID.COMMENT) } catch (_: Throwable) { null }
            val fmt = try { a.getArchiveFormat()?.getMethodName() } catch (_: Throwable) { null } ?: "?"
            val vols = Volumes.allVolumeFiles(path)
            val packed = vols.sumOf { it.length() }
            val headerEnc = op.headerEncrypted
            return ArchiveInfo(
                path = path,
                format = fmt,
                entries = synthesizeDirs(raw),
                encrypted = headerEnc || raw.any { it.encrypted },
                headerEncrypted = headerEnc,
                solid = solid,
                multiVolume = vols.size > 1,
                comment = comment?.takeIf { it.isNotBlank() },
                totalSize = raw.filter { !it.isDir }.sumOf { it.size },
                packedSize = packed,
                editable = ArchiveEngine.isEditable(path),
            )
        }
    }

    private fun failText(r: ExtractOperationResult?): String = when (r) {
        ExtractOperationResult.CRCERROR -> "CRC hatası"
        ExtractOperationResult.DATAERROR -> "Veri hatası"
        ExtractOperationResult.UNSUPPORTEDMETHOD -> "Desteklenmeyen yöntem"
        ExtractOperationResult.WRONG_PASSWORD -> "Şifre yanlış"
        ExtractOperationResult.UNEXPECTED_END -> "Beklenmeyen dosya sonu"
        ExtractOperationResult.HEADERS_ERROR -> "Başlık hatası"
        ExtractOperationResult.IS_NOT_ARC -> "Arşiv değil"
        ExtractOperationResult.DATA_AFTER_END -> "Sonda fazladan veri"
        ExtractOperationResult.UNAVAILABLE -> "Veri yok (eksik cilt?)"
        else -> "Bilinmeyen hata"
    }

    private fun looksLikeWrongPassword(r: ExtractOperationResult?): Boolean =
        r == ExtractOperationResult.WRONG_PASSWORD || r == ExtractOperationResult.DATAERROR ||
            r == ExtractOperationResult.CRCERROR || r == ExtractOperationResult.UNSUPPORTEDMETHOD

    /** Çıkarma geri çağrısı. Hedefler önceden çözülmüş olarak gelir. */
    private class ExtractCb(
        private val targets: Map<Int, File>,
        private val entries: Map<Int, ArchiveEntry>,
        private val password: String?,
        private val ctx: TaskContext,
        private val testMode: Boolean,
        private val resolver: TargetResolver? = null,
    ) : IArchiveExtractCallback, ICryptoGetTextPassword {
        private var totalBytes = 0L
        var currentIndex = -1
        var currentMode: ExtractAskMode? = null
        var currentOut: BufferedOutputStream? = null
        var currentPart: Part? = null
        val okIndices = ArrayList<Int>()
        val failed = ArrayList<Pair<Int, ExtractOperationResult?>>()
        var passwordNeeded = false
        /** Diske yazarken çıkan asıl hata: 7-Zip yerel kodundan geçerken kaybolur, burada saklanır. */
        var ioError: IOException? = null

        private fun fail(message: String, e: IOException): Nothing {
            if (ioError == null) ioError = e
            throw SevenZipException(message, e)
        }

        override fun setTotal(total: Long) {
            this.totalBytes = total
        }

        override fun setCompleted(complete: Long) {
            if (ctx.isCancelled) throw SevenZipException("İptal edildi")
            ctx.progress(complete, totalBytes, entries[currentIndex]?.name ?: "")
        }

        override fun cryptoGetTextPassword(): String {
            if (password == null) {
                passwordNeeded = true
                throw SevenZipException("Şifre gerekli")
            }
            return password
        }

        override fun getStream(index: Int, extractAskMode: ExtractAskMode?): ISequentialOutStream? {
            if (ctx.isCancelled) throw SevenZipException("İptal edildi")
            closeCurrent()
            currentIndex = index
            currentMode = extractAskMode
            if (testMode || extractAskMode != ExtractAskMode.EXTRACT) return null
            val target = targets[index] ?: return null
            val e = entries[index]
            try {
                if (e == null || e.isDir) {
                    if (resolver != null) resolver.ensureDir(target) else target.mkdirs()
                    return null
                }
                target.parentFile?.let { if (resolver != null) resolver.ensureDir(it) else it.mkdirs() }
                val part = resolver?.part(target) ?: Part(partFileFor(target), target)
                currentPart = part
                val out = BufferedOutputStream(FileOutputStream(part.file), BUF_SIZE)
                currentOut = out
                return ISequentialOutStream { data ->
                    try {
                        out.write(data)
                        resolver?.space?.add(data.size.toLong())
                    } catch (ex: IOException) {
                        fail("Yazılamadı: ${target.name}", ex)
                    }
                    data.size
                }
            } catch (ex: IOException) {
                fail("Dosya oluşturulamadı: ${target.name}", ex)
            }
        }

        override fun prepareOperation(extractAskMode: ExtractAskMode?) {}

        override fun setOperationResult(extractOperationResult: ExtractOperationResult?) {
            val idx = currentIndex
            val out = currentOut
            val part = currentPart
            currentOut = null
            currentPart = null
            // Tampondaki son baytlar burada diske iner: hata yutulursa eksik dosya "tamam" sayılırdı.
            try {
                out?.close()
            } catch (ex: IOException) {
                part?.discard()
                fail("Yazılamadı", ex)
            }
            val wanted = testMode || (currentMode == ExtractAskMode.EXTRACT && targets.containsKey(idx))
            if (!wanted) {
                part?.discard()
                return
            }
            // Şifreli yazılmış boş dosya: 7-Zip'in sağlama denetimi yanılıyor, içerik ise zaten yok.
            val empty = entries[idx]?.let { it.encrypted && it.size == 0L } == true && (part == null || part.file.length() == 0L)
            if (extractOperationResult == ExtractOperationResult.OK || empty) {
                if (part != null) {
                    val target = targets[idx]
                    if (target != null) {
                        try {
                            part.commit(entries[idx]?.modified ?: 0L)
                        } catch (ex: IOException) {
                            part?.discard()
                            fail("Taşınamadı: ${target.name}", ex)
                        }
                    }
                }
                okIndices.add(idx)
            } else {
                part?.discard()
                failed.add(idx to extractOperationResult)
            }
        }

        /**
         * Yanlış şifreli ya da bozuk katı arşivde 7-Zip kimi girdiler için hiç sonuç bildirmeden "bitti"
         * diyebiliyor. İstenip de sonucu gelmeyen her girdi başarısız sayılır; yoksa eksik çıkarma
         * başarılı görünür ve "sonra arşivi sil" tek kopyayı silerdi.
         */
        fun failUnreported(indices: IntArray) {
            val seen = okIndices.toHashSet()
            failed.forEach { seen.add(it.first) }
            for (i in indices) if (i !in seen) failed.add(i to ExtractOperationResult.DATAERROR)
        }

        fun closeCurrent() {
            closeQuietly(currentOut)
            currentPart?.discard()
            currentOut = null
            currentPart = null
        }
    }

    /**
     * Çıkarır. [done] önceki denemelerde başarıyla çıkarılan girdi yollarını tutar (şifre döngüsü için).
     * Şifre gerekip yoksa PasswordRequired, yanlışsa WrongPassword fırlatır.
     */
    suspend fun extract(
        path: String, password: String?, resolver: TargetResolver, ctx: TaskContext,
        done: MutableSet<String>, fallbackName: String,
    ): Int {
        openRaw(path, password).use { op ->
            val raw = rawEntries(op, fallbackName)
            val targets = HashMap<Int, File>()
            val entries = HashMap<Int, ArchiveEntry>()
            val dirTimes = HashMap<File, Long>()
            var needPassword = false
            // Klasörleri ve sentezlenmiş üst klasörleri oluştur
            for (e in synthesizeDirs(raw)) {
                if (!e.isDir) continue
                val t = resolver.target(e.path, true) ?: continue
                resolver.ensureDir(t)
                if (e.modified > 0) dirTimes[t] = e.modified
            }
            for (e in raw) {
                if (e.isDir || done.contains(e.path)) continue
                val t = resolver.target(e.path, false, e.size, e.modified) ?: continue
                targets[e.index] = t
                entries[e.index] = e
                if (e.encrypted) needPassword = true
            }
            if (targets.isEmpty()) {
                applyDirTimes(dirTimes)
                return 0
            }
            if (needPassword && password == null) throw PasswordRequiredException()
            val indices = targets.keys.sorted().toIntArray()
            // Katı arşivde girdi başına sıkışık boyut güvenilir değil: oranı arşivin kendi boyutuna göre ölç.
            resolver.begin(entries.values.sumOf { it.size }, Volumes.allVolumeFiles(path).sumOf { it.length() })
            val cb = ExtractCb(targets, entries, password, ctx, false, resolver)
            try {
                op.archive.extract(indices, false, cb)
            } catch (e: SevenZipException) {
                cb.closeCurrent()
                if (ctx.isCancelled) throw cancelled()
                for (i in cb.okIndices) entries[i]?.let { done.add(it.path) }
                cb.ioError?.let { throw it }
                if (cb.passwordNeeded) throw PasswordRequiredException()
                throw IOException(e.message ?: "Çıkarma hatası", e)
            } finally {
                cb.closeCurrent()
            }
            if (ctx.isCancelled) throw cancelled()
            cb.ioError?.let { throw it }
            cb.failUnreported(indices)
            for (i in cb.okIndices) entries[i]?.let { done.add(it.path) }
            if (cb.failed.isNotEmpty()) {
                val encFail = cb.failed.any { (i, r) -> entries[i]?.encrypted == true && looksLikeWrongPassword(r) }
                // Şifreli başka bir dosya açıldıysa şifre doğrudur; kalan hata bozuk veridir, şifreyi tekrar sorma.
                val proven = cb.okIndices.any { i -> entries[i]?.let { it.encrypted && it.size > 0 } == true }
                if (encFail && !proven) {
                    if (cb.passwordNeeded || password == null) throw PasswordRequiredException()
                    throw WrongPasswordException()
                }
                val msg = cb.failed.take(3).joinToString("; ") { (i, r) -> "${entries[i]?.name}: ${failText(r)}" }
                throw IOException("${cb.failed.size} dosya çıkarılamadı ($msg)")
            }
            applyDirTimes(dirTimes)
            return cb.okIndices.size
        }
    }

    /** Bütünlük testi. */
    fun test(path: String, password: String?, ctx: TaskContext, fallbackName: String): TestResult {
        openRaw(path, password).use { op ->
            val raw = rawEntries(op, fallbackName)
            val files = raw.filter { !it.isDir }
            if (files.any { it.encrypted } && password == null) throw PasswordRequiredException()
            val entries = files.associateBy { it.index }
            val cb = ExtractCb(emptyMap(), entries, password, ctx, true)
            val indices = files.map { it.index }.sorted().toIntArray()
            try {
                op.archive.extract(indices, true, cb)
            } catch (e: SevenZipException) {
                if (ctx.isCancelled) throw cancelled()
                if (cb.passwordNeeded) throw PasswordRequiredException()
                return TestResult(false, cb.okIndices.size, listOf(e.message ?: "Test hatası"))
            }
            if (ctx.isCancelled) throw cancelled()
            cb.failUnreported(indices)
            val encFail = cb.failed.any { (i, r) -> entries[i]?.encrypted == true && looksLikeWrongPassword(r) }
            if (encFail && cb.okIndices.none { i -> entries[i]?.let { it.encrypted && it.size > 0 } == true }) throw WrongPasswordException()
            val errors = cb.failed.map { (i, r) -> "${entries[i]?.path}: ${failText(r)}" }
            return TestResult(errors.isEmpty(), files.size, errors)
        }
    }

    // ---------------------------------------------------------------- oluşturma

    /** 7z oluşturma geri çağrısı. */
    private class Create7zCb(
        private val items: List<SourceItem>,
        private val password: String?,
        private val ctx: TaskContext,
    ) : IOutCreateCallback<IOutItem7z>, ICryptoGetTextPassword {
        private var total = 0L
        private val openStreams = ArrayList<Closeable>()
        private var lastName = ""

        override fun setTotal(total: Long) {
            this.total = total
        }

        override fun setCompleted(complete: Long) {
            if (ctx.isCancelled) throw SevenZipException("İptal edildi")
            ctx.progress(complete, total, lastName)
        }

        override fun setOperationResult(operationResultOk: Boolean) {
            closeAll()
        }

        override fun getItemInformation(index: Int, outItemFactory: OutItemFactory<IOutItem7z>): IOutItem7z {
            val s = items[index]
            val item = outItemFactory.createOutItem()
            item.setPropertyPath(s.entryPath)
            item.setPropertyIsDir(s.isDir)
            item.setPropertyLastModificationTime(Date(if (s.modified > 0) s.modified else System.currentTimeMillis()))
            item.setDataSize(if (s.isDir) 0L else s.size)
            return item
        }

        override fun getStream(index: Int): ISequentialInStream? {
            if (ctx.isCancelled) throw SevenZipException("İptal edildi")
            closeAll()
            val s = items[index]
            if (s.isDir) return null
            lastName = s.file.name
            try {
                val raf = RandomAccessFile(s.file, "r")
                openStreams.add(raf)
                return RandomAccessFileInStream(raf)
            } catch (e: IOException) {
                throw SevenZipException("Okunamadı: ${s.file.name}", e)
            }
        }

        override fun cryptoGetTextPassword(): String? = password

        fun closeAll() {
            for (c in openStreams) closeQuietly(c)
            openStreams.clear()
        }
    }

    /** 7-Zip sarmalı içindeki asıl neden ("ENOSPC" gibi) varsa onun mesajı. */
    private fun rootMessage(e: Throwable): String? {
        var c: Throwable? = e
        while (c != null) {
            if (c is IOException && c !is SevenZipException) return c.message
            c = c.cause
        }
        return e.message
    }

    /** 7z oluşturur; döndürülen: ilk parça (bölünmüşse "x.7z.001"). */
    fun create7z(items: List<SourceItem>, outPath: String, opts: CompressOptions, ctx: TaskContext): String {
        if (!ArchiveEngine.nativeReady()) throw UnsupportedArchiveException("7-Zip yerel kütüphanesi yüklenemedi")
        val password = opts.password?.takeIf { it.isNotEmpty() }
        val level = if (opts.method == CompressMethod.STORE) 0 else opts.level.coerceIn(0, 9)
        val stream = if (opts.volumeSize > 0) VolumedOutStream(outPath, opts.volumeSize) else VolumedOutStream(File(outPath))
        try {
            if (SevenZipBundle.suits(items, opts)) SevenZipBundle.create(items, stream, opts, level, password, ctx)
            else createEach(items, stream, opts, level, password, ctx)
        } catch (e: SevenZipException) {
            if (ctx.isCancelled) throw cancelled()
            throw IOException(rootMessage(e) ?: "7z oluşturulamadı", e)
        } finally {
            closeQuietly(stream)
        }
        if (ctx.isCancelled) throw cancelled()
        return stream.volumeFile(0).path
    }

    /** Dosyaları 7-Zip'e tek tek verir (katı olmayan ya da tek dosyalı arşiv). */
    private fun createEach(items: List<SourceItem>, stream: VolumedOutStream, opts: CompressOptions, level: Int, password: String?, ctx: TaskContext) {
        val out = SevenZip.openOutArchive7z()
        val cb = Create7zCb(items, password, ctx)
        try {
            out.setLevel(level)
            out.setSolid(opts.solid)
            if (opts.threads > 0) out.setThreadCount(opts.threads)
            out.createArchive(stream, items.size, cb)
        } finally {
            cb.closeAll()
            closeQuietly(out)
        }
        if (password != null && opts.encryptNames) SevenZipHeader.encryptNames(stream::readAt, password)?.let { stream.apply(it) }
    }

    // ---------------------------------------------------------------- düzenleme (7z / zip)

    sealed class Upd {
        data class Keep(val old: Int) : Upd()
        data class Rename(val old: Int, val newPath: String) : Upd()
        data class NewDir(val path: String, val time: Long) : Upd()
        data class NewFile(val path: String, val file: File) : Upd()
    }

    private class UpdateCb(
        private val plan: List<Upd>,
        private val password: String?,
        private val ctx: TaskContext,
    ) : IOutCreateCallback<IOutItemAllFormats>, ICryptoGetTextPassword {
        private var total = 0L
        private val openStreams = ArrayList<Closeable>()
        private var lastName = ""

        override fun setTotal(total: Long) {
            this.total = total
        }

        override fun setCompleted(complete: Long) {
            if (ctx.isCancelled) throw SevenZipException("İptal edildi")
            ctx.progress(complete, total, lastName)
        }

        override fun setOperationResult(operationResultOk: Boolean) {
            closeAll()
        }

        override fun getItemInformation(index: Int, outItemFactory: OutItemFactory<IOutItemAllFormats>): IOutItemAllFormats {
            return when (val u = plan[index]) {
                is Upd.Keep -> outItemFactory.createOutItem(u.old)
                is Upd.Rename -> outItemFactory.createOutItemAndCloneProperties(u.old).also {
                    it.setPropertyPath(u.newPath)
                }
                is Upd.NewDir -> outItemFactory.createOutItem().also {
                    it.setPropertyPath(u.path)
                    it.setPropertyIsDir(true)
                    it.setPropertyLastModificationTime(Date(u.time))
                    it.setDataSize(0L)
                }
                is Upd.NewFile -> outItemFactory.createOutItem().also {
                    it.setPropertyPath(u.path)
                    it.setPropertyIsDir(false)
                    it.setPropertyLastModificationTime(Date(u.file.lastModified().takeIf { t -> t > 0 } ?: System.currentTimeMillis()))
                    it.setDataSize(u.file.length())
                }
            }
        }

        override fun getStream(index: Int): ISequentialInStream? {
            if (ctx.isCancelled) throw SevenZipException("İptal edildi")
            closeAll()
            val u = plan[index] as? Upd.NewFile ?: return null
            lastName = u.file.name
            try {
                val raf = RandomAccessFile(u.file, "r")
                openStreams.add(raf)
                return RandomAccessFileInStream(raf)
            } catch (e: IOException) {
                throw SevenZipException("Okunamadı: ${u.file.name}", e)
            }
        }

        override fun cryptoGetTextPassword(): String? = password

        fun closeAll() {
            for (c in openStreams) closeQuietly(c)
            openStreams.clear()
        }
    }

    /**
     * Arşivi yeniden yazar: [makePlan] eski ham girdilerden yeni öğe listesini üretir (askıya alınabilir:
     * çakışma soruları için). Sonuç geçici dosyaya yazılır ve özgün dosyanın yerine konur.
     */
    suspend fun update(
        path: String, password: String?, ctx: TaskContext,
        makePlan: suspend (List<ArchiveEntry>) -> List<Upd>?,
    ) {
        val original = File(path)
        val tmp = partFileFor(original)
        var expected = 0
        var secret = false
        /** Yenisinde bulunması gerekenler: yol → (boyut, sağlama). Yeni dosyanın sağlaması bilinmez. */
        val want = HashMap<String, Pair<Long, Long?>>()
        try {
            openRaw(path, password).use { op ->
                val raw = rawEntries(op, ArchiveEngine.baseName(original.name))
                val plan = makePlan(raw) ?: return
                expected = plan.size
                val byIndex = raw.associateBy { it.index }
                for (u in plan) when (u) {
                    is Upd.Keep -> byIndex[u.old]?.let { if (!it.isDir) want[it.path] = it.size to it.crc }
                    is Upd.Rename -> byIndex[u.old]?.let { if (!it.isDir) want[u.newPath] = it.size to it.crc }
                    is Upd.NewFile -> want[normEntryPath(u.path)] = u.file.length() to null
                    is Upd.NewDir -> Unit
                }
                ctx.ensureActive()
                val adding = plan.filterIsInstance<Upd.NewFile>()
                Space.require(original.absoluteFile.parentFile ?: original, original.length() + adding.sumOf { it.file.length() })
                if (adding.isNotEmpty() && raw.any { it.encrypted }) {
                    // Şifreli arşive şifresiz (ya da başka şifreyle) dosya eklenmesin.
                    if (password == null) throw PasswordRequiredException()
                    checkPassword(op, raw, password, ctx)
                }
                val fmt = op.archive.getArchiveFormat()
                if (fmt != ArchiveFormat.SEVEN_ZIP && fmt != ArchiveFormat.ZIP && fmt != ArchiveFormat.TAR) {
                    throw UnsupportedArchiveException("Bu arşiv biçimi düzenlenemez")
                }
                val out = op.archive.getConnectedOutArchive()
                secret = fmt == ArchiveFormat.SEVEN_ZIP && op.headerEncrypted
                val cb = UpdateCb(plan, password, ctx)
                val raf = RandomAccessFile(tmp, "rw")
                raf.setLength(0)
                val os = RandomAccessFileOutStream(raf)
                try {
                    out.updateItems(os, plan.size, cb)
                } catch (e: SevenZipException) {
                    if (ctx.isCancelled) throw cancelled()
                    throw IOException(rootMessage(e) ?: "Arşiv güncellenemedi", e)
                } finally {
                    cb.closeAll()
                    closeQuietly(raf)
                }
            }
            ctx.ensureActive()
            // Adları gizli bir arşiv düzenlenince de gizli kalmalı.
            if (secret) VolumedOutStream.existing(tmp).use { v -> SevenZipHeader.encryptNames(v::readAt, password.orEmpty())?.let { v.apply(it) } }
            // Yenisi açılıyor ve beklenen sayıda girdi içeriyorsa tek adımda eskisinin yerine geçer.
            val got = try {
                if (expected == 0) 0 // boş kalan arşiv: bazı biçimlerde açılacak bir şey yok
                else openRaw(tmp.path, password).use { op ->
                    for (e in rawEntries(op, "")) {
                        if (e.isDir) continue
                        val (size, crc) = want[e.path] ?: throw IOException("beklenmeyen girdi")
                        if (e.size != size || (crc != null && e.crc != null && crc != e.crc)) throw IOException("${e.name} farklı")
                    }
                    op.archive.getNumberOfItems()
                }
            } catch (e: Exception) {
                throw IOException("Yeni arşiv doğrulanamadı; eskisi olduğu gibi duruyor", e)
            }
            if (got != expected) throw IOException("Yeni arşiv doğrulanamadı; eskisi olduğu gibi duruyor")
            CopyEngine.moveOver(tmp, original)
        } finally {
            TempFiles.release(tmp)
        }
    }

    /** Şifreyi en küçük şifreli girdiyle dener. */
    private fun checkPassword(op: Opened, raw: List<ArchiveEntry>, password: String, ctx: TaskContext) {
        val probe = raw.filter { it.encrypted && !it.isDir && it.size > 0 }.minByOrNull { it.size } ?: return
        val cb = ExtractCb(emptyMap(), mapOf(probe.index to probe), password, SilentContext(ctx), true)
        try {
            op.archive.extract(intArrayOf(probe.index), true, cb)
        } catch (e: SevenZipException) {
            if (ctx.isCancelled) throw cancelled()
            throw WrongPasswordException()
        }
        if (probe.index !in cb.okIndices) throw WrongPasswordException()
    }
}

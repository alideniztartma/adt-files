package com.alideniz.adtfiles.archive

import android.content.Context
import android.util.Log
import com.alideniz.adtfiles.core.Names
import com.alideniz.adtfiles.core.SafePath
import com.alideniz.adtfiles.core.Space
import com.alideniz.adtfiles.core.TempFiles
import com.alideniz.adtfiles.core.Trees
import com.alideniz.adtfiles.ops.ConflictAction
import com.alideniz.adtfiles.ops.CopyEngine
import com.alideniz.adtfiles.ops.TaskContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import net.sf.sevenzipjbinding.SevenZip
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/**
 * ADT Files arşiv motoru. Okuma: 7-Zip-JBinding (7z, zip, rar, rar5, iso…), zip4j (karakter kodlamalı /
 * bölünmüş zip), commons-compress (tar, tar.*, gz/bz2/xz/zst/lz4/lzma/Z).
 * Oluşturma: 7z (7-Zip-JBinding, parçalı .7z.001…), zip (zip4j: AES-256/ZipCrypto, bölünmüş .z01…),
 * tar ve tar.* / tek dosya sıkıştırıcılar (commons-compress).
 * Tüm suspend fonksiyonlar Dispatchers.IO üzerinde çalışır.
 */
object ArchiveEngine {
    private const val TAG = "ArchiveEngine"

    @Volatile
    private var nativeOk = false
    private var nativeTried = false

    /** Yerel kütüphane yüklenemediyse son hata (Ayarlar > Hakkında için). */
    @Volatile
    var nativeError: Throwable? = null
        private set

    /** 7-Zip yerel kütüphanesini yükle; hata olursa yut, kaydet. */
    fun init(context: Context) {
        tryInitNative()
    }

    @Synchronized
    private fun tryInitNative(): Boolean {
        if (nativeOk) return true
        if (nativeTried) return false
        nativeTried = true
        try {
            SevenZip.initSevenZipFromPlatformJAR()
            nativeOk = SevenZip.isInitializedSuccessfully()
        } catch (t: Throwable) {
            nativeError = t
        }
        if (!nativeOk) {
            try {
                System.loadLibrary("7-Zip-JBinding")
                SevenZip.initLoadedLibraries()
                nativeOk = true
                nativeError = null
            } catch (t: Throwable) {
                if (nativeError == null) nativeError = t
                Log.e(TAG, "7-Zip-JBinding yüklenemedi", t)
            }
        }
        return nativeOk
    }

    internal fun nativeReady(): Boolean = nativeOk || tryInitNative()

    /** Ayarlar > Hakkında için. */
    val readFormats: List<String> = listOf(
        "7z", "zip", "zipx", "rar", "rar5", "tar", "gz", "tgz", "bz2", "tbz2", "xz", "txz", "lzma", "lz4", "zst",
        "tzst", "z", "taz", "lzh", "lha", "arj", "cab", "iso", "img", "udf", "wim", "dmg", "hfs", "chm", "cpio",
        "rpm", "deb", "ar", "xar", "nsis", "squashfs", "vhd", "fat", "ntfs", "mbr", "apk", "apks", "xapk", "jar",
        "war", "ear", "epub", "cbz", "cbr", "cb7", "7z.001", "zip.001", "part1.rar", "r00", "z01",
    )

    /** Oluşturulabilen biçimler. */
    val writeFormats: List<String> = ArchiveType.values().map { it.ext }

    private val archiveExts: Set<String> = setOf(
        "7z", "zip", "zipx", "rar", "tar", "gz", "tgz", "bz2", "tbz", "tbz2", "tb2", "xz", "txz", "lzma", "tlz",
        "lz4", "tlz4", "zst", "zstd", "tzst", "z", "taz", "lz", "lzh", "lha", "arj", "cab", "iso", "img", "wim",
        "swm", "esd", "dmg", "hfs", "chm", "cpio", "rpm", "deb", "ar", "a", "xar", "pkg", "apk", "apks", "xapk",
        "apkm", "aab", "jar", "war", "ear", "epub", "cbz", "cbr", "cb7", "udf", "vhd", "vhdx", "vmdk", "squashfs",
        "fat", "ntfs", "mbr", "msi", "nsis", "ecm",
    )

    private val zipFamily: Set<String> = setOf(
        "zip", "jar", "apk", "apks", "xapk", "apkm", "aab", "war", "ear", "epub", "cbz",
    )

    private fun ext(name: String): String = name.substringAfterLast('.', "").lowercase()

    /** Uzantıya göre arşiv mi (parça adları dahil). */
    fun isArchive(path: String): Boolean {
        val name = File(path).name
        if (name.isEmpty()) return false
        if (Volumes.isNumberedPart(name) || Volumes.isRarVolumeName(name) || Volumes.isZipPartName(name)) return true
        if (TarBackend.kindOf(name) != null) return true
        val e = ext(name)
        return e.isNotEmpty() && e != name.lowercase() && e in archiveExts
    }

    /** 7z, zip, tar, tar.gz/.bz2/.xz/.zst/.lz4 (tek parça). */
    fun isEditable(path: String): Boolean {
        val f = File(path)
        val name = f.name
        if (Volumes.isNumberedPart(name) || Volumes.isRarVolumeName(name) || Volumes.isZipPartName(name)) return false
        val lower = name.lowercase()
        if (lower.endsWith(".7z")) return true
        if (lower.endsWith(".zip")) return !Volumes.isSplitZip(path)
        val k = TarBackend.kindOf(name) ?: return false
        return k.tar && k.comp != Comp.LZMA && k.comp != Comp.Z
    }

    /** "a.tar.gz"→"a", "x.part1.rar"→"x", "b.7z.001"→"b", "c.zip"→"c". */
    fun baseName(fileName: String): String {
        var n = File(fileName).name
        Regex("""^(.*)\.part\d+\.rar$""", RegexOption.IGNORE_CASE).matchEntire(n)?.let { return it.groupValues[1].ifEmpty { n } }
        Regex("""^(.*)\.(\d{3})$""").matchEntire(n)?.let { n = it.groupValues[1] }
        Regex("""^(.*)\.[rz]\d{2,3}$""", RegexOption.IGNORE_CASE).matchEntire(n)?.let { return it.groupValues[1].ifEmpty { n } }
        TarBackend.kindOf(n)?.let { k -> return n.substring(0, n.length - k.extLen) }
        val dot = n.lastIndexOf('.')
        return if (dot > 0) n.substring(0, dot) else n
    }

    // ------------------------------------------------------------------ yönlendirme

    private sealed class Route {
        object Seven : Route()
        object Zip4j : Route()
        data class Tar(val kind: TarBackend.Kind) : Route()
    }

    private fun charsetGiven(cs: String?): Boolean = !cs.isNullOrBlank() && !cs.equals("auto", true)

    private fun route(path: String, charset: String?): Route {
        val first = Volumes.firstVolume(path)
        val name = File(first).name
        if (!Volumes.isNumberedPart(name)) {
            TarBackend.effectiveKind(first)?.let { return Route.Tar(it) }
        }
        val e = ext(name)
        if (e in zipFamily && (charsetGiven(charset) || Volumes.isSplitZip(first))) return Route.Zip4j
        return Route.Seven
    }

    private fun checkExists(path: String) {
        if (!File(path).exists()) throw FileNotFoundException("Dosya bulunamadı: ${File(path).name}")
    }

    // ------------------------------------------------------------------ okuma

    suspend fun open(path: String, password: String? = null, charset: String? = null): ArchiveInfo = withContext(Dispatchers.IO) {
        checkExists(path)
        val pw = password?.takeIf { it.isNotEmpty() }
        val first = Volumes.firstVolume(path)
        when (val r = route(path, charset)) {
            is Route.Tar -> TarBackend.open(first, r.kind)
            is Route.Zip4j -> ZipBackend.open(first, charset)
            is Route.Seven -> {
                try {
                    SevenZipBackend.open(path, pw, baseName(first))
                } catch (e: UnsupportedArchiveException) {
                    if (ext(first) in zipFamily) ZipBackend.open(first, charset) else throw e
                }
            }
        }
    }

    /** Bir girdiyi yeniden adlandırılmış önbellek klasörüne çıkarmak için ortak çekirdek. */
    private suspend fun extractCore(
        path: String, charset: String?, password: String?, resolver: TargetResolver,
        ctx: TaskContext, done: MutableSet<String>,
    ): Int {
        val first = Volumes.firstVolume(path)
        return when (val r = route(path, charset)) {
            is Route.Tar -> TarBackend.extract(first, r.kind, resolver, ctx, done)
            is Route.Zip4j -> ZipBackend.extract(first, password, charset, resolver, ctx, done)
            is Route.Seven -> try {
                SevenZipBackend.extract(path, password, resolver, ctx, done, baseName(first))
            } catch (e: WrongPasswordException) {
                if (!needsZip4jPassword(first, password)) throw e
                ZipBackend.extract(first, password, charset, resolver, ctx, done)
            }
        }
    }

    /**
     * 7-Zip, zip şifresini sistemin eski kod sayfasına çevirir: "şifre" gibi Türkçe harfli bir şifreyle
     * bu uygulamanın kendi yazdığı zip bile "şifre yanlış" derdi. zip4j UTF-8 kullanır.
     */
    private fun needsZip4jPassword(path: String, password: String?): Boolean =
        ext(path) in zipFamily && password != null && password.any { it.code >= 0x80 }

    /** Sormadan önce denenecek şifreler (bu oturumda aynı arşiv için girilen, sonra kayıtlı şifreler). */
    @Volatile
    var knownPasswords: (archivePath: String) -> List<String> = { emptyList() }

    /** Bir arşivi açan şifre: oturum boyunca aynı arşiv için yeniden sorulmasın diye bildirilir. */
    @Volatile
    var onPasswordWorked: (archivePath: String, password: String) -> Unit = { _, _ -> }

    /** Şifre döngüsü: PasswordRequired / WrongPassword → bilinen şifreler → ctx.askPassword (null → iptal). */
    private suspend fun <T> passwordLoop(path: String, initial: String?, ctx: TaskContext, block: suspend (String?) -> T): T {
        var pw = initial?.takeIf { it.isNotEmpty() }
        val first = Volumes.firstVolume(path)
        val name = File(first).name
        var asked = false
        val tried = HashSet<String>()
        val known = ArrayDeque<String>()
        var loaded = false
        while (true) {
            ctx.ensureActive()
            val failed = try {
                return block(pw).also { pw?.let { p -> onPasswordWorked(first, p) } }
            } catch (e: PasswordRequiredException) {
                pw != null
            } catch (e: WrongPasswordException) {
                true
            }
            pw?.let { tried.add(it) }
            if (!loaded) { loaded = true; known.addAll(knownPasswords(first).filter { it.isNotEmpty() }) }
            // Kullanıcı kendisi yazmaya başladıysa araya kayıtlı şifre sokma
            val next = if (asked) null else generateSequence { known.removeFirstOrNull() }.firstOrNull { it !in tried }
            if (next != null) { pw = next; continue }
            // Yanlış olan yalnızca kayıtlı şifrelerse kullanıcıya "yanlış yazdın" deme
            pw = ctx.askPassword(name, failed && (asked || initial != null))?.takeIf { it.isNotEmpty() } ?: throw cancelled()
            asked = true
        }
    }

    /** Şifresi bilinmeyen arşivi açar: önce şifresiz, sonra bilinen şifrelerle. Hiçbiri olmazsa istisnayı iletir. */
    suspend fun openWithKnown(path: String, password: String?, charset: String?): Pair<ArchiveInfo, String?> {
        try {
            return (open(path, password, charset) to password).also { password?.let { p -> onPasswordWorked(Volumes.firstVolume(path), p) } }
        } catch (e: PasswordRequiredException) {
            if (password != null) throw e
            for (p in knownPasswords(Volumes.firstVolume(path)).filter { it.isNotEmpty() }) {
                try {
                    return (open(path, p, charset) to p).also { onPasswordWorked(Volumes.firstVolume(path), p) }
                } catch (_: PasswordRequiredException) {
                } catch (_: WrongPasswordException) {
                }
            }
            throw e
        }
    }

    suspend fun extract(archivePath: String, opts: ExtractOptions, ctx: TaskContext): Int = withContext(Dispatchers.IO) {
        checkExists(archivePath)
        val dest = File(opts.destDir)
        val volumes = Volumes.allVolumeFiles(archivePath)
        val resolver = DestResolver(dest, opts.overwrite, opts.stripPrefix, opts.entries, ctx, protectedFiles = volumes)
        val done = HashSet<String>()
        var count = 0
        try {
            resolver.start()
            passwordLoop(archivePath, opts.password, ctx) { pw ->
                try {
                    count += extractCore(archivePath, opts.charset, pw, resolver, ctx, done)
                } catch (e: Throwable) {
                    count = done.size
                    throw e
                }
            }
            // Yarım kalan denemede çıkanlar (ör. karışık arşivde şifresizler) da sayılır.
            count = maxOf(count, done.size)
            resolver.finish()
        } catch (e: Throwable) {
            try { resolver.finish(failed = true) } catch (x: IOException) { e.addSuppressed(x) }
            if (count > 0) ctx.note("$count dosya tamamlanmıştı, yerinde bırakıldı")
            throw e
        }
        if (resolver.unsafeSkipped > 0) ctx.note("${resolver.unsafeSkipped} güvensiz yol (../) atlandı")
        if (resolver.skipped > 0) ctx.note("${resolver.skipped} dosya atlandı")
        if (opts.deleteArchive && opts.entries == null) {
            // Arşivde olup diske çıkmayan bir şey varsa arşiv o verinin tek kopyasıdır.
            if (resolver.unsafeSkipped > 0 || resolver.skipped > 0 || resolver.linksSkipped > 0 || count == 0) {
                ctx.note("Her şey çıkarılmadığı için arşiv silinmedi")
            } else {
                for (f in volumes) deleteQuietly(f)
            }
        }
        count
    }

    suspend fun extractEntryToCache(context: Context, archivePath: String, entryPath: String, password: String?, charset: String?): File =
        withContext(Dispatchers.IO) {
            checkExists(archivePath)
            val a = File(archivePath)
            val key = md5Hex("${a.absolutePath}|${a.length()}|${a.lastModified()}|${normEntryPath(entryPath)}")
            val dir = File(File(context.cacheDir, "archive_view"), key)
            val out = File(dir, SafePath.sanitizeName(nameOf(normEntryPath(entryPath)).ifEmpty { "dosya" }))
            // Önbellekteki dosya düzenlenmiş ama arşive kaydedilmemiş olabilir: arşivdekiymiş gibi gösterme.
            val stamp = File(dir, ".damga")
            fun mark() = "${out.length()}|${out.lastModified()}"
            if (out.isFile) {
                if (runCatching { stamp.readText() }.getOrNull() == mark()) return@withContext out
                out.delete()
            }
            if (!dir.isDirectory && !dir.mkdirs()) throw IOException("Önbellek klasörü oluşturulamadı")
            val ctx = SilentContext(coroutineContext[Job])
            val n = extractCore(archivePath, charset, password?.takeIf { it.isNotEmpty() }, SingleResolver(entryPath, out), ctx, HashSet())
            if (n == 0 || !out.isFile) throw FileNotFoundException("Girdi bulunamadı: $entryPath")
            runCatching { stamp.writeText(mark()) }
            out
        }

    suspend fun test(archivePath: String, password: String?, ctx: TaskContext): TestResult = withContext(Dispatchers.IO) {
        checkExists(archivePath)
        passwordLoop(archivePath, password, ctx) { pw ->
            val first = Volumes.firstVolume(archivePath)
            when (val r = route(archivePath, null)) {
                is Route.Tar -> TarBackend.test(first, r.kind, ctx)
                is Route.Zip4j -> ZipBackend.test(first, pw, null, ctx)
                is Route.Seven -> try {
                    SevenZipBackend.test(archivePath, pw, ctx, baseName(first))
                } catch (e: WrongPasswordException) {
                    if (!needsZip4jPassword(first, pw)) throw e
                    ZipBackend.test(first, pw, null, ctx)
                }
            }
        }
    }

    // ------------------------------------------------------------------ oluşturma

    suspend fun create(sources: List<String>, outPath: String, opts: CompressOptions, ctx: TaskContext): String = withContext(Dispatchers.IO) {
        if (sources.isEmpty()) throw IOException("Sıkıştırılacak öğe yok")
        val outFile = File(outPath).absoluteFile
        val dir = outFile.parentFile ?: throw IOException("Geçersiz hedef")
        if (!dir.isDirectory && !dir.mkdirs()) throw IOException("Hedef klasör oluşturulamadı")
        val ext = opts.type.ext
        val each = (opts.separateArchives || !opts.type.multiFile) && sources.size > 1
        val results = ArrayList<String>()
        if (each) {
            for (s in sources) {
                ctx.ensureActive()
                val sf = File(s)
                val stem = if (!opts.type.multiFile || sf.isDirectory) sf.name else sf.nameWithoutExtension.ifEmpty { sf.name }
                results.add(createOne(listOf(s), freeArchiveName(dir, stem, ext, opts), opts, ctx))
            }
        } else {
            results.add(createOne(sources, resolveOutput(outFile, opts, ctx), opts, ctx))
        }
        results.first()
    }

    /** Bu adla yazılacak arşivin yerini alacağı dosyalar: aynı adlı arşiv ve onun parçaları. */
    private fun outputClash(out: File, opts: CompressOptions): List<File> {
        val split7z = opts.type == ArchiveType.SEVEN_Z && opts.volumeSize > 0
        val rx = when {
            split7z -> Regex(Regex.escape(out.name) + """\.\d{3,}""", RegexOption.IGNORE_CASE)
            // Yanında eski bir x.z01 duran x.zip bölünmüş sanılıp açılamazdı.
            opts.type == ArchiveType.ZIP -> Regex(Regex.escape(out.nameWithoutExtension) + """\.z\d{2,3}""", RegexOption.IGNORE_CASE)
            else -> null
        }
        val parts = if (rx == null) emptyList() else out.parentFile?.listFiles { f -> rx.matches(f.name) }?.sortedBy { it.name }.orEmpty()
        return (if (!split7z && Trees.present(out)) listOf(out) else emptyList()) + parts
    }

    private fun freeArchiveName(dir: File, stem: String, ext: String, opts: CompressOptions): File =
        File(dir, Names.unique(stem, true) { outputClash(File(dir, "$it.$ext"), opts).isNotEmpty() } + "." + ext)

    private suspend fun resolveOutput(out: File, opts: CompressOptions, ctx: TaskContext): File {
        val clash = outputClash(out, opts)
        if (clash.isEmpty()) return out
        return when (ctx.askConflict(clash.first().name, clash.first().isDirectory).action) {
            ConflictAction.OVERWRITE ->
                if (clash.any { it.isDirectory }) throw IOException("“${out.name}” adında bir klasör var; başka bir ad seç") else out
            ConflictAction.RENAME -> {
                val ext = opts.type.ext
                freeArchiveName(out.parentFile ?: throw IOException("Geçersiz hedef"), out.name.removeSuffix(".$ext"), ext, opts)
            }
            else -> throw cancelled()
        }
    }

    /**
     * Arşivi önce gizli bir geçici klasörde oluşturur; tamamlanıp doğrulanmadan hedefte hiçbir şey
     * değişmez. İptal ya da hatada yalnızca geçici klasör silinir, aynı adlı eski arşive dokunulmaz.
     */
    private suspend fun createOne(sources: List<String>, out: File, opts: CompressOptions, ctx: TaskContext): String {
        val dir = out.parentFile ?: throw IOException("Geçersiz hedef")
        val single = !opts.type.multiFile
        val replaced = outputClash(out, opts)
        val list = collectSources(sources, ctx = ctx)
        // Var olan arşivin üzerine yazılıyorsa eskisi yeni arşivin içine girmesin.
        val replacedPaths = replaced.map { it.absolutePath }.toHashSet()
        val items = list.items.filter { it.file.absolutePath !in replacedPaths }
        if (items.isEmpty()) throw IOException("Sıkıştırılacak öğe yok")
        if (opts.level <= 0) Space.require(dir, items.sumOf { it.size })

        val stage = TempFiles.createDir(dir)
        try {
            val staged = File(stage, out.name).path
            val made = when {
                single -> TarBackend.compressSingle(File(sources.first()), staged, TarBackend.compOf(opts.type), opts.level, ctx)
                opts.type == ArchiveType.SEVEN_Z -> SevenZipBackend.create7z(items, staged, opts, ctx)
                opts.type == ArchiveType.ZIP -> ZipBackend.create(items, staged, opts, ctx)
                else -> TarBackend.createTar(items, staged, TarBackend.compOf(opts.type), opts.level, ctx)
            }
            verifyCreated(made, items, single, opts, full = opts.deleteSource, ctx = ctx)
            ctx.ensureActive()

            val outputs = stage.listFiles()?.sortedBy { it.name }.orEmpty()
            if (outputs.isEmpty()) throw IOException("Arşiv oluşturulamadı")
            for (f in outputs) CopyEngine.moveOver(f, File(dir, f.name))
            // Üzerine yazılan eski bölünmüş arşivin artık karşılığı olmayan parçaları
            val names = outputs.map { it.name }.toHashSet()
            for (f in replaced) if (f.name !in names) deleteQuietly(f)
        } finally {
            TempFiles.release(stage)
        }
        if (list.unreadable > 0) ctx.note("${list.unreadable} klasör okunamadı, arşive girmedi")
        if (list.links > 0) ctx.note("${list.links} bağlantı (link) arşive girmedi")
        if (opts.deleteSource) deleteSources(items, ctx)
        return File(dir, if (opts.volumeSize > 0 && opts.type == ArchiveType.SEVEN_Z) out.name + ".001" else out.name).path
    }

    /**
     * Oluşan arşiv kaynakların tamamını içeriyor mu? [full] ise (kaynak silinecekse) her dosya
     * baştan sona açılıp denetlenir; değilse içindekiler listesi ve boyutlar karşılaştırılır.
     */
    private suspend fun verifyCreated(
        path: String, items: List<SourceItem>, single: Boolean, opts: CompressOptions, full: Boolean, ctx: TaskContext,
    ) {
        fun fail(why: String): Nothing = throw IOException("Arşiv doğrulanamadı ($why); kaynaklar olduğu gibi duruyor")
        ctx.progress(0, 0, "Doğrulanıyor…")
        val pw = opts.password?.takeIf { it.isNotEmpty() }
        if (single) {
            if (full && !TarBackend.sameContent(File(path), TarBackend.compOf(opts.type), items.first().file, ctx)) fail("içerik farklı")
            return
        }
        val kind = TarBackend.Kind(true, if (opts.type == ArchiveType.SEVEN_Z || opts.type == ArchiveType.ZIP) Comp.NONE else TarBackend.compOf(opts.type), 0)
        val info = when (opts.type) {
            ArchiveType.SEVEN_Z -> SevenZipBackend.open(path, pw, baseName(path))
            ArchiveType.ZIP -> ZipBackend.open(path, null)
            else -> TarBackend.open(path, kind)
        }
        if (opts.type == ArchiveType.SEVEN_Z && pw != null && opts.encryptNames) {
            val open = try { SevenZipBackend.openRaw(path, null).close(); true } catch (_: PasswordRequiredException) { false }
            if (open) fail("dosya adları şifrelenemedi")
        }
        val inside = HashMap<String, Long>()
        for (e in info.entries) if (!e.isDir) inside[e.path] = e.size
        for (i in items) {
            if (i.isDir) continue
            val size = inside[normEntryPath(i.entryPath)] ?: fail("“${i.file.name}” eksik")
            if (size != i.size) fail("“${i.file.name}” bu sırada değişti")
        }
        if (!full) return
        val t = when (opts.type) {
            ArchiveType.SEVEN_Z -> SevenZipBackend.test(path, pw, ctx, baseName(path))
            ArchiveType.ZIP -> ZipBackend.test(path, pw, null, ctx)
            else -> TarBackend.test(path, kind, ctx)
        }
        if (!t.ok) fail(t.errors.firstOrNull() ?: "test başarısız")
    }

    /**
     * Yalnızca arşive gerçekten giren dosyaları siler: bu sırada değişen dosyaya ve arşive girmeyen
     * (sonradan eklenen, okunamayan) hiçbir şeye dokunmaz; boş kalan klasörleri kaldırır.
     */
    private fun deleteSources(items: List<SourceItem>, ctx: TaskContext) {
        var kept = 0
        for (i in items) {
            if (i.isDir) continue
            val same = i.file.length() == i.size && i.file.lastModified() == i.modified
            if (!same || !i.file.delete()) kept++
        }
        for (i in items.asReversed()) if (i.isDir) i.file.delete()
        if (kept > 0) ctx.note("$kept kaynak silinmedi (değişmiş ya da silinemiyor)")
    }

    // ------------------------------------------------------------------ düzenleme

    private sealed class EditRoute {
        object Seven : EditRoute()
        data class Tar(val kind: TarBackend.Kind) : EditRoute()
    }

    private val editLocks = ConcurrentHashMap<String, Mutex>()

    /** Aynı arşive aynı anda iki düzenleme biri ötekinin sonucunu ezmesin: sıraya girerler. */
    private suspend fun <T> editing(path: String, block: suspend () -> T): T =
        editLocks.getOrPut(File(path).absolutePath) { Mutex() }.withLock { block() }

    private suspend fun updateAny(path: String, pw: String?, ctx: TaskContext, plan: suspend (List<ArchiveEntry>) -> List<SevenZipBackend.Upd>?) =
        if (path.endsWith(".zip", true)) ZipBackend.edit(path, pw, ctx, plan) else SevenZipBackend.update(path, pw, ctx, plan)

    private fun editRoute(path: String): EditRoute {
        checkExists(path)
        if (!isEditable(path)) throw UnsupportedArchiveException("Bu arşiv düzenlenemez")
        val name = File(path).name.lowercase()
        if (name.endsWith(".7z") || name.endsWith(".zip")) return EditRoute.Seven
        val k = TarBackend.kindOf(File(path).name) ?: throw UnsupportedArchiveException("Bu arşiv düzenlenemez")
        return EditRoute.Tar(k)
    }

    /** Ekleme çakışmalarını çözer: sonuç (eklenecek öğe, arşiv içi yol) ve üzerine yazılacak eski yollar. */
    private suspend fun planAdditions(
        items: List<SourceItem>, existingFiles: Set<String>, existingDirs: Set<String>, ctx: TaskContext,
    ): Pair<List<Pair<SourceItem, String>>, Set<String>> {
        val adds = ArrayList<Pair<SourceItem, String>>()
        val overwritten = HashSet<String>()
        val taken = HashSet<String>(existingFiles)
        var applyAll: ConflictAction? = null
        // Yeniden adlandırılan klasörlerin altını izlemek için önek eşlemesi
        for (s in items) {
            ctx.ensureActive()
            val p = s.entryPath
            if (s.isDir) {
                if (p !in existingDirs && p !in existingFiles) adds.add(s to p)
                continue
            }
            if (p !in taken) {
                taken.add(p)
                adds.add(s to p)
                continue
            }
            val action = applyAll ?: ctx.askConflict(s.file.name, false).let { d ->
                if (d.applyToAll) applyAll = d.action
                d.action
            }
            when (action) {
                ConflictAction.OVERWRITE -> {
                    overwritten.add(p)
                    adds.add(s to p)
                }
                ConflictAction.SKIP, ConflictAction.NEWER -> {}
                ConflictAction.RENAME -> {
                    val np = uniqueEntryPath(p) { it in taken || it in existingDirs }
                    taken.add(np)
                    adds.add(s to np)
                }
                ConflictAction.CANCEL -> throw cancelled()
            }
        }
        return adds to overwritten
    }

    private fun dirSet(raw: List<ArchiveEntry>): Set<String> =
        synthesizeDirs(raw).filter { it.isDir }.map { it.path }.toHashSet()

    suspend fun addFiles(archivePath: String, sources: List<String>, destDirInArchive: String, password: String?, ctx: TaskContext): Unit =
        withContext(Dispatchers.IO) {
            editing(archivePath) {
                val route = editRoute(archivePath)
                val list = collectSources(sources, destDirInArchive, ctx)
                val items = list.items.filter { it.file.absolutePath != File(archivePath).absolutePath }
                if (items.isEmpty()) return@editing
                if (list.unreadable > 0) ctx.note("${list.unreadable} klasör okunamadı, arşive girmedi")
                if (list.links > 0) ctx.note("${list.links} bağlantı (link) arşive girmedi")
                when (route) {
                    is EditRoute.Seven -> passwordLoop(archivePath, password, ctx) { pw ->
                        updateAny(archivePath, pw, ctx) { raw ->
                            val files = raw.filter { !it.isDir }.map { it.path }.toHashSet()
                            val (adds, overwritten) = planAdditions(items, files, dirSet(raw), ctx)
                            if (adds.isEmpty()) return@updateAny null
                            val plan = ArrayList<SevenZipBackend.Upd>()
                            for (e in raw) if (e.isDir || e.path !in overwritten) plan.add(SevenZipBackend.Upd.Keep(e.index))
                            for ((s, p) in adds) {
                                plan.add(
                                    if (s.isDir) SevenZipBackend.Upd.NewDir(p, s.modified)
                                    else SevenZipBackend.Upd.NewFile(p, s.file)
                                )
                            }
                            plan
                        }
                    }
                    is EditRoute.Tar -> {
                        val raw = TarBackend.listRaw(archivePath, route.kind, ctx)
                        val files = raw.filter { !it.isDir }.map { it.path }.toHashSet()
                        val (adds, overwritten) = planAdditions(items, files, dirSet(raw), ctx)
                        if (adds.isEmpty()) return@editing
                        TarBackend.rewrite(
                            archivePath, route.kind,
                            TarBackend.EditPlan(delete = { it in overwritten }, additions = adds), ctx,
                        )
                    }
                }
            }
        }

    /**
     * Arşivdeki [entryPath] dosyasının içeriğini [source] ile değiştirir (arşivin içinden açılıp düzenlenen
     * dosyayı geri kaydetmek için). Yeri, adı ve ötekiler aynı kalır.
     */
    suspend fun replaceEntry(archivePath: String, entryPath: String, source: File, password: String?, ctx: TaskContext): Unit =
        withContext(Dispatchers.IO) {
            editing(archivePath) {
                val target = normEntryPath(entryPath)
                if (!source.isFile) throw FileNotFoundException("Düzenlenen dosya bulunamadı")
                when (val route = editRoute(archivePath)) {
                    is EditRoute.Seven -> passwordLoop(archivePath, password, ctx) { pw ->
                        updateAny(archivePath, pw, ctx) { raw ->
                            if (raw.none { !it.isDir && it.path == target }) throw FileNotFoundException("“${nameOf(target)}” artık arşivde yok")
                            raw.filter { it.isDir || it.path != target }.map<ArchiveEntry, SevenZipBackend.Upd> { SevenZipBackend.Upd.Keep(it.index) } +
                                SevenZipBackend.Upd.NewFile(target, source)
                        }
                    }
                    is EditRoute.Tar -> {
                        val raw = TarBackend.listRaw(archivePath, route.kind, ctx)
                        if (raw.none { !it.isDir && it.path == target }) throw FileNotFoundException("“${nameOf(target)}” artık arşivde yok")
                        val item = SourceItem(source, target, false, source.length(), source.lastModified())
                        TarBackend.rewrite(archivePath, route.kind, TarBackend.EditPlan(delete = { it == target }, additions = listOf(item to target)), ctx)
                    }
                }
            }
        }

    suspend fun deleteEntries(archivePath: String, entryPaths: List<String>, password: String?, ctx: TaskContext): Unit =
        withContext(Dispatchers.IO) {
            editing(archivePath) {
                if (entryPaths.isEmpty()) return@editing
                val paths = entryPaths.map { normEntryPath(it) }.filter { it.isNotEmpty() }
                if (paths.isEmpty()) return@editing
                val sel = EntrySelection(paths)
                when (val route = editRoute(archivePath)) {
                    is EditRoute.Seven -> passwordLoop(archivePath, password, ctx) { pw ->
                        updateAny(archivePath, pw, ctx) { raw ->
                            val keep = raw.filter { it.path !in sel }
                            if (keep.size == raw.size) null else keep.map { SevenZipBackend.Upd.Keep(it.index) }
                        }
                    }
                    is EditRoute.Tar -> TarBackend.rewrite(archivePath, route.kind, TarBackend.EditPlan(delete = { it in sel }), ctx)
                }
            }
        }

    suspend fun renameEntry(archivePath: String, entryPath: String, newName: String, password: String?, ctx: TaskContext): Unit =
        withContext(Dispatchers.IO) {
            editing(archivePath) {
                val old = normEntryPath(entryPath)
                val clean = newName.trim()
                if (old.isEmpty() || clean.isEmpty() || clean.contains('/') || clean.contains('\\') || clean == "." || clean == "..") {
                    throw IOException("Geçersiz ad")
                }
                val parent = parentOf(old)
                val newPath = if (parent.isEmpty()) clean else "$parent/$clean"
                if (newPath == old) return@editing
                val mapPath: (String) -> String? = { p ->
                    when {
                        p == old -> newPath
                        p.startsWith("$old/") -> newPath + p.substring(old.length)
                        else -> null
                    }
                }
                fun checkClash(paths: Collection<String>) {
                    if (paths.any { it == newPath || it.startsWith("$newPath/") }) throw IOException("Bu adda bir öğe zaten var")
                }
                when (val route = editRoute(archivePath)) {
                    is EditRoute.Seven -> passwordLoop(archivePath, password, ctx) { pw ->
                        updateAny(archivePath, pw, ctx) { raw ->
                            checkClash(synthesizeDirs(raw).map { it.path })
                            if (raw.none { mapPath(it.path) != null }) return@updateAny null
                            raw.map { e ->
                                val np = mapPath(e.path)
                                if (np != null) SevenZipBackend.Upd.Rename(e.index, np) else SevenZipBackend.Upd.Keep(e.index)
                            }
                        }
                    }
                    is EditRoute.Tar -> {
                        val raw = TarBackend.listRaw(archivePath, route.kind, ctx)
                        checkClash(synthesizeDirs(raw).map { it.path })
                        TarBackend.rewrite(archivePath, route.kind, TarBackend.EditPlan(rename = mapPath), ctx)
                    }
                }
            }
        }

    suspend fun createFolder(archivePath: String, dirPathInArchive: String, password: String?, ctx: TaskContext): Unit =
        withContext(Dispatchers.IO) {
            editing(archivePath) {
                val p = normEntryPath(dirPathInArchive)
                if (p.isEmpty() || p.split('/').any { it == ".." || it == "." }) throw IOException("Geçersiz klasör adı")
                when (val route = editRoute(archivePath)) {
                    is EditRoute.Seven -> passwordLoop(archivePath, password, ctx) { pw ->
                        updateAny(archivePath, pw, ctx) { raw ->
                            val all = synthesizeDirs(raw).map { it.path }.toHashSet()
                            if (p in all) null
                            else raw.map<ArchiveEntry, SevenZipBackend.Upd> { SevenZipBackend.Upd.Keep(it.index) } +
                                SevenZipBackend.Upd.NewDir(p, System.currentTimeMillis())
                        }
                    }
                    is EditRoute.Tar -> {
                        val raw = TarBackend.listRaw(archivePath, route.kind, ctx)
                        if (synthesizeDirs(raw).any { it.path == p }) return@editing
                        TarBackend.rewrite(archivePath, route.kind, TarBackend.EditPlan(newDirs = listOf(p)), ctx)
                    }
                }
            }
        }

    // ------------------------------------------------------------------ yardımcı

    private fun md5Hex(s: String): String {
        val d = MessageDigest.getInstance("MD5").digest(s.toByteArray(Charsets.UTF_8))
        val sb = StringBuilder(d.size * 2)
        for (b in d) sb.append(String.format("%02x", b.toInt() and 0xFF))
        return sb.toString()
    }
}

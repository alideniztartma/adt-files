package com.alideniz.adtfiles.archive

import android.content.Context
import android.util.Log
import com.alideniz.adtfiles.ops.ConflictAction
import com.alideniz.adtfiles.ops.TaskContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import net.sf.sevenzipjbinding.SevenZip
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.security.MessageDigest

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
            is Route.Seven -> SevenZipBackend.extract(path, password, resolver, ctx, done, baseName(first))
        }
    }

    /** Şifre döngüsü: PasswordRequired / WrongPassword → ctx.askPassword (null → iptal). */
    private suspend fun <T> passwordLoop(path: String, initial: String?, ctx: TaskContext, block: suspend (String?) -> T): T {
        var pw = initial?.takeIf { it.isNotEmpty() }
        val name = File(Volumes.firstVolume(path)).name
        while (true) {
            ctx.ensureActive()
            try {
                return block(pw)
            } catch (e: PasswordRequiredException) {
                val wrong = pw != null
                pw = ctx.askPassword(name, wrong)?.takeIf { it.isNotEmpty() } ?: throw cancelled()
            } catch (e: WrongPasswordException) {
                pw = ctx.askPassword(name, true)?.takeIf { it.isNotEmpty() } ?: throw cancelled()
            }
        }
    }

    suspend fun extract(archivePath: String, opts: ExtractOptions, ctx: TaskContext): Int = withContext(Dispatchers.IO) {
        checkExists(archivePath)
        val dest = File(opts.destDir)
        if (!dest.isDirectory && !dest.mkdirs()) throw IOException("Hedef klasör oluşturulamadı: ${dest.path}")
        val resolver = DestResolver(dest, opts.overwrite, opts.stripPrefix, opts.entries, ctx)
        val done = HashSet<String>()
        var count = 0
        passwordLoop(archivePath, opts.password, ctx) { pw ->
            count += extractCore(archivePath, opts.charset, pw, resolver, ctx, done)
        }
        if (resolver.unsafeSkipped > 0) ctx.note("${resolver.unsafeSkipped} güvensiz yol (../) atlandı")
        if (opts.deleteArchive) {
            for (f in Volumes.allVolumeFiles(archivePath)) deleteQuietly(f)
        }
        count
    }

    suspend fun extractEntryToCache(context: Context, archivePath: String, entryPath: String, password: String?, charset: String?): File =
        withContext(Dispatchers.IO) {
            checkExists(archivePath)
            val a = File(archivePath)
            val key = md5Hex("${a.absolutePath}|${a.length()}|${a.lastModified()}|${normEntryPath(entryPath)}")
            val dir = File(File(context.cacheDir, "archive_view"), key)
            val out = File(dir, sanitizeName(nameOf(normEntryPath(entryPath)).ifEmpty { "dosya" }))
            if (out.isFile) return@withContext out
            if (!dir.isDirectory && !dir.mkdirs()) throw IOException("Önbellek klasörü oluşturulamadı")
            val ctx = SilentContext(coroutineContext[Job])
            val n = extractCore(archivePath, charset, password?.takeIf { it.isNotEmpty() }, SingleResolver(entryPath, out), ctx, HashSet())
            if (n == 0 || !out.isFile) throw FileNotFoundException("Girdi bulunamadı: $entryPath")
            out
        }

    suspend fun test(archivePath: String, password: String?, ctx: TaskContext): TestResult = withContext(Dispatchers.IO) {
        checkExists(archivePath)
        passwordLoop(archivePath, password, ctx) { pw ->
            val first = Volumes.firstVolume(archivePath)
            when (val r = route(archivePath, null)) {
                is Route.Tar -> TarBackend.test(first, r.kind, ctx)
                is Route.Zip4j -> ZipBackend.test(first, pw, null, ctx)
                is Route.Seven -> SevenZipBackend.test(archivePath, pw, ctx, baseName(first))
            }
        }
    }

    // ------------------------------------------------------------------ oluşturma

    suspend fun create(sources: List<String>, outPath: String, opts: CompressOptions, ctx: TaskContext): String = withContext(Dispatchers.IO) {
        if (sources.isEmpty()) throw IOException("Sıkıştırılacak öğe yok")
        val outFile = File(outPath)
        val dir = outFile.parentFile ?: throw IOException("Geçersiz hedef")
        if (!dir.isDirectory && !dir.mkdirs()) throw IOException("Hedef klasör oluşturulamadı")
        val ext = opts.type.ext
        val results = ArrayList<String>()
        if ((opts.separateArchives || !opts.type.multiFile) && sources.size > 1) {
            for (s in sources) {
                ctx.ensureActive()
                val sf = File(s)
                val stem = if (!opts.type.multiFile || sf.isDirectory) sf.name else sf.nameWithoutExtension.ifEmpty { sf.name }
                val target = uniqueFile(dir, "$stem.$ext")
                results.add(createOne(listOf(s), target.path, opts, ctx))
            }
        } else {
            results.add(createOne(sources, outPath, opts, ctx))
        }
        if (opts.deleteSource) {
            for (s in sources) deleteQuietly(File(s))
        }
        results.first()
    }

    private fun createOne(sources: List<String>, outPath: String, opts: CompressOptions, ctx: TaskContext): String {
        val created = ArrayList<File>()
        val outFile = File(outPath)
        try {
            if (!opts.type.multiFile) {
                return TarBackend.compressSingle(File(sources.first()), outPath, TarBackend.compOf(opts.type), opts.level, ctx, created)
            }
            val outAbs = outFile.absolutePath
            val items = collectSources(sources).filter {
                val p = it.file.absolutePath
                p != outAbs && !(p.startsWith("$outAbs.") && Volumes.isNumberedPart(it.file.name))
            }
            if (items.isEmpty()) throw IOException("Sıkıştırılacak öğe yok")
            return when (opts.type) {
                ArchiveType.SEVEN_Z -> SevenZipBackend.create7z(items, outPath, opts, ctx, created)
                ArchiveType.ZIP -> ZipBackend.create(items, outPath, opts, ctx, created)
                else -> TarBackend.createTar(items, outPath, TarBackend.compOf(opts.type), opts.level, ctx, created)
            }
        } catch (t: Throwable) {
            for (f in created) deleteQuietly(f)
            throw t
        }
    }

    // ------------------------------------------------------------------ düzenleme

    private sealed class EditRoute {
        object Seven : EditRoute()
        data class Tar(val kind: TarBackend.Kind) : EditRoute()
    }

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
                ConflictAction.SKIP -> {}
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
            val route = editRoute(archivePath)
            val items = collectSources(sources, destDirInArchive).filter { it.file.absolutePath != File(archivePath).absolutePath }
            if (items.isEmpty()) return@withContext
            when (route) {
                is EditRoute.Seven -> passwordLoop(archivePath, password, ctx) { pw ->
                    SevenZipBackend.update(archivePath, pw, ctx) { raw ->
                        val files = raw.filter { !it.isDir }.map { it.path }.toHashSet()
                        val (adds, overwritten) = planAdditions(items, files, dirSet(raw), ctx)
                        if (adds.isEmpty()) return@update null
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
                    if (adds.isEmpty()) return@withContext
                    TarBackend.rewrite(
                        archivePath, route.kind,
                        TarBackend.EditPlan(delete = { it in overwritten }, additions = adds), ctx,
                    )
                }
            }
        }

    suspend fun deleteEntries(archivePath: String, entryPaths: List<String>, password: String?, ctx: TaskContext): Unit =
        withContext(Dispatchers.IO) {
            if (entryPaths.isEmpty()) return@withContext
            val sel = entryPaths.map { normEntryPath(it) }.filter { it.isNotEmpty() }
            if (sel.isEmpty()) return@withContext
            when (val route = editRoute(archivePath)) {
                is EditRoute.Seven -> passwordLoop(archivePath, password, ctx) { pw ->
                    SevenZipBackend.update(archivePath, pw, ctx) { raw ->
                        val keep = raw.filter { !isSelected(it.path, sel) }
                        if (keep.size == raw.size) null else keep.map { SevenZipBackend.Upd.Keep(it.index) }
                    }
                }
                is EditRoute.Tar -> TarBackend.rewrite(archivePath, route.kind, TarBackend.EditPlan(delete = { isSelected(it, sel) }), ctx)
            }
        }

    suspend fun renameEntry(archivePath: String, entryPath: String, newName: String, password: String?, ctx: TaskContext): Unit =
        withContext(Dispatchers.IO) {
            val old = normEntryPath(entryPath)
            val clean = newName.trim()
            if (old.isEmpty() || clean.isEmpty() || clean.contains('/') || clean.contains('\\') || clean == "." || clean == "..") {
                throw IOException("Geçersiz ad")
            }
            val parent = parentOf(old)
            val newPath = if (parent.isEmpty()) clean else "$parent/$clean"
            if (newPath == old) return@withContext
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
                    SevenZipBackend.update(archivePath, pw, ctx) { raw ->
                        checkClash(synthesizeDirs(raw).map { it.path })
                        var any = false
                        val plan = raw.map { e ->
                            val np = mapPath(e.path)
                            if (np != null) {
                                any = true
                                SevenZipBackend.Upd.Rename(e.index, np)
                            } else SevenZipBackend.Upd.Keep(e.index)
                        }
                        if (any) plan else null
                    }
                }
                is EditRoute.Tar -> {
                    val raw = TarBackend.listRaw(archivePath, route.kind, ctx)
                    checkClash(synthesizeDirs(raw).map { it.path })
                    TarBackend.rewrite(archivePath, route.kind, TarBackend.EditPlan(rename = mapPath), ctx)
                }
            }
        }

    suspend fun createFolder(archivePath: String, dirPathInArchive: String, password: String?, ctx: TaskContext): Unit =
        withContext(Dispatchers.IO) {
            val p = normEntryPath(dirPathInArchive)
            if (p.isEmpty() || p.split('/').any { it == ".." || it == "." }) throw IOException("Geçersiz klasör adı")
            when (val route = editRoute(archivePath)) {
                is EditRoute.Seven -> passwordLoop(archivePath, password, ctx) { pw ->
                    SevenZipBackend.update(archivePath, pw, ctx) { raw ->
                        val all = synthesizeDirs(raw).map { it.path }.toHashSet()
                        if (p in all) null
                        else raw.map<ArchiveEntry, SevenZipBackend.Upd> { SevenZipBackend.Upd.Keep(it.index) } +
                            SevenZipBackend.Upd.NewDir(p, System.currentTimeMillis())
                    }
                }
                is EditRoute.Tar -> {
                    val raw = TarBackend.listRaw(archivePath, route.kind, ctx)
                    if (synthesizeDirs(raw).any { it.path == p }) return@withContext
                    TarBackend.rewrite(archivePath, route.kind, TarBackend.EditPlan(newDirs = listOf(p)), ctx)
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

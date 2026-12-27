package com.alideniz.adtfiles.archive

import com.alideniz.adtfiles.core.Names
import com.alideniz.adtfiles.core.SafePath
import com.alideniz.adtfiles.core.Space
import com.alideniz.adtfiles.core.SpaceGuard
import com.alideniz.adtfiles.core.TempFiles
import com.alideniz.adtfiles.core.Trees
import com.alideniz.adtfiles.core.formatBytes
import com.alideniz.adtfiles.ops.ConflictAction
import com.alideniz.adtfiles.ops.ConflictDecision
import com.alideniz.adtfiles.ops.CopyEngine
import com.alideniz.adtfiles.ops.OverwriteMode
import com.alideniz.adtfiles.ops.TaskContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.Locale

/*
 * Arşiv motorunun ortak yardımcıları (yalnızca archive paketi içinde kullanılır).
 */

internal const val BUF_SIZE = 64 * 1024

/** Arşiv içi yolu normalleştirir (bkz. [SafePath.normalize]). */
internal fun normEntryPath(raw: String?): String = SafePath.normalize(raw)

internal fun nameOf(path: String): String = path.substringAfterLast('/')

internal fun parentOf(path: String): String = if (path.contains('/')) path.substringBeforeLast('/') else ""

/** Ara klasörleri sentezler, tekrarları ayıklar, klasörleri öne alarak sıralar. */
internal fun synthesizeDirs(raw: List<ArchiveEntry>): List<ArchiveEntry> {
    val result = LinkedHashMap<String, ArchiveEntry>()
    val dirs = HashMap<String, ArchiveEntry>()
    for (e in raw) {
        if (e.path.isEmpty()) continue
        if (e.isDir) {
            val old = dirs[e.path]
            if (old == null || old.index < 0) dirs[e.path] = e
        } else {
            // Aynı yolda birden çok dosya olabilir (zip/tar); sonuncusu kazanır
            result[e.path] = e
        }
    }
    val all = ArrayList<String>(result.keys)
    all.addAll(dirs.keys)
    for (p in all) {
        var parent = parentOf(p)
        while (parent.isNotEmpty()) {
            if (!dirs.containsKey(parent)) {
                dirs[parent] = ArchiveEntry(
                    path = parent, name = nameOf(parent), isDir = true, size = 0, packedSize = 0,
                    modified = 0, encrypted = false, index = -1,
                )
            }
            parent = parentOf(parent)
        }
    }
    // Bir yol hem dosya hem klasörse klasör kalsın
    for (d in dirs.keys) result.remove(d)
    val out = ArrayList<ArchiveEntry>(dirs.size + result.size)
    out.addAll(dirs.values.sortedBy { it.path })
    out.addAll(result.values.sortedBy { it.path })
    return out
}

/** Seçili girdiler: null ise hepsi; aksi halde tam eşleşme ya da seçili bir klasörün altı. */
internal class EntrySelection(paths: List<String>?) {
    private val set: Set<String>? = paths?.map { normEntryPath(it) }?.toHashSet()

    /** [path] normalleştirilmiş olmalı. Seçim ne kadar büyük olursa olsun yol derinliği kadar iş yapar. */
    operator fun contains(path: String): Boolean {
        val s = set ?: return true
        if ("" in s) return true
        var p = path
        while (p.isNotEmpty()) {
            if (p in s) return true
            p = parentOf(p)
        }
        return false
    }
}

/** Dizinde ve [taken] içinde olmayan ad: "a (1).txt", "x (1).tar.gz", "b (1).7z.001"… */
internal fun uniqueFile(dir: File, name: String, taken: (File) -> Boolean = { false }): File {
    val part = Regex("^(.*)(\\.(?:7z|zip)\\.\\d{3})$", RegexOption.IGNORE_CASE).matchEntire(name)
    if (part == null) {
        return File(dir, Names.unique(name, false) { n -> File(dir, n).let { Trees.present(it) || taken(it) } })
    }
    val (stem, ext) = part.destructured
    return File(dir, Names.unique(stem, true) { n -> File(dir, n + ext).let { Trees.present(it) || taken(it) } } + ext)
}

/** Arşiv içi ad için benzersiz ad ("a (1).txt"). */
internal fun uniqueEntryPath(path: String, exists: (String) -> Boolean): String {
    if (!exists(path)) return path
    val parent = parentOf(path)
    val name = nameOf(path)
    val pre = if (parent.isEmpty()) "" else "$parent/"
    return pre + Names.unique(name, false) { exists(pre + it) }
}

internal fun deleteQuietly(f: File?) {
    if (f == null) return
    try { Trees.delete(f) } catch (_: Throwable) { }
}

internal fun closeQuietly(c: AutoCloseable?) {
    try {
        c?.close()
    } catch (_: Throwable) {
    }
}

internal fun cancelled(): CancellationException = CancellationException("İptal edildi")

/** Okunan baytları sayan akış (ilerleme için). */
internal class CountingInputStream(input: InputStream) : FilterInputStream(input) {
    @Volatile
    var count: Long = 0L
        private set

    override fun read(): Int {
        val r = super.read()
        if (r >= 0) count++
        return r
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        val r = super.read(b, off, len)
        if (r > 0) count += r
        return r
    }

    override fun skip(n: Long): Long {
        val r = super.skip(n)
        if (r > 0) count += r
        return r
    }
}

/** Akış kopyalama: iptali dinler, her blokta [onBytes] çağırır. */
internal fun copyStream(input: InputStream, output: OutputStream, ctx: TaskContext, onBytes: (Long) -> Unit) {
    val buf = ByteArray(BUF_SIZE)
    while (true) {
        ctx.ensureActive()
        val n = input.read(buf)
        if (n < 0) break
        if (n == 0) continue
        output.write(buf, 0, n)
        onBytes(n.toLong())
    }
}

/** Sıkıştırmaya giren tek öğe: diskteki dosya/klasör ve arşiv içi yolu. */
internal data class SourceItem(val file: File, val entryPath: String, val isDir: Boolean, val size: Long, val modified: Long)

/** [unreadable]: içeriği okunamayan klasörler; [links]: içine girilmeyen klasör bağları ve kopuk bağlar. */
internal class SourceList(val items: List<SourceItem>, val unreadable: Int, val links: Int)

/**
 * Kaynakları özyinelemeli toplar; arşivde kök = kaynağın adı ([prefix] altında). Farklı klasörlerden
 * aynı adla gelen iki kaynak "ad" ve "ad (1)" olur (aksi halde çıkarınca biri ötekini ezerdi).
 * Klasör bağlarının içine girilmez: hem döngü riski, hem de "kaynağı sil" başka bir klasörü silerdi.
 */
internal fun collectSources(sources: List<String>, prefix: String = "", ctx: TaskContext? = null): SourceList {
    val out = ArrayList<SourceItem>()
    val pre = normEntryPath(prefix).let { if (it.isEmpty()) "" else "$it/" }
    var unreadable = 0
    var links = 0
    fun walk(f: File, path: String) {
        ctx?.ensureActive()
        when {
            Trees.isRealDir(f) -> {
                out.add(SourceItem(f, path, true, 0, f.lastModified()))
                val children = f.listFiles()
                if (children == null) { unreadable++; return }
                children.sortBy { it.name }
                for (c in children) if (!TempFiles.isTemp(c.name)) walk(c, "$path/${c.name}")
            }
            f.isFile -> out.add(SourceItem(f, path, false, f.length(), f.lastModified()))
            else -> links++
        }
    }
    val roots = HashSet<String>()
    for (s in sources) {
        val f = File(s)
        if (!Trees.present(f)) throw IOException("Bulunamadı: ${f.name}")
        val name = Names.unique(f.name, Trees.isRealDir(f)) { it in roots }
        roots.add(name)
        walk(f, pre + name)
    }
    return SourceList(out, unreadable, links)
}

/**
 * Çıkarma hedeflerini belirler. Arka uçlar diske yalnızca bunun verdiği yollara, bunun
 * yardımcılarıyla yazar; böylece yol kaçışı, yer denetimi ve temizlik tek yerdedir.
 */
internal abstract class TargetResolver(base: File) {
    /** Hedef klasör (boş alan bunun üzerinden ölçülür). */
    val space = SpaceGuard(base)
    private val baseDir = base
    private val madeDirs = LinkedHashSet<File>()
    private val readyDirs = HashSet<File>()
    private var bombAsked = false
    /** Diske yazılmayan bağlantı (link) girdileri. */
    var linksSkipped = 0

    /** null → bu girdi çıkarılmayacak. */
    abstract suspend fun target(entryPath: String, isDir: Boolean): File?

    /** Zip bombası kuşkusunda kullanıcıya sor; vazgeçerse iptal. */
    protected abstract suspend fun confirmBomb(unpacked: Long, packed: Long)

    /** Çıkarma başlamadan: başlıklardaki boyuta göre yer ve bomba denetimi. */
    suspend fun begin(unpacked: Long, packed: Long) {
        Space.require(baseDir, unpacked, Space.RESERVE)
        checkBomb(unpacked, packed)
    }

    /** Boyutu önceden bilinmeyen akışlarda (gz, tar.*) çıkarma sürerken çağrılır. */
    suspend fun checkBomb(unpacked: Long, packed: Long) {
        if (bombAsked || !Space.looksLikeBomb(unpacked, packed)) return
        bombAsked = true
        confirmBomb(unpacked, packed)
    }

    /** Klasörü (ve eksik üstlerini) oluşturur; bizim oluşturduklarımızı hatırlar. */
    fun ensureDir(dir: File) {
        if (dir in readyDirs) return
        if (dir.isDirectory) { readyDirs.add(dir); return }
        val missing = ArrayList<File>()
        var d: File? = dir
        while (d != null && !d.exists()) {
            missing.add(d)
            d = d.parentFile
        }
        if (!dir.mkdirs() && !dir.isDirectory) throw IOException("Klasör oluşturulamadı: ${dir.name}")
        madeDirs.addAll(missing)
        readyDirs.add(dir)
    }

    /** İptal/hata sonrası: bu işin açtığı ve boş kalan klasörleri kaldır. */
    fun removeEmptyDirs() {
        for (d in madeDirs.sortedByDescending { it.path.length }) d.delete() // dolu klasörde başarısız olur
    }
}

internal class DestResolver(
    private val dest: File,
    private val overwrite: OverwriteMode,
    stripPrefix: String,
    entries: List<String>?,
    private val ctx: TaskContext,
    /** Üzerine yazılamayacak dosyalar: açılmakta olan arşivin kendisi ve ciltleri. */
    protectedFiles: List<File> = emptyList(),
) : TargetResolver(dest) {
    private val selection = EntrySelection(entries)
    private val prefix: String = normEntryPath(stripPrefix).let { if (it.isEmpty()) "" else "$it/" }
    private val safe = SafePath.Resolver(dest)
    private val cache = HashMap<String, File?>()
    private val claimed = HashSet<String>()
    private val locked = protectedFiles.map { key(it) }.toHashSet()
    private var applyAll: ConflictAction? = null
    var unsafeSkipped = 0
        private set
    /** Çakışmada atlanan ya da klasörle çakıştığı için yazılamayan dosyalar. */
    var skipped = 0
        private set

    /** Android depolaması harf duyarsızdır: "A.txt" ile "a.txt" aynı dosyaya yazardı. */
    private fun key(f: File) = f.absolutePath.lowercase(Locale.ROOT)

    override suspend fun confirmBomb(unpacked: Long, packed: Long) {
        val go = ctx.askConfirm(
            "Bu arşiv şüpheli",
            "${formatBytes(packed, true)} boyutunda ama açılınca ${formatBytes(unpacked, true)} ve üzeri yer kaplıyor. " +
                "Telefonu doldurmak için hazırlanmış olabilir. Kaynağına güvenmiyorsan vazgeç.",
            "Yine de aç",
        )
        if (!go) throw cancelled()
    }

    override suspend fun target(entryPath: String, isDir: Boolean): File? {
        val key = (if (isDir) "D:" else "F:") + entryPath
        if (cache.containsKey(key)) return cache[key]
        val r = compute(entryPath, isDir)
        cache[key] = r
        return r
    }

    private suspend fun compute(entryPath: String, isDir: Boolean): File? {
        val path = normEntryPath(entryPath)
        if (path.isEmpty() || path !in selection) return null
        var rel = path
        if (prefix.isNotEmpty()) {
            if (rel.startsWith(prefix)) rel = rel.substring(prefix.length)
            else if (rel == prefix.trimEnd('/')) return null
        }
        if (rel.isEmpty()) return null
        val f = SafePath.relative(rel)?.let { safe.resolve(it) }
        if (f == null) {
            if (!isDir) unsafeSkipped++
            return null
        }
        if (isDir) return f
        val taken = !claimed.add(key(f))
        val isLocked = key(f) in locked
        if (!taken && !isLocked && !Trees.present(f)) return f
        val action = applyAll ?: when (overwrite) {
            OverwriteMode.OVERWRITE -> ConflictAction.OVERWRITE
            OverwriteMode.SKIP -> ConflictAction.SKIP
            OverwriteMode.RENAME -> ConflictAction.RENAME
            OverwriteMode.ASK -> {
                val d: ConflictDecision = ctx.askConflict(f.name, f.isDirectory)
                if (d.applyToAll) applyAll = d.action
                d.action
            }
        }
        return when (action) {
            ConflictAction.OVERWRITE -> when {
                isLocked -> renamed(f)
                f.isDirectory -> { skipped++; null }
                else -> f
            }
            ConflictAction.SKIP -> { skipped++; null }
            ConflictAction.RENAME -> renamed(f)
            ConflictAction.CANCEL -> throw cancelled()
        }
    }

    private fun renamed(f: File): File =
        uniqueFile(f.parentFile ?: dest, f.name) { key(it) in claimed }.also { claimed.add(key(it)) }
}

/** Tek girdiyi sabit dosyaya çıkaran çözücü (önizleme önbelleği için). */
internal class SingleResolver(entryPath: String, private val out: File) : TargetResolver(out.parentFile ?: out) {
    private val want = normEntryPath(entryPath)
    override suspend fun target(entryPath: String, isDir: Boolean): File? =
        if (!isDir && normEntryPath(entryPath) == want) out else null
    override suspend fun confirmBomb(unpacked: Long, packed: Long): Unit =
        throw IOException("Bu dosya açılınca aşırı büyüyor; önizleme yerine çıkarmayı kullan")
}

/** Önizleme gibi arka plan işleri için sessiz bağlam. */
internal class SilentContext(private val cancelled: () -> Boolean) : TaskContext {
    constructor(job: Job?) : this({ job?.isCancelled == true })
    constructor(parent: TaskContext) : this({ parent.isCancelled })

    override fun progress(done: Long, total: Long, current: String) {}
    override val isCancelled: Boolean get() = cancelled()
    override suspend fun askConflict(name: String, isDir: Boolean): ConflictDecision =
        ConflictDecision(ConflictAction.OVERWRITE, true)
    override suspend fun askPassword(archiveName: String, wrongBefore: Boolean): String? = null
    override fun note(message: String) {}
}

/** Bir dosyanın çıkarılması bitince: geçici dosyayı tek adımda hedefin yerine koy, tarihi koru. */
internal fun commitPart(tmp: File, target: File, modified: Long) {
    if (modified > 0) tmp.setLastModified(modified)
    CopyEngine.moveOver(tmp, target)
    TempFiles.placed(tmp)
}

/** [target] için geçici dosya: aynı klasörde (yeniden adlandırma atomik olsun), günlüğe kayıtlı. */
internal fun partFileFor(target: File): File = TempFiles.create(target.absoluteFile.parentFile ?: File("/"))

/** Klasör tarihlerini en derinden başlayarak uygular. */
internal fun applyDirTimes(dirTimes: Map<File, Long>) {
    for ((d, t) in dirTimes.entries.sortedByDescending { it.key.absolutePath.length }) {
        if (t > 0) d.setLastModified(t)
    }
}

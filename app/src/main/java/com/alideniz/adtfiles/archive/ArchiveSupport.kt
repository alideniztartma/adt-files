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
import com.alideniz.adtfiles.ops.ConflictDetail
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

    /** [target] için yazılacak dosya; bitince [Part.commit], olmazsa [Part.discard]. */
    open fun part(target: File): Part = Part(partFileFor(target), target)
    /** Diske yazılmayan bağlantı (link) girdileri. */
    var linksSkipped = 0

    /** null → bu girdi çıkarılmayacak. */
    abstract suspend fun target(entryPath: String, isDir: Boolean, size: Long = -1, modified: Long = 0): File?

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
        // Çoğu zaman tek klasör eksiktir; mkdirs her üst klasörü yeniden sorar
        if (!(missing.size == 1 && dir.mkdir()) && !dir.mkdirs() && !dir.isDirectory) throw IOException("Klasör oluşturulamadı: ${dir.name}")
        madeDirs.addAll(missing)
        readyDirs.add(dir)
    }

    /** İptal/hata sonrası: bu işin açtığı ve boş kalan klasörleri kaldır. */
    protected fun made(dir: File) = dir in madeDirs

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

    /**
     * Bu işin açtığı klasörler önce gizli bir geçici klasörde kurulur, bitince TEK adımda yerine konur.
     * İçlerine doğrudan yazılabildiği için dosya başına yeniden adlandırma gerekmez (telefonda en pahalı adım
     * buydu) ve süreç yarıda ölürse ortada yarım klasör kalmaz.
     */
    private class Stage(val dir: File, val goal: File)
    private var whole: Stage? = null
    private val stages = LinkedHashMap<String, Stage?>()
    private val direct = HashSet<File>()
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

    override suspend fun target(entryPath: String, isDir: Boolean, size: Long, modified: Long): File? {
        val key = (if (isDir) "D:" else "F:") + entryPath
        if (cache.containsKey(key)) return cache[key]
        val r = compute(entryPath, isDir, size, modified)
        cache[key] = r
        return r
    }

    private suspend fun compute(entryPath: String, isDir: Boolean, size: Long, modified: Long): File? {
        val path = normEntryPath(entryPath)
        if (path.isEmpty() || path !in selection) return null
        var rel = path
        if (prefix.isNotEmpty()) {
            if (rel.startsWith(prefix)) rel = rel.substring(prefix.length)
            else if (rel == prefix.trimEnd('/')) return null
        }
        if (rel.isEmpty()) return null
        val clean = SafePath.relative(rel)
        val staged = clean?.let { inStage(it, isDir) }
        val f = staged ?: clean?.let { safe.resolve(it) }
        if (f == null) {
            if (!isDir) unsafeSkipped++
            return null
        }
        if (isDir) return f
        val taken = !claimed.add(key(f))
        val isLocked = key(f) in locked
        if (!taken && !isLocked && !(if (staged != null) made(f) else Trees.present(f))) {
            if (staged != null) direct.add(f)
            return f
        }
        val detail = if (f.isDirectory) null else ConflictDetail(f.length(), f.lastModified(), size, modified)
        val action = (applyAll ?: when (overwrite) {
            OverwriteMode.OVERWRITE -> ConflictAction.OVERWRITE
            OverwriteMode.SKIP -> ConflictAction.SKIP
            OverwriteMode.RENAME -> ConflictAction.RENAME
            OverwriteMode.ASK -> {
                val d: ConflictDecision = ctx.askConflict(f.name, f.isDirectory, detail)
                if (d.applyToAll) applyAll = d.action
                d.action
            }
        }).settle(detail)
        return when (action) {
            ConflictAction.OVERWRITE -> when {
                isLocked -> renamed(f)
                f.isDirectory -> { skipped++; null }
                else -> f
            }
            ConflictAction.SKIP -> { skipped++; null }
            ConflictAction.RENAME -> renamed(f)
            ConflictAction.CANCEL, ConflictAction.NEWER -> throw cancelled()
        }
    }

    /** Çıkarma başlarken: hedef klasör yoksa tamamı geçici klasörde kurulur. */
    fun start() {
        val parent = dest.absoluteFile.parentFile
        if (Trees.present(dest) || parent == null) return ensureDir(dest)
        ensureDir(parent)
        whole = Stage(TempFiles.createDir(parent), dest)
    }

    /** Yol, bu işin açtığı (diskte henüz olmayan) bir klasörün altındaysa geçici yeri; değilse null. */
    private fun inStage(rel: String, isDir: Boolean): File? {
        whole?.let { return File(it.dir, rel) }
        val top = rel.substringBefore('/')
        if (!isDir && top.length == rel.length) return null
        val goal = File(dest, top)
        val k = top.lowercase(Locale.ROOT)
        if (k !in stages) stages[k] = if (key(goal) in claimed || Trees.present(goal)) null else Stage(TempFiles.createDir(dest), goal)
        val stage = stages[k] ?: return null
        return if (top.length == rel.length) stage.dir else File(stage.dir, rel.substring(top.length + 1))
    }

    override fun part(target: File): Part =
        if (direct.remove(target)) Part(target, target) else super.part(target)

    /** Kurulan klasörleri yerlerine koyar. [failed]: iş yarıda kaldı; tamamlanan dosyalar korunur, boş kalan silinir. */
    fun finish(failed: Boolean = false) {
        if (failed) removeEmptyDirs()
        for (s in listOfNotNull(whole) + stages.values.filterNotNull()) {
            if (failed && s.dir.list().isNullOrEmpty()) { TempFiles.release(s.dir); continue }
            var goal = s.goal
            if (Trees.present(goal)) { // biz çalışırken biri aynı adı kullandı: üzerine yazma
                val parent = goal.absoluteFile.parentFile ?: dest
                goal = File(parent, Names.unique(goal.name, true) { Trees.present(File(parent, it)) })
                ctx.note("“${s.goal.name}” o sırada oluştu; çıkarılanlar “${goal.name}” klasöründe")
            }
            CopyEngine.moveOver(s.dir, goal)
            TempFiles.placed(s.dir)
        }
        whole = null
        stages.clear()
        if (failed) removeEmptyDirs()
    }

    private fun renamed(f: File): File =
        uniqueFile(f.parentFile ?: dest, f.name) { key(it) in claimed }.also { claimed.add(key(it)) }
}

/** Tek girdiyi sabit dosyaya çıkaran çözücü (önizleme önbelleği için). */
internal class SingleResolver(entryPath: String, private val out: File) : TargetResolver(out.parentFile ?: out) {
    private val want = normEntryPath(entryPath)
    override suspend fun target(entryPath: String, isDir: Boolean, size: Long, modified: Long): File? =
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
    override suspend fun askConflict(name: String, isDir: Boolean, detail: com.alideniz.adtfiles.ops.ConflictDetail?): ConflictDecision =
        ConflictDecision(ConflictAction.OVERWRITE, true)
    override suspend fun askPassword(archiveName: String, wrongBefore: Boolean): String? = null
    override fun note(message: String) {}
}

/** Yazılmakta olan tek dosya: ya eksiksiz yerine konur ya da hiç iz bırakmaz. */
internal class Part(val file: File, private val target: File) {
    private var open = true

    /** Tarihi koru ve tek adımda hedefin yerine koy. */
    fun commit(modified: Long) {
        if (modified > 0) file.setLastModified(modified)
        if (file != target) {
            CopyEngine.moveOver(file, target)
            TempFiles.placed(file)
        }
        open = false
    }

    /** Yerine konmadıysa sil; konduysa hiçbir şey yapmaz. */
    fun discard() {
        if (open) TempFiles.release(file)
        open = false
    }
}

/** [target] için geçici dosya: aynı klasörde (yeniden adlandırma atomik olsun), günlüğe kayıtlı. */
internal fun partFileFor(target: File): File = TempFiles.create(target.absoluteFile.parentFile ?: File("/"))

/** Klasör tarihlerini en derinden başlayarak uygular. */
internal fun applyDirTimes(dirTimes: Map<File, Long>) {
    for ((d, t) in dirTimes.entries.sortedByDescending { it.key.absolutePath.length }) {
        if (t > 0) d.setLastModified(t)
    }
}

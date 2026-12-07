package com.alideniz.adtfiles.archive

import com.alideniz.adtfiles.ops.ConflictAction
import com.alideniz.adtfiles.ops.ConflictDecision
import com.alideniz.adtfiles.ops.OverwriteMode
import com.alideniz.adtfiles.ops.TaskContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/*
 * Arşiv motorunun ortak yardımcıları (yalnızca archive paketi içinde kullanılır).
 */

internal const val BUF_SIZE = 64 * 1024
internal const val PART_SUFFIX = ".adtpart"

/** Arşiv içi yolu normalleştirir: "\" → "/", baştaki "/" ve "./" atılır, sondaki "/" atılır. */
internal fun normEntryPath(raw: String?): String {
    if (raw == null) return ""
    var p = raw.replace('\\', '/')
    while (p.startsWith("./")) p = p.substring(2)
    p = p.trimStart('/')
    p = p.trimEnd('/')
    // Çift eğik çizgileri sadeleştir
    while (p.contains("//")) p = p.replace("//", "/")
    return p
}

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

/** [selection] null ise hepsi; aksi halde tam eşleşme ya da klasör öneki. */
internal fun isSelected(path: String, selection: List<String>?): Boolean {
    if (selection == null) return true
    for (s in selection) {
        val n = normEntryPath(s)
        if (n.isEmpty()) return true
        if (path == n || path.startsWith("$n/")) return true
    }
    return false
}

/** Android depolamasında geçersiz karakterleri "_" yapar. */
internal fun sanitizeName(name: String): String {
    val sb = StringBuilder(name.length)
    for (c in name) {
        sb.append(if (c < ' ' || c in "\"*:<>?\\|") '_' else c)
    }
    var s = sb.toString().trimEnd(' ', '.')
    if (s.isEmpty() || s == "." || s == "..") s = "_"
    return s
}

/** Aynı adlı dosya varsa "a (1).txt", "x (1).tar.gz" … */
internal fun uniqueFile(dir: File, name: String): File {
    var f = File(dir, name)
    if (!f.exists()) return f
    val lower = name.lowercase()
    val doubleExt = listOf(".tar.gz", ".tar.bz2", ".tar.xz", ".tar.zst", ".tar.lz4", ".tar.lzma", ".7z.001", ".zip.001")
    val ext = doubleExt.firstOrNull { lower.endsWith(it) }?.let { name.substring(name.length - it.length) }
        ?: name.lastIndexOf('.').let { if (it > 0) name.substring(it) else "" }
    val stem = name.substring(0, name.length - ext.length)
    var i = 1
    while (f.exists()) {
        f = File(dir, "$stem ($i)$ext")
        i++
    }
    return f
}

/** Arşiv içi ad için benzersiz ad ("a (1).txt"). */
internal fun uniqueEntryPath(path: String, exists: (String) -> Boolean): String {
    if (!exists(path)) return path
    val parent = parentOf(path)
    val name = nameOf(path)
    val dot = name.lastIndexOf('.')
    val stem = if (dot > 0) name.substring(0, dot) else name
    val ext = if (dot > 0) name.substring(dot) else ""
    var i = 1
    while (true) {
        val cand = (if (parent.isEmpty()) "" else "$parent/") + "$stem ($i)$ext"
        if (!exists(cand)) return cand
        i++
    }
}

internal fun deleteQuietly(f: File?) {
    if (f == null) return
    try {
        if (f.isDirectory) f.deleteRecursively() else f.delete()
    } catch (_: Throwable) {
    }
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

/** Kaynakları özyinelemeli toplar; arşivde kök = kaynağın adı ([prefix] altında). Sembolik bağ döngülerinden kaçınır. */
internal fun collectSources(sources: List<String>, prefix: String = ""): List<SourceItem> {
    val out = ArrayList<SourceItem>()
    val pre = normEntryPath(prefix).let { if (it.isEmpty()) "" else "$it/" }
    val visited = HashSet<String>()
    fun walk(f: File, path: String) {
        if (f.isDirectory) {
            val canon = try { f.canonicalPath } catch (_: IOException) { f.absolutePath }
            if (!visited.add(canon)) return
            out.add(SourceItem(f, path, true, 0, f.lastModified()))
            val children = f.listFiles() ?: return
            children.sortBy { it.name }
            for (c in children) walk(c, "$path/${c.name}")
        } else if (f.exists()) {
            out.add(SourceItem(f, path, false, f.length(), f.lastModified()))
        }
    }
    for (s in sources) {
        val f = File(s)
        if (!f.exists()) throw IOException("Bulunamadı: ${f.name}")
        walk(f, pre + f.name)
    }
    return out
}

/** Çıkarma hedeflerini belirler: seçim, önek atma, zip-slip koruması ve çakışma kararları. */
internal interface TargetResolver {
    /** null → bu girdi çıkarılmayacak. */
    suspend fun target(entryPath: String, isDir: Boolean): File?
}

internal class DestResolver(
    private val dest: File,
    private val overwrite: OverwriteMode,
    stripPrefix: String,
    private val selection: List<String>?,
    private val ctx: TaskContext,
) : TargetResolver {
    private val destCanon: String = dest.canonicalPath
    private val prefix: String = normEntryPath(stripPrefix).let { if (it.isEmpty()) "" else "$it/" }
    private val cache = HashMap<String, File?>()
    private val claimed = HashSet<String>()
    private var applyAll: ConflictAction? = null
    var unsafeSkipped = 0
        private set

    override suspend fun target(entryPath: String, isDir: Boolean): File? {
        val key = (if (isDir) "D:" else "F:") + entryPath
        if (cache.containsKey(key)) return cache[key]
        val r = compute(entryPath, isDir)
        cache[key] = r
        return r
    }

    private suspend fun compute(entryPath: String, isDir: Boolean): File? {
        val path = normEntryPath(entryPath)
        if (path.isEmpty() || !isSelected(path, selection)) return null
        var rel = path
        if (prefix.isNotEmpty()) {
            if (rel.startsWith(prefix)) rel = rel.substring(prefix.length)
            else if (rel == prefix.trimEnd('/')) return null
        }
        if (rel.isEmpty()) return null
        // zip-slip: ".." içeren ya da hedef dışına çıkan yollar atlanır
        val parts = rel.split('/').filter { it.isNotEmpty() && it != "." }
        if (parts.isEmpty() || parts.any { it == ".." }) {
            unsafeSkipped++
            return null
        }
        val safeRel = parts.joinToString("/") { sanitizeName(it) }
        var f = File(dest, safeRel)
        val canon = try { f.canonicalPath } catch (_: IOException) { f.absolutePath }
        if (!canon.startsWith(destCanon + File.separator)) {
            unsafeSkipped++
            return null
        }
        if (isDir) return f
        val claimKey = f.absolutePath
        if (!f.exists() && claimed.add(claimKey)) return f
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
            ConflictAction.OVERWRITE -> {
                if (f.isDirectory) null else { claimed.add(claimKey); f }
            }
            ConflictAction.SKIP -> null
            ConflictAction.RENAME -> {
                val parent = f.parentFile ?: dest
                var u = uniqueFile(parent, f.name)
                var n = 2
                while (!claimed.add(u.absolutePath)) {
                    u = uniqueFile(parent, "$n-" + f.name)
                    n++
                }
                u
            }
            ConflictAction.CANCEL -> throw cancelled()
        }
    }
}

/** Tek girdiyi sabit dosyaya çıkaran çözücü (önizleme önbelleği için). */
internal class SingleResolver(private val entryPath: String, private val out: File) : TargetResolver {
    private val want = normEntryPath(entryPath)
    override suspend fun target(entryPath: String, isDir: Boolean): File? =
        if (!isDir && normEntryPath(entryPath) == want) out else null
}

/** Önizleme gibi arka plan işleri için sessiz bağlam. */
internal class SilentContext(private val job: Job?) : TaskContext {
    override fun progress(done: Long, total: Long, current: String) {}
    override val isCancelled: Boolean get() = job?.isCancelled == true
    override suspend fun askConflict(name: String, isDir: Boolean): ConflictDecision =
        ConflictDecision(ConflictAction.OVERWRITE, true)
    override suspend fun askPassword(archiveName: String, wrongBefore: Boolean): String? = null
    override fun note(message: String) {}
}

/** Bir dosyanın çıkarılması bitince: geçici dosyayı hedefe taşı, tarihi koru. */
internal fun commitPart(tmp: File, target: File, modified: Long) {
    if (target.exists()) target.delete()
    if (!tmp.renameTo(target)) {
        tmp.inputStream().use { i -> target.outputStream().use { o -> i.copyTo(o, BUF_SIZE) } }
        tmp.delete()
    }
    if (modified > 0) target.setLastModified(modified)
}

internal fun partFileFor(target: File): File = File(target.parentFile, target.name + PART_SUFFIX)

/** Klasör tarihlerini en derinden başlayarak uygular. */
internal fun applyDirTimes(dirTimes: Map<File, Long>) {
    for ((d, t) in dirTimes.entries.sortedByDescending { it.key.absolutePath.length }) {
        if (t > 0) d.setLastModified(t)
    }
}

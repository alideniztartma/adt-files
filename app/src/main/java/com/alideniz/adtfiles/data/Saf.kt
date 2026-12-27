package com.alideniz.adtfiles.data

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import com.alideniz.adtfiles.core.Names
import com.alideniz.adtfiles.core.TempFiles
import com.alideniz.adtfiles.core.Trees
import com.alideniz.adtfiles.ops.ConflictAction
import com.alideniz.adtfiles.ops.CopyEngine
import com.alideniz.adtfiles.ops.OverwriteMode
import com.alideniz.adtfiles.ops.TaskContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/**
 * Android 11+ "Android/data" ve "Android/obb" klasörleri, tüm dosyalara erişim izniyle bile
 * File API'sine kapalıdır. Bunlara, ZArchiver gibi, Depolama Erişim Çerçevesi (SAF) ile girilir:
 * kullanıcı sistem penceresinde "BU KLASÖRÜ KULLAN"a dokunur, izin kalıcı olarak saklanır.
 * Android 13+ kök klasörü (Android/data) vermeyi engellediği için orada her uygulamanın
 * klasörü (Android/data/<paket>) ayrı ayrı izinlenir.
 */
object Saf {
    private const val AUTHORITY = "com.android.externalstorage.documents"
    private val RESTRICTED = Regex("^(/storage/(?:emulated/\\d+|[^/]+))/Android/(data|obb)(/.*)?$")

    /** İzin gerektiren konuma girildi; [grantPath] için izin istenmeli. */
    class AccessRequired(val grantPath: String) : SecurityException("Bu klasör için Android izni gerekiyor")

    private lateinit var app: Context
    fun init(context: Context) { app = context.applicationContext }

    private fun norm(path: String): String {
        var p = path.trimEnd('/').ifEmpty { "/" }
        if (p == "/sdcard" || p.startsWith("/sdcard/")) p = "/storage/emulated/0" + p.removePrefix("/sdcard")
        return p
    }

    /** Bu yol yalnızca SAF ile erişilebilen bir yer mi? */
    fun isRestricted(path: String): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && RESTRICTED.matches(norm(path))

    /** ".../Android/data" ya da ".../Android/obb" kökü. */
    fun restrictedRoot(path: String): String? =
        RESTRICTED.matchEntire(norm(path))?.let { "${it.groupValues[1]}/Android/${it.groupValues[2]}" }

    /** Android 13+ kökü izinlemez: orada paket klasörü izinlenir. */
    private val perPackage: Boolean get() = Build.VERSION.SDK_INT >= 33

    /** [path] için izin istenmesi gereken klasör: 13+ → Android/data/<paket>, altı → Android/data. */
    fun grantPathFor(path: String): String {
        val p = norm(path)
        val root = restrictedRoot(p) ?: return p
        if (!perPackage || p == root) return root
        val pkg = p.removePrefix("$root/").substringBefore('/')
        return "$root/$pkg"
    }

    private fun docId(path: String): String {
        val m = RESTRICTED.matchEntire(norm(path)) ?: throw IOException("Geçersiz yol: $path")
        val vol = m.groupValues[1]
        val volId = if (vol.startsWith("/storage/emulated/")) "primary" else vol.removePrefix("/storage/")
        val rel = norm(path).removePrefix("$vol/")
        return "$volId:$rel"
    }

    private fun pathOfDocId(volRoot: String, id: String): String = "$volRoot/" + id.substringAfter(':')

    private fun grants(): List<Pair<Uri, String>> =
        app.contentResolver.persistedUriPermissions
            .filter { it.isReadPermission && it.uri.authority == AUTHORITY }
            .mapNotNull { p -> runCatching { p.uri to DocumentsContract.getTreeDocumentId(p.uri) }.getOrNull() }

    /** Yolu kapsayan izinli ağaç (yoksa null). */
    private fun treeFor(path: String): Uri? {
        val id = docId(path)
        return grants().filter { (_, t) -> id == t || id.startsWith("$t/") }.maxByOrNull { it.second.length }?.first
    }

    fun hasAccess(path: String): Boolean = runCatching { treeFor(path) != null }.getOrDefault(false)

    /** Sistem klasör seçicisini [grantPath] klasöründe açan niyetin başlangıç adresi. */
    fun initialUri(grantPath: String): Uri = DocumentsContract.buildDocumentUri(AUTHORITY, docId(grantPath))

    /** Seçiciden dönen ağacı kaydet. Kullanıcı başka klasör seçtiyse false. */
    fun onGranted(context: Context, tree: Uri, expectedPath: String): Boolean {
        val tid = runCatching { DocumentsContract.getTreeDocumentId(tree) }.getOrNull() ?: return false
        val want = runCatching { docId(expectedPath) }.getOrNull() ?: return false
        if (tree.authority != AUTHORITY || !(want == tid || want.startsWith("$tid/"))) return false
        context.contentResolver.takePersistableUriPermission(
            tree, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
        )
        return true
    }

    private fun docUriOrThrow(path: String): Uri {
        val tree = treeFor(path) ?: throw AccessRequired(grantPathFor(path))
        return DocumentsContract.buildDocumentUriUsingTree(tree, docId(path))
    }

    /** Diğer uygulamalara verilebilen belge adresi (izin yoksa null). */
    fun documentUri(path: String): Uri? = runCatching { docUriOrThrow(path) }.getOrNull()

    private class Row(val id: String, val name: String, val mime: String, val size: Long, val modified: Long) {
        val isDir get() = mime == Document.MIME_TYPE_DIR
    }

    private val COLS = arrayOf(
        Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE,
        Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED,
    )

    private fun query(uri: Uri): List<Row> {
        val out = ArrayList<Row>()
        app.contentResolver.query(uri, COLS, null, null, null)?.use { c ->
            while (c.moveToNext()) {
                out += Row(
                    c.getString(0), c.getString(1) ?: "?", c.getString(2) ?: "",
                    if (c.isNull(3)) 0L else c.getLong(3), if (c.isNull(4)) 0L else c.getLong(4),
                )
            }
        } ?: throw FileNotFoundException("Okunamadı")
        return out
    }

    private fun stat(path: String): Row? = runCatching { query(docUriOrThrow(path)).firstOrNull() }.getOrNull()

    private fun children(path: String): List<Row> {
        val tree = treeFor(path) ?: throw AccessRequired(grantPathFor(path))
        return query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId(path)))
    }

    private fun toItem(parent: String, r: Row): FileItem = FileItem(
        path = "$parent/${r.name}",
        name = r.name,
        isDir = r.isDir,
        size = if (r.isDir) 0L else r.size,
        modified = r.modified,
        hidden = r.name.startsWith("."),
        kind = FileRepo.kindOf(r.name, r.isDir),
        ext = if (r.isDir) "" else FileRepo.extOf(r.name),
    )

    fun item(path: String): FileItem? {
        val p = norm(path)
        val r = stat(p) ?: return null
        return toItem(p.substringBeforeLast('/'), r).copy(path = p, name = p.substringAfterLast('/'))
    }

    fun exists(path: String) = stat(path) != null
    fun isDirectory(path: String) = stat(path)?.isDir == true

    /** Klasör içeriği. İzin yoksa [AccessRequired]. */
    suspend fun list(dir: String, showHidden: Boolean): List<FileItem> = withContext(Dispatchers.IO) {
        val p = norm(dir)
        val root = restrictedRoot(p)
        val rows: List<FileItem> = if (p == root && treeFor(p) == null) {
            if (!perPackage) throw AccessRequired(p)
            packageFolders(p)
        } else {
            children(p).map { toItem(p, it) }
        }
        rows.filter { showHidden || !it.hidden }
    }

    /**
     * Android 13+ kökte: yüklü uygulamaların klasörleri (sanal liste). İzin verilmiş olanlar
     * gerçek bilgileriyle görünür; diğerlerine girince izin istenir.
     */
    private fun packageFolders(root: String): List<FileItem> {
        val pm = app.packageManager
        val pkgs = runCatching {
            if (Build.VERSION.SDK_INT >= 33) pm.getInstalledApplications(PackageManager.ApplicationInfoFlags.of(0))
            else @Suppress("DEPRECATION") pm.getInstalledApplications(0)
        }.getOrDefault(emptyList())
            .filter { it.flags and ApplicationInfo.FLAG_SYSTEM == 0 || it.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP != 0 }
            .map { it.packageName }
        val granted = grants().mapNotNull { (_, t) ->
            val prefix = runCatching { docId(root) }.getOrNull() ?: return@mapNotNull null
            if (t.startsWith("$prefix/")) t.removePrefix("$prefix/").substringBefore('/') else null
        }
        return (pkgs + granted).distinct().map { name ->
            val path = "$root/$name"
            (if (name in granted) item(path) else null) ?: FileItem(
                path = path, name = name, isDir = true, size = 0, modified = 0, hidden = false,
                kind = FileKind.FOLDER, ext = "",
            )
        }
    }

    // ------------------------------------------------------------ akışlar

    fun openInput(path: String): InputStream =
        if (isRestricted(path)) app.contentResolver.openInputStream(docUriOrThrow(path)) ?: throw IOException("Okunamadı: $path")
        else FileInputStream(path)

    private fun createDoc(parent: String, name: String, dir: Boolean): String {
        val uri = DocumentsContract.createDocument(
            app.contentResolver, docUriOrThrow(parent),
            if (dir) Document.MIME_TYPE_DIR else "application/octet-stream", name,
        ) ?: throw IOException("Oluşturulamadı: $name")
        val created = runCatching { query(uri).firstOrNull()?.name }.getOrNull() ?: name
        return "${norm(parent)}/$created"
    }

    // ------------------------------------------------------------ işlemler

    fun mkdir(parent: String, name: String): Result<String> = runCatching {
        if (exists("${norm(parent)}/$name")) throw IOException("“$name” zaten var")
        createDoc(parent, name, true)
    }

    fun createFile(parent: String, name: String): Result<String> = runCatching {
        if (exists("${norm(parent)}/$name")) throw IOException("“$name” zaten var")
        createDoc(parent, name, false)
    }

    fun rename(path: String, newName: String): Result<String> = runCatching {
        val p = norm(path)
        val u = DocumentsContract.renameDocument(app.contentResolver, docUriOrThrow(p), newName)
            ?: throw IOException("Yeniden adlandırılamadı")
        val real = runCatching { query(u).firstOrNull()?.name }.getOrNull() ?: newName
        "${p.substringBeforeLast('/')}/$real"
    }

    fun deleteOne(path: String): Boolean =
        runCatching { DocumentsContract.deleteDocument(app.contentResolver, docUriOrThrow(path)) }.getOrDefault(false)

    /** Kopyala/taşı için genel ağaç gezgini: kaynak ya da hedef SAF olabilir. */
    private fun isDirAny(path: String) = if (isRestricted(path)) isDirectory(path) else Trees.isRealDir(File(path))
    private fun existsAny(path: String) = if (isRestricted(path)) exists(path) else Trees.present(File(path))
    private fun lengthAny(path: String) = if (isRestricted(path)) (stat(path)?.size ?: 0L) else File(path).length()

    /** Okunamayan klasör boş sayılmaz, hata verir: taşımada "boş kaldı" sanılıp silinirdi. */
    private fun childrenAny(path: String): List<String> =
        if (isRestricted(path)) children(path).map { "${norm(path)}/${it.name}" }
        else File(path).listFiles()?.map { it.absolutePath } ?: throw IOException("Klasör okunamadı: $path")
    private fun mkdirAny(parent: String, name: String): String =
        if (isRestricted(parent)) createDoc(parent, name, true)
        else File(parent, name).also { if (!it.isDirectory && !it.mkdirs()) throw IOException("Klasör oluşturulamadı: ${it.path}") }.absolutePath
    private fun deleteAny(path: String): Boolean =
        if (isRestricted(path)) deleteOne(path) else Trees.delete(File(path)) == 0

    private fun sizeOf(path: String): Long =
        if (isDirAny(path)) childrenAny(path).sumOf { sizeOf(it) } else lengthAny(path)

    private fun parentOf(path: String) = norm(path).substringBeforeLast('/')

    private fun uniqueAny(dir: String, name: String, isDir: Boolean): String =
        "${norm(dir)}/" + Names.unique(name, isDir) { existsAny("${norm(dir)}/$it") }

    /** SAF içeren kopyalama/taşıma (FileOps.copy kaynak ya da hedef kısıtlıysa buraya gelir). */
    suspend fun copy(
        sources: List<String>, destDir: String, move: Boolean, ctx: TaskContext, overwrite: OverwriteMode,
    ): Unit = withContext(Dispatchers.IO) {
        if (!existsAny(destDir)) throw IOException("Hedef klasör yok: $destDir")
        val dest = norm(destDir)
        for (s in sources) {
            val n = norm(s)
            if ((dest == n || dest.startsWith("$n/")) && isDirAny(n)) {
                throw IOException("“${n.substringAfterLast('/')}” klasörü kendi içine ${if (move) "taşınamaz" else "kopyalanamaz"}")
            }
        }
        ctx.progress(0, 0, "Hesaplanıyor…")
        val total = sources.sumOf { ctx.ensureActive(); runCatching { sizeOf(it) }.getOrDefault(0L) }
        var done = 0L
        var sticky: ConflictAction? = null
        var skipped = 0
        var kept = 0
        val buf = ByteArray(256 * 1024)

        suspend fun resolve(dir: String, name: String, isDir: Boolean): String? {
            val target = "${norm(dir)}/$name"
            if (!existsAny(target)) return target
            val action = when (overwrite) {
                OverwriteMode.OVERWRITE -> ConflictAction.OVERWRITE
                OverwriteMode.SKIP -> ConflictAction.SKIP
                OverwriteMode.RENAME -> ConflictAction.RENAME
                OverwriteMode.ASK -> (sticky ?: ctx.askConflict(name, isDirAny(target)).also { if (it.applyToAll) sticky = it.action }.action)
                    // Kapalı klasörlerde tarih karşılaştırılmaz: "yeniyse yaz" güvenli tarafta kalıp atlar, klasörü birleştirir
                    .let { if (it == ConflictAction.NEWER && isDir && isDirAny(target)) ConflictAction.OVERWRITE else it.settle(null) }
            }
            return when (action) {
                ConflictAction.OVERWRITE -> {
                    if (isDirAny(target) != isDir) throw IOException("“$name” adında ${if (isDir) "bir dosya" else "bir klasör"} var; üzerine yazılamaz")
                    target
                }
                ConflictAction.SKIP -> null
                ConflictAction.RENAME -> uniqueAny(dir, name, isDir)
                ConflictAction.CANCEL, ConflictAction.NEWER -> throw CancellationException("İptal edildi")
            }
        }

        /** Önce geçici ada yazar; boyut tutarsa eskisini kaldırıp yerine koyar. Yarım dosya kalmaz. */
        fun copyOne(src: String, target: String, name: String) {
            val dir = parentOf(target)
            val want = target.substringAfterLast('/')
            val length = lengthAny(src)
            val tmpFile = if (isRestricted(dir)) null else TempFiles.create(File(dir))
            var tmpDoc: String? = null
            try {
                var n = 0L
                openInput(src).use { input ->
                    val out: OutputStream = if (tmpFile != null) FileOutputStream(tmpFile) else {
                        val doc = createDoc(dir, uniqueAny(dir, ".adt-$want.adtpart", false).substringAfterLast('/'), false)
                        tmpDoc = doc
                        app.contentResolver.openOutputStream(docUriOrThrow(doc), "wt") ?: throw IOException("Yazılamadı: $want")
                    }
                    out.use {
                        while (true) {
                            if (ctx.isCancelled) throw CancellationException("İptal edildi")
                            val r = input.read(buf)
                            if (r < 0) break
                            it.write(buf, 0, r)
                            n += r
                            done += r
                            ctx.progress(done, total, name)
                        }
                        it.flush()
                        // Kaynak silinecekse kopya gerçekten diske inmiş olmalı
                        if (move) (it as? FileOutputStream)?.fd?.sync()
                    }
                }
                if (n < length || lengthAny(tmpFile?.path ?: tmpDoc ?: "") != n) throw IOException("Kopya doğrulanamadı: $name")
                if (tmpFile != null) {
                    CopyEngine.moveOver(tmpFile, File(target))
                } else {
                    val doc = tmpDoc ?: throw IOException("Yazılamadı: $want")
                    if (exists(target) && !deleteOne(target)) throw IOException("Eski dosya değiştirilemedi: $want")
                    tmpDoc = null // eskisi gitti: bundan sonra geçici belge asla silinmez
                    rename(doc, want).getOrElse { throw IOException("“$want” yerine konamadı; “${doc.substringAfterLast('/')}” adıyla duruyor", it) }
                }
            } finally {
                TempFiles.release(tmpFile)
                tmpDoc?.let { deleteOne(it) }
            }
        }

        suspend fun transfer(src: String, dir: String, forced: String? = null) {
            ctx.ensureActive()
            val name = norm(src).substringAfterLast('/')
            val srcIsDir = isDirAny(src)
            val target = forced ?: resolve(dir, name, srcIsDir) ?: run { skipped++; done += runCatching { sizeOf(src) }.getOrDefault(0L); return }
            if (srcIsDir) {
                val made = if (existsAny(target)) target else mkdirAny(dir, target.substringAfterLast('/'))
                for (c in childrenAny(src)) transfer(c, made)
                if (move && childrenAny(src).isEmpty() && !deleteAny(src)) kept++
                return
            }
            copyOne(src, target, name)
            if (move && !deleteAny(src)) kept++
        }

        for (s in sources) {
            if (parentOf(s) == dest) {
                if (move) continue // zaten orada
                val name = norm(s).substringAfterLast('/')
                transfer(s, dest, uniqueAny(dest, name, isDirAny(s)))
            } else {
                transfer(s, dest)
            }
        }
        if (skipped > 0) ctx.note("$skipped öğe atlandı")
        if (kept > 0) ctx.note("$kept öğe kopyalandı ama kaynağı silinemedi")
    }

    suspend fun delete(paths: List<String>, ctx: TaskContext): Unit = withContext(Dispatchers.IO) {
        var failed = 0
        paths.forEachIndexed { i, p ->
            ctx.ensureActive()
            ctx.progress(i.toLong(), paths.size.toLong(), p.substringAfterLast('/'))
            if (!deleteAny(p)) failed++
        }
        if (failed == paths.size && failed > 0) throw IOException("Silinemedi (erişim izni yok ya da salt okunur)")
        if (failed > 0) ctx.note("$failed öğe silinemedi")
    }

    /**
     * Uygulama içinde açmak (görsel, metin, arşiv) için kısıtlı dosyanın önbellek kopyası.
     * Kısıtlı değilse yolu aynen döner.
     */
    suspend fun materialize(path: String): String = withContext(Dispatchers.IO) {
        if (!isRestricted(path)) return@withContext path
        val st = stat(path) ?: throw FileNotFoundException(path)
        val dir = File(app.cacheDir, "saf_view/${(path.hashCode().toLong() and 0xffffffffL)}_${st.modified}").apply { mkdirs() }
        val out = File(dir, path.substringAfterLast('/'))
        if (!out.exists() || out.length() != st.size) {
            val tmp = File(dir, out.name + TempFiles.SUFFIX)
            openInput(path).use { i -> FileOutputStream(tmp).use { i.copyTo(it) } }
            if (!tmp.renameTo(out)) throw IOException("Önbelleğe alınamadı")
        }
        out.absolutePath
    }

    fun pathFromVolume(volRoot: String, id: String) = pathOfDocId(volRoot, id)
}

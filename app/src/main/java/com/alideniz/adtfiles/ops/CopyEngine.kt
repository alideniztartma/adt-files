package com.alideniz.adtfiles.ops

import com.alideniz.adtfiles.core.Names
import com.alideniz.adtfiles.core.Space
import com.alideniz.adtfiles.core.TempFiles
import com.alideniz.adtfiles.core.Trees
import kotlinx.coroutines.CancellationException
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Locale

/**
 * Kopyalama / taşıma motoru (Android'e bağlı değildir). Güvenceler:
 *  - Hedef dosya ancak tam yazılıp boyutu doğrulandıktan sonra tek adımda yerine konur; yarım dosya görünmez.
 *  - Birimler arası taşımada kaynak, o öğenin TAMAMI kopyalanıp diske işlendikten sonra silinir.
 *  - İptal ya da hatada bu işin yeni oluşturduğu kopyalar geri alınır, kaynağa dokunulmaz.
 *  - Üzerine yazarken eski dosya, yenisi hazır olana kadar yerinde kalır.
 *  - Yeni bir klasör gizli bir geçici klasörde kurulur ve bitince tek adımda yerine konur: yarım klasör görünmez,
 *    dosya başına yeniden adlandırma da gerekmez.
 */
internal class CopyEngine(
    private val ctx: TaskContext,
    private val move: Boolean,
    private val overwrite: OverwriteMode,
    private val fs: Fs = Fs(),
) {
    /** Dosya sistemi dokunuşları; testler "farklı birim" ve "disk doldu" durumlarını buradan canlandırır. */
    internal open class Fs {
        open fun rename(from: File, to: File): Boolean = from.renameTo(to)
        open fun write(out: FileOutputStream, buf: ByteArray, len: Int) = out.write(buf, 0, len)
        /** Veriyi gerçekten diske indirir; indiremezse [IOException]. */
        open fun sync(out: FileOutputStream, file: File) = out.fd.sync()
    }

    /** [target]: diske indirilmesi en sona bırakılan küçük kopya (null: zaten indirildi). */
    private class Copied(val src: File, val length: Long, val modified: Long, var target: File?)

    private var done = 0L
    private var total = 0L
    private var skipped = 0
    private var brokenLinks = 0
    private var keptSources = 0
    /** Kopyası yazıldı ama diske indiği doğrulanamadı: kaynağı bilerek silinmeyenler. */
    private var unsynced = 0
    private var sticky: ConflictDecision? = null

    /** Şu an işlenen üst düzey öğe için: yeni oluşturulanlar (geri alma) ve silinmeyi bekleyen kaynaklar. */
    private val created = ArrayList<File>()
    private val copied = ArrayList<Copied>()
    private val emptiedDirs = ArrayList<File>()
    private val buf = ByteArray(BUFFER)
    /** Geçici klasörün içindeyiz: burada bizden başkasının dosyası olamaz, doğrudan yazılır. */
    private var staged = false

    private fun advance(bytes: Long, name: String) {
        done += bytes
        ctx.progress(done, total, name)
    }

    private fun cancelled(): Nothing = throw CancellationException("İptal edildi")

    suspend fun run(sources: List<String>, destDir: String) {
        val dest = File(destDir)
        if (!dest.exists() && !dest.mkdirs()) throw IOException("Hedef klasör oluşturulamadı: $destDir")
        if (!dest.isDirectory) throw IOException("Hedef bir klasör değil: $destDir")

        ctx.progress(0, 0, "Hesaplanıyor…")
        val sizes = LinkedHashMap<String, Long>()
        for (s in sources) {
            ctx.ensureActive()
            val b = Trees.size(File(s)) { ctx.isCancelled }
            sizes[s] = b
            total += b
        }
        ctx.ensureActive()

        // Hiçbir şeye dokunmadan önce tüm kaynakları denetle: yarı yolda hata vermektense baştan reddet.
        for (s in sources) {
            val src = File(s)
            if (Trees.isRealDir(src) && Trees.isInside(dest, src)) {
                throw IOException("“${src.name}” klasörü kendi içine ${if (move) "taşınamaz" else "kopyalanamaz"}")
            }
        }

        for (s in sources) {
            ctx.ensureActive()
            val src = File(s)
            val bytes = sizes[s] ?: 0L
            if (!Trees.present(src)) {
                skipped++
                continue
            }
            one(src, dest, bytes)
        }
        ctx.progress(total, total, "")
        if (skipped > 0) ctx.note("$skipped öğe atlandı")
        if (brokenLinks > 0) ctx.note("$brokenLinks bağlantı (link) atlandı")
        if (keptSources > 0) ctx.note("$keptSources öğe kopyalandı ama kaynağı silinemedi")
        if (unsynced > 0) ctx.note("$unsynced dosya kopyalandı ama diske işlendiği doğrulanamadı; kaynağı silinmedi")
    }

    private suspend fun one(src: File, dest: File, bytes: Long) {
        val srcIsDir = Trees.isRealDir(src)
        val sameDir = src.absoluteFile.parentFile?.canonicalPath == dest.canonicalPath
        val target: File
        if (sameDir) {
            if (move) { // zaten orada
                advance(bytes, src.name)
                return
            }
            target = File(dest, Names.unique(src.name, srcIsDir) { Trees.present(File(dest, it)) })
        } else {
            val t = resolve(src, File(dest, src.name), srcIsDir)
            if (t == null) {
                skipped++
                advance(bytes, src.name)
                return
            }
            target = t
        }
        created.clear()
        copied.clear()
        emptiedDirs.clear()
        staged = false
        try {
            transfer(src, target, bytes)
            syncSmall()
            finishMove()
        } catch (e: Throwable) {
            rollback()
            throw e
        }
    }

    /** Çakışmayı çöz: hedef yol ya da null (atla). Klasör üstüne klasör + üzerine yaz = birleştir. */
    private suspend fun resolve(src: File, target: File, srcIsDir: Boolean): File? {
        if (!Trees.present(target)) return target
        if (Trees.sameFile(src, target)) return null // bir bağ üzerinden kendisi: yapılacak iş yok
        val action = when (overwrite) {
            OverwriteMode.OVERWRITE -> ConflictAction.OVERWRITE
            OverwriteMode.SKIP -> ConflictAction.SKIP
            OverwriteMode.RENAME -> ConflictAction.RENAME
            OverwriteMode.ASK -> {
                val detail = if (srcIsDir || target.isDirectory) null
                else ConflictDetail(target.length(), target.lastModified(), src.length(), src.lastModified())
                val d = sticky ?: ctx.askConflict(target.name, target.isDirectory, detail)
                if (d.applyToAll && d.action != ConflictAction.CANCEL) sticky = d
                // Klasör üstüne klasör: birleştir, karar içindeki dosyalara tek tek uygulanır.
                if (d.action == ConflictAction.NEWER && srcIsDir && Trees.isRealDir(target)) ConflictAction.OVERWRITE else d.action.settle(detail)
            }
        }
        return when (action) {
            ConflictAction.OVERWRITE -> {
                // Yerine geçilecek klasör kaynağı içeriyorsa kaynağı da silmiş olurduk.
                if (!(srcIsDir && Trees.isRealDir(target)) && Trees.isInside(src, target)) {
                    throw IOException("“${src.name}”, içinde bulunduğu klasörün üzerine yazılamaz")
                }
                target
            }
            ConflictAction.SKIP -> null
            ConflictAction.RENAME -> {
                val parent = target.absoluteFile.parentFile ?: throw IOException("Geçersiz hedef: ${target.path}")
                File(parent, Names.unique(target.name, srcIsDir) { Trees.present(File(parent, it)) })
            }
            ConflictAction.CANCEL, ConflictAction.NEWER -> cancelled()
        }
    }

    private suspend fun transfer(src: File, target: File, knownBytes: Long?) {
        ctx.ensureActive()
        val srcIsLink = Trees.isSymlink(src)
        val srcIsDir = src.isDirectory && !srcIsLink
        val merge = srcIsDir && Trees.isRealDir(target)

        // Aynı birimde taşıma: tek bir rename(2) yeterli. Geçici klasöre ASLA kaynak taşınmaz: iş yarıda kalırsa
        // o klasör siliniyor, içindeki de tek kopya olurdu.
        if (move && !merge && !staged) {
            val bytes = knownBytes ?: Trees.size(src) { ctx.isCancelled }
            if (replace(src, target)) {
                advance(bytes, src.name)
                return
            }
        }

        if (srcIsLink && (src.isDirectory || !src.exists())) {
            brokenLinks++ // klasör bağı (döngü riski) ya da kopuk bağ
            return
        }

        if (srcIsDir) {
            if (!merge) {
                if (!staged) {
                    Space.require(target.absoluteFile.parentFile ?: target, knownBytes ?: 0L)
                    copyDirStaged(src, target)
                    return
                }
                if (!target.mkdir()) throw IOException("Klasör oluşturulamadı: ${target.absolutePath}")
                created.add(target)
            }
            copyChildren(src, target)
            if (!merge) target.setLastModified(src.lastModified())
            if (move) emptiedDirs.add(src)
            return
        }
        copyFile(src, target)
    }

    private suspend fun copyChildren(src: File, target: File) {
        val children = src.listFiles() ?: throw IOException("Klasör okunamadı: ${src.absolutePath}")
        // Geçici klasörde çakışma ancak kaynağın kendi içinden gelebilir ("Oku.txt" + "oku.txt", harf duyarsız bellekte).
        val names = if (staged) HashSet<String>(children.size * 2) else null
        for (c in children) {
            ctx.ensureActive()
            val st = Trees.stat(c)
            val cIsDir = st?.isDirectory == true
            val fresh = names?.add(c.name.lowercase(Locale.ROOT)) == true
            val ct = if (fresh) File(target, c.name) else resolve(c, File(target, c.name), cIsDir)
            if (ct == null) {
                skipped++
                advance(Trees.size(c) { ctx.isCancelled }, c.name)
                continue
            }
            // Sıradan dosya en sık durum: ek soru sormadan kopyala
            if ((!move || staged) && st?.isRegularFile == true) copyFile(c, ct, fresh)
            else transfer(c, ct, if (cIsDir) null else c.length())
        }
    }

    private suspend fun copyDirStaged(src: File, target: File) {
        val parent = target.absoluteFile.parentFile ?: throw IOException("Geçersiz hedef: ${target.path}")
        val stage = TempFiles.createDir(parent)
        val from = created.size
        try {
            staged = true
            try { copyChildren(src, stage) } finally { staged = false }
            stage.setLastModified(src.lastModified())
            syncSmall()
            // Hedefte aynı adda bir dosya varsa klasör hazır olana kadar durur, sonra tek adımda yerini bırakır.
            if (!replace(stage, target)) throw IOException("Hedef yazılamadı: ${target.absolutePath}")
            TempFiles.placed(stage)
            // Geri alma listesi artık asıl yerlerini göstermeli
            for (i in from until created.size) created[i] = File(target, created[i].path.substring(stage.path.length + 1))
            created.add(from, target)
            if (move) emptiedDirs.add(src)
        } finally {
            TempFiles.release(stage)
        }
    }

    /**
     * [from]'u [to]'nun yerine koyar. Dosya üstüne dosya tek atomik adımdır; tür farklıysa eskisi önce
     * kenara alınır, yeni yerine oturmazsa geri konur.
     */
    private fun replace(from: File, to: File): Boolean {
        if (!Trees.present(to) || (!Trees.isRealDir(from) && !Trees.isRealDir(to))) return fs.rename(from, to)
        val parent = to.absoluteFile.parentFile ?: return false
        // Kenara alınan eski öğe geçici dosya günlüğüne yazılmaz: süreç tam burada ölürse temizlik onu silmemeli.
        val aside = File(parent, Names.unique(Names.fit(".adt-eski-" + to.name), true) { Trees.present(File(parent, it)) })
        if (!fs.rename(to, aside)) return false
        if (!fs.rename(from, to)) {
            if (!fs.rename(aside, to)) throw IOException("“${to.name}” yerine konamadı; eski hâli “${aside.name}” adıyla duruyor")
            return false
        }
        Trees.delete(aside)
        return true
    }

    /** Geçici dosyaya yazar, boyutu doğrular, sonra hedefin yerine koyar. */
    private fun copyFile(src: File, target: File, fresh: Boolean = false) {
        val parent = target.absoluteFile.parentFile ?: throw IOException("Geçersiz hedef: ${target.path}")
        val length = src.length()
        val modified = src.lastModified()
        if (length >= CHECK_SPACE_FROM) Space.require(parent, length)
        val existed = !staged && Trees.present(target)
        val tmp = if (fresh) target else TempFiles.create(parent)
        var inPlace = false
        try {
            var n = 0L
            var synced = true
            val later = move && length < SYNC_LATER_BELOW
            FileInputStream(src).use { input ->
                FileOutputStream(tmp).use { output ->
                    while (true) {
                        if (ctx.isCancelled) cancelled()
                        val r = input.read(buf)
                        if (r < 0) break
                        fs.write(output, buf, r)
                        n += r
                        advance(r.toLong(), src.name)
                    }
                    output.flush()
                    // Kaynak silinecekse veri gerçekten diske inmiş olmalı (SD kart, USB). İnmediyse kopya
                    // kalır ama kaynak silinmez: elde kesin sağlam tek hâl odur.
                    // Küçük dosyalar öğenin sonunda topluca indirilir ([syncSmall]): tek tek beklemek çok yavaş.
                    if (move && !later) synced = trySync(output, target)
                }
            }
            if (n < length || tmp.length() != n) throw IOException("Kopya doğrulanamadı: ${src.name}")
            if (modified > 0) tmp.setLastModified(modified)
            if (tmp !== target && !(if (existed) replace(tmp, target) else fs.rename(tmp, target))) throw IOException("Hedef yazılamadı: ${target.absolutePath}")
            inPlace = true
            if (!existed) created.add(target)
            if (move) { if (synced) copied.add(Copied(src, n, modified, if (later) target else null)) else unsynced++ }
        } finally {
            if (inPlace) TempFiles.placed(tmp) else TempFiles.release(tmp)
        }
    }

    private fun trySync(out: FileOutputStream, file: File): Boolean = try { fs.sync(out, file); true } catch (_: IOException) { false }

    /** Kaynaklar silinmeden önce küçük kopyaları diske indir; inmeyenin kaynağı listeden çıkar, yerinde kalır. */
    private fun syncSmall() {
        val it = copied.iterator()
        while (it.hasNext()) {
            val c = it.next()
            val t = c.target ?: continue
            c.target = null
            if (ctx.isCancelled) cancelled()
            val ok = try {
                FileOutputStream(t, true).use { o -> trySync(o, t) } && t.length() == c.length
            } catch (_: IOException) {
                false
            }
            if (!ok) { it.remove(); unsynced++ }
        }
    }

    /** Öğenin tamamı kopyalandı: artık kaynak silinebilir. Bu arada değişen dosya yerinde bırakılır. */
    private fun finishMove() {
        created.clear() // bundan sonra geri alma yok: kaynaklar siliniyor
        for (c in copied) {
            val unchanged = c.src.length() == c.length && c.src.lastModified() == c.modified
            if (!unchanged || !c.src.delete()) keptSources++
        }
        for (d in emptiedDirs) {
            // İçinde atlanan bir şey kaldıysa delete() zaten başarısız olur; klasör durur.
            d.delete()
        }
        copied.clear()
        emptiedDirs.clear()
    }

    private fun rollback() {
        for (f in created.asReversed()) f.delete() // dolu klasör silinmez: içinde bizim olmayan bir şey var
        created.clear()
        copied.clear()
        emptiedDirs.clear()
    }

    companion object {
        private const val BUFFER = 256 * 1024
        /** Bundan küçük dosyada boş yer ayrıca sorulmaz: yer biterse yazma zaten hata verir ve geri alınır. */
        private const val CHECK_SPACE_FROM = 1024L * 1024
        private const val SYNC_LATER_BELOW = 1024L * 1024

        /** Bir dosyayı atomik olarak değiştir: önce yeni içerik yazılır, sonra tek adımda yerine konur. */
        fun writeAtomically(target: File, write: (FileOutputStream) -> Unit) {
            // Bağın kendisini değil, gösterdiği dosyayı değiştir.
            val real = target.canonicalFile
            val parent = real.parentFile ?: throw IOException("Geçersiz hedef")
            val tmp = TempFiles.create(parent)
            try {
                FileOutputStream(tmp).use {
                    write(it)
                    it.flush()
                    runCatching { it.fd.sync() }
                }
                moveOver(tmp, real)
            } finally {
                TempFiles.release(tmp)
            }
        }

        /** [tmp]'yi [target]'ın üzerine atomik taşır; başarısızsa [target] olduğu gibi kalır. */
        fun moveOver(tmp: File, target: File) {
            if (tmp.renameTo(target)) return
            try {
                Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            } catch (e: IOException) {
                throw IOException("Dosya değiştirilemedi: ${target.name}", e)
            }
        }
    }
}

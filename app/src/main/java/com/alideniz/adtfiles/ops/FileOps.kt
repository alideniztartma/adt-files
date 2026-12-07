package com.alideniz.adtfiles.ops

import com.alideniz.adtfiles.data.Saf

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.alideniz.adtfiles.data.FileRepo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.security.MessageDigest
import java.util.zip.CRC32

/** Dosya sistemi işlemleri: kopyala/taşı, sil, yeniden adlandır, oluştur, sağlama toplamı, izinler. */
object FileOps {
    private const val BUFFER = 256 * 1024
    private const val PART_SUFFIX = ".adtpart"

    private fun isSymlink(f: File): Boolean =
        try { Files.isSymbolicLink(f.toPath()) } catch (_: Throwable) { false }

    private fun cancelled(): Nothing = throw CancellationException("İptal edildi")

    /** Tek bir kopyalama/taşıma işinin durumu. */
    private class CopyRun(
        val ctx: TaskContext,
        val mode: OverwriteMode,
        val move: Boolean,
        val total: Long,
    ) {
        var done = 0L
        var skipped = 0
        var failed = 0
        var sticky: ConflictDecision? = null

        fun advance(bytes: Long, name: String) {
            done += bytes
            ctx.progress(done, total, name)
        }

        /** Çakışmayı çöz: hedef yol ya da null (atla). Klasör üstüne klasör + üzerine yaz = birleştir. */
        suspend fun resolve(target: File, srcIsDir: Boolean): File? {
            if (!target.exists() && !isSymlink(target)) return target
            val action = when (mode) {
                OverwriteMode.OVERWRITE -> ConflictAction.OVERWRITE
                OverwriteMode.SKIP -> ConflictAction.SKIP
                OverwriteMode.RENAME -> ConflictAction.RENAME
                OverwriteMode.ASK -> {
                    val d = sticky ?: ctx.askConflict(target.name, target.isDirectory)
                    if (d.applyToAll && d.action != ConflictAction.CANCEL) sticky = d
                    d.action
                }
            }
            return when (action) {
                ConflictAction.OVERWRITE -> {
                    val targetIsDir = target.isDirectory
                    if (targetIsDir && srcIsDir) target
                    else {
                        // tür farklıysa (dosya ↔ klasör) eskisini kaldır; dosya üstüne dosya güvenli biçimde değiştirilir
                        if (targetIsDir != srcIsDir) deleteTree(target, null)
                        target
                    }
                }
                ConflictAction.SKIP -> null
                ConflictAction.RENAME -> File(target.parentFile, FileRepo.uniqueName(target.parent ?: "/", target.name))
                ConflictAction.CANCEL -> cancelled()
            }
        }
    }

    suspend fun copy(
        sources: List<String>,
        destDir: String,
        move: Boolean,
        ctx: TaskContext,
        overwrite: OverwriteMode = OverwriteMode.ASK,
    ): Unit = withContext(Dispatchers.IO) {
        if (Saf.isRestricted(destDir) || sources.any { Saf.isRestricted(it) }) {
            Saf.copy(sources, destDir, move, ctx, overwrite)
            return@withContext
        }
        val dest = File(destDir)
        if (!dest.exists() && !dest.mkdirs()) throw IOException("Hedef klasör oluşturulamadı: $destDir")
        if (!dest.isDirectory) throw IOException("Hedef bir klasör değil: $destDir")
        val canonDest = dest.canonicalPath

        ctx.progress(0, 0, "Hesaplanıyor…")
        val sizes = LinkedHashMap<String, Long>()
        var total = 0L
        for (s in sources) {
            ctx.ensureActive()
            val b = FileRepo.dirStats(s) { ctx.isCancelled }.bytes
            sizes[s] = b
            total += b
        }
        ctx.ensureActive()
        val run = CopyRun(ctx, overwrite, move, total)

        for (s in sources) {
            ctx.ensureActive()
            val src = File(s)
            val bytes = sizes[s] ?: 0L
            if (!src.exists() && !isSymlink(src)) {
                run.skipped++
                continue
            }
            val srcIsDir = src.isDirectory && !isSymlink(src)
            val canonSrc = src.canonicalPath
            if (srcIsDir && (canonDest == canonSrc || canonDest.startsWith("$canonSrc/"))) {
                throw IOException("“${src.name}” klasörü kendi içine ${if (move) "taşınamaz" else "kopyalanamaz"}")
            }
            val sameDir = src.absoluteFile.parentFile?.canonicalPath == canonDest
            if (sameDir) {
                if (move) {
                    run.advance(bytes, src.name) // zaten orada
                    continue
                }
                val target = File(dest, FileRepo.uniqueName(dest.absolutePath, src.name))
                transfer(src, target, run, bytes)
                continue
            }
            val target = run.resolve(File(dest, src.name), srcIsDir)
            if (target == null) {
                run.skipped++
                run.advance(bytes, src.name)
                continue
            }
            transfer(src, target, run, bytes)
        }
        ctx.progress(run.total, run.total, "")
        if (run.skipped > 0) ctx.note("${run.skipped} öğe atlandı")
        if (run.failed > 0) ctx.note("${run.failed} öğe taşındı ama kaynağı silinemedi")
    }

    /** [target] çözülmüş hedeftir (yok, ya da üzerine yazılacak dosya / birleştirilecek klasör). */
    private suspend fun transfer(src: File, target: File, run: CopyRun, knownBytes: Long?) {
        val ctx = run.ctx
        ctx.ensureActive()
        val srcIsLink = isSymlink(src)
        val srcIsDir = src.isDirectory && !srcIsLink

        // Aynı birimde taşıma: tek bir rename(2) yeterli (dosyada var olan hedefi de atomik değiştirir).
        if (run.move && !(srcIsDir && target.isDirectory)) {
            if (src.renameTo(target)) {
                run.advance(knownBytes ?: FileRepo.dirStats(target.absolutePath) { ctx.isCancelled }.bytes, src.name)
                return
            }
        }

        if (srcIsDir) {
            if (!target.isDirectory && !target.mkdirs()) throw IOException("Klasör oluşturulamadı: ${target.absolutePath}")
            val children = src.listFiles() ?: throw IOException("Klasör okunamadı: ${src.absolutePath}")
            for (c in children) {
                ctx.ensureActive()
                val cIsDir = c.isDirectory && !isSymlink(c)
                val ct = run.resolve(File(target, c.name), cIsDir)
                if (ct == null) {
                    run.skipped++
                    val b = if (cIsDir) FileRepo.dirStats(c.absolutePath) { ctx.isCancelled }.bytes else c.length()
                    run.advance(b, c.name)
                    continue
                }
                transfer(c, ct, run, if (cIsDir) null else c.length())
            }
            target.setLastModified(src.lastModified())
            if (run.move) {
                val left = src.list()
                if (left == null || left.isEmpty()) {
                    if (!src.delete()) run.failed++
                }
            }
            return
        }

        if (srcIsLink && src.isDirectory) {
            // Sembolik bağlı klasörü izleme (döngü riski): atla.
            run.skipped++
            return
        }

        copyFile(src, target, run)
        if (run.move && !src.delete()) run.failed++
    }

    /** Geçici ".adtpart" dosyasına yazar, bitince hedefin yerine koyar. İptal/hatada yarım dosya silinir. */
    private fun copyFile(src: File, target: File, run: CopyRun) {
        val ctx = run.ctx
        val parent = target.absoluteFile.parentFile ?: throw IOException("Geçersiz hedef: ${target.path}")
        val tmp = File(parent, target.name + PART_SUFFIX)
        var ok = false
        try {
            FileInputStream(src).use { input ->
                FileOutputStream(tmp).use { output ->
                    val buf = ByteArray(BUFFER)
                    while (true) {
                        if (ctx.isCancelled) cancelled()
                        val n = input.read(buf)
                        if (n < 0) break
                        output.write(buf, 0, n)
                        run.advance(n.toLong(), src.name)
                    }
                    output.flush()
                }
            }
            if (!tmp.renameTo(target)) {
                if (target.exists() && !target.isDirectory) target.delete()
                if (!tmp.renameTo(target)) throw IOException("Hedef yazılamadı: ${target.absolutePath}")
            }
            ok = true
            target.setLastModified(src.lastModified())
        } finally {
            if (!ok) tmp.delete()
        }
    }

    /** Özyinelemeli silme; sembolik bağların hedefine girmez. */
    private fun deleteTree(f: File, onItem: ((File) -> Unit)?): Int {
        var failed = 0
        if (f.isDirectory && !isSymlink(f)) {
            f.listFiles()?.forEach { failed += deleteTree(it, onItem) }
        }
        if (!f.delete() && (f.exists() || isSymlink(f))) failed++
        onItem?.invoke(f)
        return failed
    }

    suspend fun delete(paths: List<String>, ctx: TaskContext): Unit = withContext(Dispatchers.IO) {
        if (paths.any { Saf.isRestricted(it) }) {
            Saf.delete(paths.filter { Saf.isRestricted(it) }, ctx)
            val rest = paths.filterNot { Saf.isRestricted(it) }
            if (rest.isEmpty()) return@withContext
            return@withContext delete(rest, ctx)
        }
        ctx.progress(0, 0, "Hesaplanıyor…")
        var total = 0L
        for (p in paths) {
            ctx.ensureActive()
            val st = FileRepo.dirStats(p) { ctx.isCancelled }
            total += if (File(p).isDirectory) st.files + st.dirs + 1L else 1L
        }
        var done = 0L
        var failed = 0
        for (p in paths) {
            ctx.ensureActive()
            failed += deleteTree(File(p)) { f ->
                ctx.ensureActive()
                done++
                ctx.progress(done, total, f.name)
            }
        }
        if (failed > 0) {
            if (failed.toLong() >= total) throw IOException("Silinemedi (erişim izni yok ya da salt okunur)")
            ctx.note("$failed öğe silinemedi")
        }
    }

    private fun validateName(name: String): String? = when {
        name.isBlank() -> "Ad boş olamaz"
        name == "." || name == ".." -> "Geçersiz ad"
        name.contains('/') || name.contains('\u0000') -> "Ad “/” içeremez"
        name.toByteArray(Charsets.UTF_8).size > 255 -> "Ad çok uzun"
        else -> null
    }

    fun rename(path: String, newName: String): Result<String> {
        val name = newName.trim()
        validateName(name)?.let { return Result.failure(IOException(it)) }
        if (Saf.isRestricted(path)) return Saf.rename(path, name)
        val src = File(path)
        if (!src.exists() && !isSymlink(src)) return Result.failure(IOException("Öğe bulunamadı"))
        if (src.name == name) return Result.success(src.absolutePath)
        val parent = src.absoluteFile.parentFile ?: return Result.failure(IOException("Kök yeniden adlandırılamaz"))
        val target = File(parent, name)
        val caseOnly = src.name.equals(name, ignoreCase = true)
        if (!caseOnly && (target.exists() || isSymlink(target))) {
            return Result.failure(IOException("Bu adda bir öğe zaten var"))
        }
        return try {
            if (caseOnly) {
                // Büyük/küçük harf duyarsız dosya sistemlerinde ara bir adla iki adımda değiştir.
                val tmp = File(parent, FileRepo.uniqueName(parent.absolutePath, ".adt_rename_" + System.nanoTime()))
                if (!src.renameTo(tmp)) throw IOException("Yeniden adlandırılamadı")
                if (!tmp.renameTo(target)) {
                    tmp.renameTo(src)
                    throw IOException("Yeniden adlandırılamadı")
                }
            } else if (!src.renameTo(target)) {
                Files.move(src.toPath(), target.toPath())
            }
            Result.success(target.absolutePath)
        } catch (e: Throwable) {
            Result.failure(if (e is IOException) e else IOException("Yeniden adlandırılamadı: ${e.message ?: ""}", e))
        }
    }

    fun mkdir(parent: String, name: String): Result<String> {
        val n = name.trim()
        validateName(n)?.let { return Result.failure(IOException(it)) }
        if (Saf.isRestricted(parent)) return Saf.mkdir(parent, n)
        val f = File(parent, n)
        if (f.exists()) return Result.failure(IOException("Bu adda bir öğe zaten var"))
        return if (f.mkdirs()) Result.success(f.absolutePath)
        else Result.failure(IOException("Klasör oluşturulamadı (erişim izni yok ya da salt okunur)"))
    }

    fun createFile(parent: String, name: String): Result<String> {
        val n = name.trim()
        validateName(n)?.let { return Result.failure(IOException(it)) }
        if (Saf.isRestricted(parent)) return Saf.createFile(parent, n)
        val f = File(parent, n)
        if (f.exists()) return Result.failure(IOException("Bu adda bir öğe zaten var"))
        return try {
            if (f.createNewFile()) Result.success(f.absolutePath)
            else Result.failure(IOException("Dosya oluşturulamadı"))
        } catch (e: Throwable) {
            Result.failure(IOException("Dosya oluşturulamadı: ${e.message ?: ""}", e))
        }
    }

    /** "MD5", "SHA-1", "SHA-256", "SHA-512", "CRC32" → küçük harf onaltılık. */
    suspend fun checksum(path: String, algorithm: String, ctx: TaskContext? = null): String =
        withContext(Dispatchers.IO) {
            val f = File(path)
            val total = f.length()
            val isCrc = algorithm.replace("-", "").equals("CRC32", ignoreCase = true)
            val crc = if (isCrc) CRC32() else null
            val md = if (isCrc) null else MessageDigest.getInstance(algorithm.uppercase())
            FileInputStream(f).use { input ->
                val buf = ByteArray(BUFFER)
                var done = 0L
                while (true) {
                    if (ctx?.isCancelled == true) cancelled()
                    val n = input.read(buf)
                    if (n < 0) break
                    if (crc != null) crc.update(buf, 0, n) else md?.update(buf, 0, n)
                    done += n
                    ctx?.progress(done, total, f.name)
                }
            }
            if (crc != null) {
                String.format("%08x", crc.value)
            } else {
                val bytes = md?.digest() ?: ByteArray(0)
                val sb = StringBuilder(bytes.size * 2)
                for (b in bytes) {
                    val v = b.toInt() and 0xff
                    sb.append("0123456789abcdef"[v shr 4]).append("0123456789abcdef"[v and 0x0f])
                }
                sb.toString()
            }
        }

    fun hasAllFilesAccess(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
        }
    }

    fun allFilesAccessIntent(context: Context): Intent {
        val pkgUri = Uri.parse("package:${context.packageName}")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val specific = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, pkgUri)
            if (specific.resolveActivity(context.packageManager) != null) return specific
            val general = Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
            if (general.resolveActivity(context.packageManager) != null) return general
        }
        return Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkgUri)
    }
}

package com.alideniz.adtfiles.ops

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.alideniz.adtfiles.core.Names
import com.alideniz.adtfiles.core.Trees
import com.alideniz.adtfiles.data.FileRepo
import com.alideniz.adtfiles.data.Saf
import com.alideniz.adtfiles.data.TrashStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.nio.file.Files
import java.security.MessageDigest
import java.util.zip.CRC32

/** Dosya sistemi işlemleri: kopyala/taşı, sil, yeniden adlandır, oluştur, sağlama toplamı, izinler. */
object FileOps {
    private const val BUFFER = 256 * 1024

    private fun cancelled(): Nothing = throw CancellationException("İptal edildi")

    suspend fun copy(
        sources: List<String>,
        destDir: String,
        move: Boolean,
        ctx: TaskContext,
        overwrite: OverwriteMode = OverwriteMode.ASK,
    ): Unit = withContext(Dispatchers.IO) {
        if (Saf.isRestricted(destDir) || sources.any { Saf.isRestricted(it) }) {
            Saf.copy(sources, destDir, move, ctx, overwrite)
        } else {
            CopyEngine(ctx, move, overwrite).run(sources, destDir)
        }
    }

    /** Kalıcı siler. Geri alınabilir silme için [trash]. */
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
            total += if (Trees.isRealDir(File(p))) st.files + st.dirs + 1L else 1L
        }
        var done = 0L
        var failed = 0
        for (p in paths) {
            ctx.ensureActive()
            failed += Trees.delete(File(p)) { f ->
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

    /** Çöp kutusuna taşır; taşınamayan öğe yerinde kalır (asla sessizce kalıcı silinmez). */
    suspend fun trash(paths: List<String>, ctx: TaskContext): Unit = withContext(Dispatchers.IO) {
        val keys = ArrayList<String>()
        val errors = ArrayList<String>()
        try {
            paths.forEachIndexed { i, p ->
                ctx.ensureActive()
                val f = File(p)
                ctx.progress(i.toLong(), paths.size.toLong(), f.name)
                if (!Trees.present(f)) return@forEachIndexed
                val size = Trees.size(f) { ctx.isCancelled }
                ctx.ensureActive()
                try {
                    keys.add(TrashStore.put(p, size).key)
                } catch (e: IOException) {
                    errors.add(e.message ?: f.name)
                }
            }
        } finally {
            if (keys.isNotEmpty()) ctx.trashed(keys)
        }
        if (errors.isNotEmpty()) {
            if (keys.isEmpty()) throw IOException(errors.first() + ". Öğe yerinde duruyor; istersen “Kalıcı sil”i kullan.")
            ctx.note("${errors.size} öğe çöp kutusuna taşınamadı, yerinde duruyor")
        }
    }

    /** Çöpten geri yükler; son yüklenen öğenin klasörünü döndürür. */
    suspend fun restore(keys: List<String>, ctx: TaskContext): String? = withContext(Dispatchers.IO) {
        var last: String? = null
        var failed = 0
        var firstError: String? = null
        keys.forEachIndexed { i, k ->
            ctx.ensureActive()
            ctx.progress(i.toLong(), keys.size.toLong(), "")
            try {
                last = TrashStore.restore(k).parent
            } catch (e: IOException) {
                failed++
                if (firstError == null) firstError = e.message
            }
        }
        if (failed == keys.size && failed > 0) throw IOException(firstError ?: "Geri yüklenemedi")
        if (failed > 0) ctx.note("$failed öğe geri yüklenemedi")
        last
    }

    suspend fun emptyTrash(keys: List<String>, ctx: TaskContext): Unit = withContext(Dispatchers.IO) {
        var failed = 0
        keys.forEachIndexed { i, k ->
            ctx.ensureActive()
            failed += TrashStore.remove(k) { f ->
                ctx.ensureActive()
                ctx.progress(i.toLong(), keys.size.toLong(), f.name)
            }
        }
        if (failed > 0) ctx.note("$failed öğe silinemedi")
    }

    fun rename(path: String, newName: String): Result<String> {
        val name = newName.trim()
        Names.problem(name)?.let { return Result.failure(IOException(it)) }
        if (Saf.isRestricted(path)) return Saf.rename(path, name)
        val src = File(path)
        if (!src.exists() && !Trees.isSymlink(src)) return Result.failure(IOException("Öğe bulunamadı"))
        if (src.name == name) return Result.success(src.absolutePath)
        val parent = src.absoluteFile.parentFile ?: return Result.failure(IOException("Kök yeniden adlandırılamaz"))
        val target = File(parent, name)
        val caseOnly = src.name.equals(name, ignoreCase = true)
        // "a" ile "A" aynı dosya olabilir (telefon belleği) ya da ayrı iki dosya (ext4 USB): ikincisi ezilmesin.
        if (Trees.present(target) && !(caseOnly && Trees.sameFile(src, target))) {
            return Result.failure(IOException("Bu adda bir öğe zaten var"))
        }
        return try {
            if (caseOnly) {
                // Büyük/küçük harf duyarsız dosya sistemlerinde ara bir adla iki adımda değiştir.
                val tmp = File(parent, ".adt_rename_" + System.nanoTime())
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
        Names.problem(n)?.let { return Result.failure(IOException(it)) }
        if (Saf.isRestricted(parent)) return Saf.mkdir(parent, n)
        val f = File(parent, n)
        if (f.exists()) return Result.failure(IOException("Bu adda bir öğe zaten var"))
        return if (f.mkdirs()) Result.success(f.absolutePath)
        else Result.failure(IOException("Klasör oluşturulamadı (erişim izni yok ya da salt okunur)"))
    }

    fun createFile(parent: String, name: String): Result<String> {
        val n = name.trim()
        Names.problem(n)?.let { return Result.failure(IOException(it)) }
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

package com.alideniz.adtfiles.ops

import android.app.PendingIntent
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInstaller
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.content.IntentCompat
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.alideniz.adtfiles.core.SafePath
import com.alideniz.adtfiles.core.Space
import com.alideniz.adtfiles.core.TempFiles
import com.alideniz.adtfiles.data.FileRepo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

/** APK bilgisi (Özellikler ve kurulum ekranı için). */
data class ApkInfo(
    val label: String,
    val packageName: String,
    val versionName: String?,
    val versionCode: Long,
    val minSdk: Int?,
    val icon: Drawable?,
)

/** Dosyaları dış uygulamalarla açma, paylaşma, APK kurma. */
object Launcher {
    private val PACKAGE_NAME = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+")
    private const val APK_MIME = "application/vnd.android.package-archive"

    private fun toast(context: Context, msg: String) {
        val app = context.applicationContext
        Handler(Looper.getMainLooper()).post { Toast.makeText(app, msg, Toast.LENGTH_SHORT).show() }
    }

    private fun startSafely(context: Context, intent: Intent, failMsg: String = "Bunu açacak uygulama yok"): Boolean {
        return try {
            if (context !is android.app.Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            true
        } catch (_: ActivityNotFoundException) {
            toast(context, failMsg)
            false
        } catch (_: SecurityException) {
            toast(context, failMsg)
            false
        }
    }

    fun uriFor(context: Context, path: String): Uri =
        if (com.alideniz.adtfiles.data.Saf.isRestricted(path))
            com.alideniz.adtfiles.data.Saf.documentUri(path) ?: throw IllegalArgumentException("İzin yok: $path")
        else FileProvider.getUriForFile(context, "${context.packageName}.files", File(path))

    private fun safeUri(context: Context, path: String): Uri? = try {
        uriFor(context, path)
    } catch (_: IllegalArgumentException) {
        toast(context, "Bu konumdaki dosya paylaşılamıyor")
        null
    }

    fun open(context: Context, path: String, mime: String? = null) {
        if (mime == null && FileRepo.extOf(File(path).name) == "apk") {
            installApk(context, path)
            return
        }
        val uri = safeUri(context, path) ?: return
        val type = mime ?: FileRepo.mimeOf(path)
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, type)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        startSafely(context, intent)
    }

    /** "text", "image", "audio", "video", "*" → uygun MIME ile seçici. */
    fun openAs(context: Context, path: String, kind: String) {
        val uri = safeUri(context, path) ?: return
        val type = when (kind) {
            "text" -> "text/plain"
            "image" -> "image/*"
            "audio" -> "audio/*"
            "video" -> "video/*"
            else -> "*/*"
        }
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, type)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        startSafely(context, Intent.createChooser(intent, "Birlikte aç"))
    }

    fun share(context: Context, paths: List<String>) {
        if (paths.isEmpty()) return
        val uris = ArrayList<Uri>()
        for (p in paths) {
            if (File(p).isDirectory) continue
            safeUri(context, p)?.let { uris.add(it) }
        }
        if (uris.isEmpty()) {
            toast(context, "Klasörler paylaşılamaz; önce sıkıştırın")
            return
        }
        val mimes = paths.filter { !File(it).isDirectory }.map { FileRepo.mimeOf(it) }.distinct()
        val type = when {
            mimes.size == 1 -> mimes[0]
            mimes.map { it.substringBefore('/') }.distinct().size == 1 -> mimes[0].substringBefore('/') + "/*"
            else -> "*/*"
        }
        val intent = if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0])
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
        }
        intent.type = type
        val clip = ClipData.newUri(context.contentResolver, "Dosyalar", uris[0])
        for (i in 1 until uris.size) clip.addItem(ClipData.Item(uris[i]))
        intent.clipData = clip
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        startSafely(context, Intent.createChooser(intent, "Paylaş"), "Paylaşacak uygulama yok")
    }

    private fun installPermissionIntent(context: Context): Intent =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))

    private fun canInstall(context: Context): Boolean =
        try { context.packageManager.canRequestPackageInstalls() } catch (_: Throwable) { true }

    fun installApk(context: Context, path: String) {
        if (!canInstall(context)) {
            toast(context, "ADT Files'a uygulama yükleme izni verin, sonra tekrar deneyin")
            startSafely(context, installPermissionIntent(context), "Ayar açılamadı")
            return
        }
        val uri = safeUri(context, path) ?: return
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, APK_MIME)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        startSafely(context, intent, "Paket yükleyici bulunamadı")
    }

    private fun copyStream(input: InputStream, out: OutputStream, ctx: TaskContext, base: Long, total: Long, name: String): Long {
        val buf = ByteArray(256 * 1024)
        var done = 0L
        while (true) {
            if (ctx.isCancelled) throw CancellationException("İptal edildi")
            val n = input.read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
            done += n
            ctx.progress(base + done, total, name)
        }
        return done
    }

    /** .apks / .xapk / .apkm: içindeki tüm APK'leri tek PackageInstaller oturumunda kurar; OBB'leri Android/obb'ye kopyalar. */
    suspend fun installSplitApks(context: Context, path: String, ctx: TaskContext) {
        val app = context.applicationContext
        if (!canInstall(app)) {
            startSafely(app, installPermissionIntent(app), "Ayar açılamadı")
            throw IOException("Uygulama yükleme izni gerekli. İzni verip tekrar deneyin.")
        }
        val resultAction = "${app.packageName}.INSTALL_RESULT.${System.nanoTime()}"
        val installer = app.packageManager.packageInstaller

        val sessionId: Int = withContext(Dispatchers.IO) {
            ZipFile(File(path)).use { zip ->
                val all = zip.entries().toList().filter { !it.isDirectory }
                val apks = all.filter { it.name.endsWith(".apk", ignoreCase = true) }
                val obbs = all.filter { it.name.endsWith(".obb", ignoreCase = true) }
                if (apks.isEmpty()) throw IOException("Pakette APK bulunamadı")
                val total = (apks + obbs).sumOf { if (it.size > 0) it.size else 0L }
                var done = 0L

                // OBB dosyaları (xapk)
                if (obbs.isNotEmpty()) {
                    val pkg = readXapkPackage(zip)
                    val root = Environment.getExternalStorageDirectory()
                    var obbFailed = 0
                    for (e in obbs) {
                        ctx.ensureActive()
                        // Paketin içindeki yol güvenilmez: ".." ile Android/obb dışına yazdırılamasın.
                        val name = SafePath.sanitizeName(e.name.substringAfterLast('/'))
                        val inPath = SafePath.relative(e.name.substringAfter("Android/obb/", ""))
                        val owner = (inPath?.substringBefore('/', "")?.takeIf { it.isNotEmpty() } ?: pkg)?.takeIf { PACKAGE_NAME.matches(it) }
                        val target = owner?.let { File(root, "Android/obb/$it/$name") }
                        if (target == null) { obbFailed++; continue }
                        // Eskisi (oyunun verisi) yenisi eksiksiz yazılana kadar yerinde durur.
                        val dir = target.parentFile ?: continue
                        val tmp = TempFiles.create(dir)
                        try {
                            dir.mkdirs()
                            if (e.size > 0) Space.require(dir, e.size)
                            val n = zip.getInputStream(e).use { input ->
                                FileOutputStream(tmp).use { out -> copyStream(input, out, ctx, done, total, target.name) }
                            }
                            done += n
                            if (e.size >= 0 && n != e.size) throw IOException("OBB eksik okundu")
                            CopyEngine.moveOver(tmp, target)
                        } catch (c: CancellationException) {
                            throw c
                        } catch (_: Throwable) {
                            obbFailed++
                        } finally {
                            TempFiles.release(tmp)
                        }
                    }
                    if (obbFailed > 0) ctx.note("$obbFailed OBB dosyası kopyalanamadı")
                }

                val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
                val id = installer.createSession(params)
                val session = installer.openSession(id)
                try {
                    apks.forEachIndexed { i, e ->
                        ctx.ensureActive()
                        val name = "${i}_" + e.name.substringAfterLast('/')
                        zip.getInputStream(e).use { input ->
                            session.openWrite(name, 0, if (e.size > 0) e.size else -1L).use { out ->
                                done += copyStream(input, out, ctx, done, total, e.name.substringAfterLast('/'))
                                session.fsync(out)
                            }
                        }
                    }
                } catch (t: Throwable) {
                    try { session.abandon() } catch (_: Throwable) { }
                    session.close()
                    throw t
                }
                session.close()
                id
            }
        }

        ctx.progress(0, 0, "Kuruluyor…")
        val result = CompletableDeferred<Pair<Int, String?>>()
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
                if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                    val confirm = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)
                    if (confirm != null) {
                        confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        try {
                            app.startActivity(confirm)
                        } catch (t: Throwable) {
                            result.complete(PackageInstaller.STATUS_FAILURE to "Kurulum onay ekranı açılamadı")
                        }
                    } else {
                        result.complete(PackageInstaller.STATUS_FAILURE to "Kurulum onay ekranı açılamadı")
                    }
                } else {
                    result.complete(status to intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE))
                }
            }
        }
        ContextCompat.registerReceiver(app, receiver, IntentFilter(resultAction), ContextCompat.RECEIVER_EXPORTED)
        try {
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
            } else {
                PendingIntent.FLAG_UPDATE_CURRENT
            }
            val pi = PendingIntent.getBroadcast(app, sessionId, Intent(resultAction).setPackage(app.packageName), flags)
            withContext(Dispatchers.IO) {
                val session = installer.openSession(sessionId)
                try {
                    session.commit(pi.intentSender)
                } finally {
                    session.close()
                }
            }
            val (status, message) = result.await()
            when (status) {
                PackageInstaller.STATUS_SUCCESS -> Unit
                PackageInstaller.STATUS_FAILURE_ABORTED -> throw CancellationException("Kurulum iptal edildi")
                PackageInstaller.STATUS_FAILURE_STORAGE -> throw IOException("Yetersiz depolama alanı")
                PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> throw IOException("Uygulama bu cihazla uyumlu değil")
                PackageInstaller.STATUS_FAILURE_CONFLICT -> throw IOException("Yüklü sürümle çakışıyor (imza farklı olabilir)")
                PackageInstaller.STATUS_FAILURE_BLOCKED -> throw IOException("Kurulum engellendi")
                PackageInstaller.STATUS_FAILURE_INVALID -> throw IOException("Geçersiz paket" + (message?.let { ": $it" } ?: ""))
                else -> throw IOException("Kurulum başarısız" + (message?.let { ": $it" } ?: ""))
            }
        } finally {
            try { app.unregisterReceiver(receiver) } catch (_: Throwable) { }
        }
    }

    private fun readXapkPackage(zip: ZipFile): String? = try {
        val e: ZipEntry? = zip.getEntry("manifest.json")
        if (e == null) null
        else zip.getInputStream(e).use { s ->
            JSONObject(s.readBytes().toString(Charsets.UTF_8)).optString("package_name").ifEmpty { null }
        }
    } catch (_: Throwable) {
        null
    }

    @Suppress("DEPRECATION")
    fun apkInfo(context: Context, path: String): ApkInfo? {
        return try {
            val pm = context.packageManager
            val pi = pm.getPackageArchiveInfo(path, 0) ?: return null
            val ai = pi.applicationInfo
            var label = pi.packageName
            var icon: Drawable? = null
            var minSdk: Int? = null
            if (ai != null) {
                ai.sourceDir = path
                ai.publicSourceDir = path
                label = try { ai.loadLabel(pm).toString() } catch (_: Throwable) { pi.packageName }
                icon = try { ai.loadIcon(pm) } catch (_: Throwable) { null }
                minSdk = ai.minSdkVersion
            }
            val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) pi.longVersionCode else pi.versionCode.toLong()
            ApkInfo(label, pi.packageName, pi.versionName, code, minSdk, icon)
        } catch (_: Throwable) {
            null
        }
    }

    const val EXTRA_DIR = "com.alideniz.adtfiles.KLASOR"

    /** Ana ekrana klasör kısayolu; ana ekran uygulaması desteklemiyorsa false. */
    fun pinFolder(context: Context, path: String): Boolean = runCatching {
        if (!ShortcutManagerCompat.isRequestPinShortcutSupported(context)) return false
        val name = File(path).name.ifEmpty { path }
        val intent = Intent(context, com.alideniz.adtfiles.MainActivity::class.java)
            .setAction(Intent.ACTION_MAIN)
            .putExtra(EXTRA_DIR, path)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val s = ShortcutInfoCompat.Builder(context, "klasor:$path")
            .setShortLabel(name)
            .setLongLabel(name)
            .setIcon(IconCompat.createWithResource(context, com.alideniz.adtfiles.R.mipmap.ic_launcher))
            .setIntent(intent)
            .build()
        ShortcutManagerCompat.requestPinShortcut(context, s, null)
    }.getOrDefault(false)

    fun copyPathToClipboard(context: Context, text: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        cm.setPrimaryClip(ClipData.newPlainText("Yol", text))
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) toast(context, "Panoya kopyalandı")
    }
}

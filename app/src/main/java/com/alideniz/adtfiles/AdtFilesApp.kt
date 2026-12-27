package com.alideniz.adtfiles

import android.app.Application
import android.os.Build
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.decode.GifDecoder
import coil.decode.ImageDecoderDecoder
import coil.decode.SvgDecoder
import coil.decode.VideoFrameDecoder
import coil.memory.MemoryCache
import com.alideniz.adtfiles.core.TempFiles
import com.alideniz.adtfiles.core.Trees
import com.alideniz.adtfiles.data.FileRepo
import com.alideniz.adtfiles.data.Prefs
import com.alideniz.adtfiles.data.TrashStore
import com.alideniz.adtfiles.ops.ApkIconFetcher
import com.alideniz.adtfiles.ops.FileOps
import com.alideniz.adtfiles.ops.TaskManager
import com.alideniz.adtfiles.data.PasswordBook
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File

class AdtFilesApp : Application(), ImageLoaderFactory {
    override fun onCreate() {
        super.onCreate()
        Prefs.init(this)
        FileRepo.init(this)
        com.alideniz.adtfiles.data.Saf.init(this)
        runCatching { com.alideniz.adtfiles.archive.ArchiveEngine.init(this) }
        TaskManager.init(this)
        TempFiles.init(File(filesDir, "yarim_kalanlar.txt"))
        com.alideniz.adtfiles.archive.ArchiveEngine.knownPasswords = { PasswordBook.candidates(it) }
        com.alideniz.adtfiles.archive.ArchiveEngine.onPasswordWorked = { path, p -> PasswordBook.remember(path, p) }
        cleanUp()
    }

    /** Açılışta, arayüzü bekletmeden: yarım kalmış işlerin artıkları, süresi dolan çöp, eski önizlemeler. */
    private fun cleanUp() {
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            runCatching { PasswordBook.init(this@AdtFilesApp) }
            runCatching { TempFiles.sweep() }
            runCatching {
                // Arşivden açılan dosyalar (şifreli arşivlerinkiler dahil) önbellekte açık hâlde durur.
                val old = System.currentTimeMillis() - 24L * 60 * 60 * 1000
                for (name in listOf("archive_view", "saf_view", "incoming", "shared")) {
                    File(cacheDir, name).listFiles()?.forEach { if (it.lastModified() < old) Trees.delete(it) }
                }
            }
            runCatching {
                if (FileOps.hasAllFilesAccess(this@AdtFilesApp)) {
                    TrashStore.purgeExpired(FileRepo.volumes(this@AdtFilesApp).map { it.path })
                }
            }
        }
    }

    override fun newImageLoader(): ImageLoader =
        ImageLoader.Builder(this)
            .components {
                add(ApkIconFetcher.Factory())
                add(VideoFrameDecoder.Factory())
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    add(ImageDecoderDecoder.Factory())
                } else {
                    add(GifDecoder.Factory())
                }
                add(SvgDecoder.Factory())
            }
            .memoryCache {
                MemoryCache.Builder(this)
                    .maxSizePercent(0.20)
                    .build()
            }
            .crossfade(120)
            .build()
}

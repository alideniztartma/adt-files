package com.alideniz.adtfiles.ops

import coil.ImageLoader
import coil.decode.DataSource
import coil.fetch.DrawableResult
import coil.fetch.FetchResult
import coil.fetch.Fetcher
import coil.request.Options
import java.io.File

/** coil: `.apk` dosyası (File modeli) için küçük resim olarak uygulamanın simgesini döndürür. */
class ApkIconFetcher(
    private val file: File,
    private val options: Options,
) : Fetcher {

    @Suppress("DEPRECATION")
    override suspend fun fetch(): FetchResult? {
        val pm = options.context.packageManager
        val path = file.absolutePath
        val info = pm.getPackageArchiveInfo(path, 0) ?: return null
        val ai = info.applicationInfo ?: return null
        ai.sourceDir = path
        ai.publicSourceDir = path
        val drawable = ai.loadIcon(pm) ?: return null
        return DrawableResult(
            drawable = drawable,
            isSampled = false,
            dataSource = DataSource.DISK,
        )
    }

    class Factory : Fetcher.Factory<File> {
        override fun create(data: File, options: Options, imageLoader: ImageLoader): Fetcher? =
            if (data.name.endsWith(".apk", ignoreCase = true)) ApkIconFetcher(data, options) else null
    }
}

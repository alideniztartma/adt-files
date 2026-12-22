package com.alideniz.adtfiles.data

import com.alideniz.adtfiles.core.TrashBin
import com.alideniz.adtfiles.core.TrashItem
import com.alideniz.adtfiles.core.Trees
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/** Tüm birimlerin çöp kutuları. Silinen öğe kendi biriminde kalır (SD karttan silinen SD kartta). */
object TrashStore {
    const val DAY = 24L * 60 * 60 * 1000

    /** Testler gerçek "/storage" yerine geçici klasör verebilsin diye. */
    @Volatile
    internal var rootOverride: File? = null

    /** Öğenin çöpü; yoksa null (uygulama içi klasörler, Android/data, çöpün kendi içi). */
    fun binFor(path: String): Pair<TrashBin, File>? {
        val f = File(path).absoluteFile
        val parent = f.parentFile ?: return null
        val real = try { File(parent.canonicalFile, f.name) } catch (_: IOException) { return null }
        if (Saf.isRestricted(real.path)) return null
        val root = rootOverride?.canonicalPath?.takeIf { real.path.startsWith("$it/") } ?: TrashBin.volumeRootOf(real.path) ?: return null
        if (real.path.removePrefix("$root/").substringBefore('/') == TrashBin.DIR_NAME) return null
        return TrashBin(File(root)) to real
    }

    /** Silme çöpe mi gider? (Ayar açık ve bütün öğelerin çöpü var.) */
    fun covers(paths: List<String>): Boolean = Prefs.useTrash.value && paths.isNotEmpty() && paths.all { binFor(it) != null }

    private fun bins(roots: List<String>): List<TrashBin> =
        (roots + listOfNotNull(rootOverride?.canonicalPath)).distinct().map { TrashBin(File(it)) }

    suspend fun list(roots: List<String>): List<TrashItem> = withContext(Dispatchers.IO) {
        bins(roots).flatMap { it.list() }.sortedByDescending { it.deletedAt }
    }

    fun put(path: String, size: Long): TrashItem {
        val (bin, real) = binFor(path) ?: throw IOException("Bu konumun çöp kutusu yok")
        return bin.put(real, size)
    }

    private fun split(key: String): Pair<TrashBin, String> =
        TrashBin(File(key.substringBeforeLast('|'))) to key.substringAfterLast('|')

    fun restore(key: String): File = split(key).let { (bin, id) -> bin.restore(id) }

    fun remove(key: String, onItem: ((File) -> Unit)? = null): Int = split(key).let { (bin, id) -> bin.remove(id, onItem) }

    /** Süresi dolanları temizler (ayar "hiçbir zaman" ise dokunmaz). */
    suspend fun purgeExpired(roots: List<String>): Int = withContext(Dispatchers.IO) {
        val days = Prefs.trashDays.value
        if (days <= 0) return@withContext 0
        val before = System.currentTimeMillis() - days * DAY
        bins(roots).sumOf { runCatching { it.purge(before) }.getOrDefault(0) }
    }

    /** Öğenin otomatik silinmesine kalan gün; süresiz ise null. */
    fun daysLeft(item: TrashItem, now: Long = System.currentTimeMillis()): Int? {
        val days = Prefs.trashDays.value
        if (days <= 0) return null
        return (((item.deletedAt + days * DAY) - now + DAY - 1) / DAY).toInt().coerceIn(0, days)
    }

    fun sizeOf(item: TrashItem): Long = if (item.isDir && item.size == 0L) Trees.size(item.file) else item.size
}

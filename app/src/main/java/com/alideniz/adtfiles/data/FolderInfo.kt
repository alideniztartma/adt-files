package com.alideniz.adtfiles.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import com.alideniz.adtfiles.core.Trees
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Klasörlerin öğe sayısı ve boyutu. Liste bunları beklemeden çizilir; yalnızca ekranda görünen
 * satırlar ister, satır ekrandan çıkınca hesap iptal olur.
 */
@OptIn(ExperimentalCoroutinesApi::class)
object FolderInfo {
    private const val MAX = 4000
    private val counts = lru<Int>()
    private val sizes = lru<Long>()
    private val countIo = Dispatchers.IO.limitedParallelism(4)
    private val sizeIo = Dispatchers.IO.limitedParallelism(2)

    private fun <V> lru(): LinkedHashMap<String, V> = object : LinkedHashMap<String, V>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, V>): Boolean = size > MAX
    }

    /** Klasörün tarihi, içine öğe girip çıkınca değişir; anahtarda olması eski sayıyı geçersiz kılar. */
    private fun key(i: FileItem) = "${i.path}|${i.modified}"

    fun cachedCount(i: FileItem): Int =
        if (i.childCount >= 0) i.childCount else synchronized(counts) { counts[key(i)] } ?: -1

    suspend fun count(i: FileItem): Int = withContext(countIo) {
        if (Saf.isRestricted(i.path)) return@withContext -1
        FileRepo.childCount(i.path).also { n -> if (n >= 0) synchronized(counts) { counts[key(i)] = n } }
    }

    fun cachedSize(i: FileItem): Long = synchronized(sizes) { sizes[i.path] } ?: -1L

    suspend fun size(i: FileItem): Long = withContext(sizeIo) {
        synchronized(sizes) { sizes[i.path] }?.let { return@withContext it }
        if (Saf.isRestricted(i.path)) return@withContext -1L
        val n = Trees.size(File(i.path)) { !isActive }
        if (isActive) synchronized(sizes) { sizes[i.path] = n }
        n
    }

    /** Alt klasördeki değişiklik üst klasörün tarihine yansımaz: her dosya işinden sonra boyutlar unutulur. */
    fun invalidateSizes() {
        synchronized(sizes) { sizes.clear() }
        version++
    }

    /** Boyutlar unutulduğunda artar; görünen satırlar yeniden hesaplar. */
    var version by mutableIntStateOf(0)
        private set
}

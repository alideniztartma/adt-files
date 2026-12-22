package com.alideniz.adtfiles.core

import java.io.File
import java.io.IOException

/** Yer ve zip bombası denetimleri. */
object Space {
    /** Sistem tamamen dolmasın diye bırakılan pay. */
    const val RESERVE = 32L * 1024 * 1024
    private const val BOMB_MIN_SIZE = 1024L * 1024 * 1024
    private const val BOMB_RATIO = 200

    /** Testlerin disk dolu durumunu canlandırabilmesi için değiştirilebilir. */
    @Volatile
    var usable: (File) -> Long = { it.usableSpace }

    /** [dir] için boş alan; bilinmiyorsa (0 dönen dosya sistemleri) null. */
    fun freeAt(dir: File): Long? {
        var d: File? = dir.absoluteFile
        while (d != null && !d.exists()) d = d.parentFile
        return d?.let { usable(it) }?.takeIf { it > 0 }
    }

    fun require(dir: File, bytes: Long, reserve: Long = 0L) {
        val free = freeAt(dir) ?: return
        if (bytes > 0 && bytes > free - reserve) {
            throw IOException(
                "Yeterli yer yok: ${formatBytes(bytes, true)} gerekiyor, ${formatBytes(free, true)} boş",
            )
        }
    }

    /** Sıkışık boyutuna göre aşırı büyüyen içerik: açmadan önce kullanıcıya sorulur. */
    fun looksLikeBomb(unpacked: Long, packed: Long): Boolean =
        unpacked >= BOMB_MIN_SIZE && packed > 0 && unpacked / packed >= BOMB_RATIO
}

/**
 * Yazarken boş alanı izler. Başlıkta yazan boyut yalan olabilir (ya da hiç yazmaz: gz, tar.*),
 * o yüzden asıl koruma yazma sırasındadır.
 */
class SpaceGuard(private val dir: File) {
    private var sinceCheck = 0L
    var written = 0L
        private set

    fun add(bytes: Long) {
        written += bytes
        sinceCheck += bytes
        if (sinceCheck < CHECK_EVERY) return
        sinceCheck = 0
        val free = Space.freeAt(dir) ?: return
        if (free < Space.RESERVE) throw IOException("Depolama alanı dolmak üzere, işlem durduruldu")
    }

    private companion object { const val CHECK_EVERY = 8L * 1024 * 1024 }
}

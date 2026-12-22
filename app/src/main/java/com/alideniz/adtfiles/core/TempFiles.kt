package com.alideniz.adtfiles.core

import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicLong

/**
 * Yarım kalan yazmaların geçici dosyaları. Her geçici dosya küçük bir günlüğe yazılır; uygulama
 * iş ortasında öldürülürse (pil, sistem, çökme) sonraki açılışta [sweep] artıkları temizler.
 */
object TempFiles {
    const val SUFFIX = ".adtpart"
    private const val PREFIX = ".adt-"
    private val counter = AtomicLong(System.nanoTime())
    private val live = LinkedHashSet<String>()
    private var journal: File? = null
    /** Önceki çalıştırmadan kalan kayıtlar. */
    private var stale: List<String> = emptyList()

    fun isTemp(name: String): Boolean = name.startsWith(PREFIX) && name.endsWith(SUFFIX)

    /** [file]: günlüğün yazılacağı uygulama içi dosya. */
    @Synchronized
    fun init(file: File) {
        journal = file
        stale = try { if (file.exists()) file.readLines().filter { it.isNotBlank() } else emptyList() } catch (_: IOException) { emptyList() }
    }

    @Synchronized
    private fun persist() {
        val j = journal ?: return
        try {
            val all = live + stale
            if (all.isEmpty()) j.delete() else j.writeText(all.joinToString("\n"))
        } catch (_: IOException) {
        }
    }

    /** [parent] içinde, var olan hiçbir şeyle çakışmayan geçici ad (dosya henüz oluşturulmaz). */
    @Synchronized
    fun create(parent: File): File {
        while (true) {
            val f = File(parent, PREFIX + counter.incrementAndGet().toString(36) + SUFFIX)
            if (Trees.present(f)) continue
            live.add(f.absolutePath)
            persist()
            return f
        }
    }

    fun createDir(parent: File): File {
        val d = create(parent)
        if (!d.mkdirs()) {
            release(d)
            throw IOException("Geçici klasör oluşturulamadı: ${parent.path}")
        }
        return d
    }

    /** Dosya yerine kondu ya da artık gerekmiyor: günlükten çıkar, hâlâ duruyorsa sil. */
    fun release(f: File?) {
        if (f == null) return
        if (Trees.present(f)) Trees.delete(f)
        synchronized(this) {
            if (live.remove(f.absolutePath)) persist()
        }
    }

    /** Önceki çalıştırmadan kalan artıkları siler; silinen sayısını döndürür. */
    fun sweep(): Int {
        val old = synchronized(this) { stale.filter { it !in live } }
        var n = 0
        for (p in old) {
            val f = File(p)
            // Günlük bozulmuş olsa bile yalnızca bizim adlandırdığımız dosyalar silinir.
            if (isTemp(f.name) && Trees.present(f) && Trees.delete(f) == 0) n++
        }
        synchronized(this) {
            stale = emptyList()
            persist()
        }
        return n
    }
}

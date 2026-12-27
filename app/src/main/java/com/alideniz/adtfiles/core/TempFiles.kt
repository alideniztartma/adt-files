package com.alideniz.adtfiles.core

import java.io.File
import java.io.FileWriter
import java.io.IOException
import java.util.concurrent.atomic.AtomicLong

/**
 * Yarım kalan yazmaların geçici dosyaları. Geçici dosya açılan her KLASÖR (dosya değil: on binlerce
 * küçük dosyada günlük yazmak asıl işten uzun sürüyordu) bir kez günlüğe eklenir. Uygulama iş ortasında
 * öldürülürse (pil, sistem, çökme) sonraki açılışta [sweep] o klasörlerdeki kendi artıklarını siler.
 */
object TempFiles {
    const val SUFFIX = ".adtpart"
    private const val PREFIX = ".adt-"
    private val counter = AtomicLong(0)
    /** Bu çalıştırmanın damgası: adlar kimseyle çakışmaz, yan yana kurulu iki sürüm birbirinin işini silmez. */
    private val token = java.lang.Long.toString(java.util.UUID.randomUUID().mostSignificantBits ushr 1, 36)
    private val live = HashSet<String>()
    private val dirs = LinkedHashSet<String>()
    private var journal: File? = null
    /** Önceki çalıştırmadan kalan kayıtlar: "damga<TAB>klasör" ya da (eski sürüm) dosyanın tam yolu. */
    private var stale: List<String> = emptyList()

    fun isTemp(name: String): Boolean = name.startsWith(PREFIX) && name.endsWith(SUFFIX)

    /** [file]: günlüğün yazılacağı uygulama içi dosya. */
    @Synchronized
    fun init(file: File) {
        journal = file
        dirs.clear()
        stale = try { if (file.exists()) file.readLines().filter { it.isNotBlank() } else emptyList() } catch (_: IOException) { emptyList() }
    }

    private fun line(dir: String) = "$token\t$dir"

    /** [parent] içinde, var olan hiçbir şeyle çakışmayan geçici ad (dosya henüz oluşturulmaz). */
    @Synchronized
    fun create(parent: File): File {
        val dir = parent.absolutePath
        if (dirs.add(dir)) {
            try { journal?.let { j -> FileWriter(j, true).use { it.write(line(dir) + "\n") } } } catch (_: IOException) { }
        }
        val f = File(dir, "$PREFIX$token-${counter.incrementAndGet().toString(36)}$SUFFIX")
        live.add(f.path)
        return f
    }

    fun createDir(parent: File): File {
        val d = create(parent)
        if (!d.mkdirs()) {
            release(d)
            throw IOException("Geçici klasör oluşturulamadı: ${parent.path}")
        }
        return d
    }

    /** Dosya yerine kondu (yeniden adlandırıldı): artık izlenmesine gerek yok, diske bakılmaz. */
    @Synchronized
    fun placed(f: File) {
        live.remove(f.path)
    }

    /** Artık gerekmiyor: hâlâ duruyorsa sil. */
    fun release(f: File?) {
        if (f == null) return
        if (Trees.present(f)) Trees.delete(f)
        placed(f)
    }

    /** İş bitti: süren başka yazma yoksa günlüğü kapat. */
    @Synchronized
    fun settle() {
        if (live.isNotEmpty() || stale.isNotEmpty()) return
        dirs.clear()
        journal?.delete()
    }

    /** Önceki çalıştırmadan kalan artıkları siler; silinen sayısını döndürür. */
    fun sweep(): Int {
        val old = synchronized(this) { stale }
        var n = 0
        fun drop(f: File) {
            // Günlük bozulmuş olsa bile yalnızca bizim adlandırdığımız dosyalar silinir.
            if (isTemp(f.name) && !f.name.startsWith("$PREFIX$token-") && Trees.present(f) && Trees.delete(f) == 0) n++
        }
        for (l in old) {
            val tab = l.indexOf('\t')
            if (tab < 0) { drop(File(l)); continue }
            val mark = PREFIX + l.substring(0, tab) + "-"
            if (tab == 0) continue
            File(l.substring(tab + 1)).listFiles { _, name -> name.startsWith(mark) }?.forEach { drop(it) }
        }
        synchronized(this) {
            stale = emptyList()
            try {
                if (dirs.isEmpty()) journal?.delete() else journal?.writeText(dirs.joinToString("\n", postfix = "\n") { line(it) })
            } catch (_: IOException) {
            }
        }
        return n
    }
}

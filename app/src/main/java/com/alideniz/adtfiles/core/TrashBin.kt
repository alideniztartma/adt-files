package com.alideniz.adtfiles.core

import java.io.File
import java.io.IOException
import java.util.Properties
import java.util.concurrent.atomic.AtomicLong

/** Çöpteki tek öğe. */
data class TrashItem(
    val id: String,
    /** Çöpün bulunduğu birimin kökü. */
    val root: String,
    val name: String,
    /** Silinmeden önceki tam yol. */
    val originalPath: String,
    val deletedAt: Long,
    val isDir: Boolean,
    val size: Long,
    /** Çöp içindeki gerçek dosya. */
    val file: File,
) {
    val key: String get() = "$root|$id"
}

/**
 * Bir depolama biriminin çöp kutusu: "<birim>/.adt_cop/<id>/". Öğe aynı birimde kaldığı için
 * silme de geri alma da tek bir yeniden adlandırmadır (boyuttan bağımsız, anında).
 * Her öğenin klasöründe bilgi dosyası ve "oge/" altında öğenin kendisi bulunur.
 */
class TrashBin(root: File) {
    private val root: File = root.absoluteFile
    val dir = File(this.root, DIR_NAME)

    /** [src]'yi çöpe taşır. Taşınamazsa öğe yerinde kalır ve [IOException] fırlatılır. */
    fun put(src: File, size: Long, now: Long = System.currentTimeMillis()): TrashItem {
        if (!Trees.present(src)) throw IOException("Öğe bulunamadı: ${src.name}")
        val rel = src.absolutePath.removePrefix(root.path.trimEnd('/') + "/")
        if (rel == src.absolutePath || rel.isEmpty()) throw IOException("Bu konumun çöp kutusu yok")
        if (rel == DIR_NAME || rel.startsWith("$DIR_NAME/")) throw IOException("Öğe zaten çöp kutusunda")
        if (!dir.isDirectory && !dir.mkdirs()) throw IOException("Çöp kutusu oluşturulamadı")
        File(dir, ".nomedia").let { if (!it.exists()) runCatching { it.createNewFile() } }

        val isDir = Trees.isRealDir(src)
        var id: String
        var entry: File
        do {
            id = now.toString(36) + "-" + counter.incrementAndGet().toString(36)
            entry = File(dir, id)
        } while (entry.exists())
        val holder = File(entry, HOLDER)
        if (!holder.mkdirs()) throw IOException("Çöp kutusuna yazılamadı")
        val target = File(holder, src.name)
        try {
            // Önce bilgi, sonra taşıma: arada kesilirse bilgisi olan boş kayıt kalır, öğe yerindedir.
            val p = Properties()
            p["yol"] = rel
            p["zaman"] = now.toString()
            p["klasor"] = isDir.toString()
            p["boyut"] = size.toString()
            File(entry, INFO).outputStream().use { o -> o.writer(Charsets.UTF_8).also { p.store(it, null) }.flush() }
            if (!src.renameTo(target)) throw IOException("Çöp kutusuna taşınamadı: ${src.name}")
        } catch (e: IOException) {
            if (!Trees.present(target)) Trees.delete(entry)
            throw e
        }
        return TrashItem(id, root.path, src.name, src.absolutePath, now, isDir, size, target)
    }

    private fun read(entry: File): TrashItem? {
        val file = File(entry, HOLDER).listFiles()?.firstOrNull() ?: return null
        val p = Properties()
        runCatching { File(entry, INFO).inputStream().use { p.load(it.reader(Charsets.UTF_8)) } }
        // Bilgi dosyası bozuksa bile öğe listede görünür ve kurtarılabilir.
        val rel = p.getProperty("yol")?.takeIf { SafePath.normalize(it) == it && !it.split('/').contains("..") } ?: file.name
        return TrashItem(
            id = entry.name,
            root = root.path,
            name = file.name,
            originalPath = File(root, rel).path,
            deletedAt = p.getProperty("zaman")?.toLongOrNull() ?: entry.lastModified(),
            isDir = Trees.isRealDir(file),
            size = p.getProperty("boyut")?.toLongOrNull() ?: file.length(),
            file = file,
        )
    }

    /** En son silinen başta. */
    fun list(): List<TrashItem> =
        dir.listFiles()?.filter { it.isDirectory }?.mapNotNull { read(it) }?.sortedByDescending { it.deletedAt } ?: emptyList()

    private fun entry(id: String): File? =
        if (id.isEmpty() || id.contains('/') || id == "." || id == "..") null else File(dir, id).takeIf { it.isDirectory }

    /** Eski yerine koyar; orada aynı adda bir şey varsa "ad (1)" olur. Yeni yolu döndürür. */
    fun restore(id: String): File {
        val e = entry(id) ?: throw IOException("Öğe çöp kutusunda bulunamadı")
        val item = read(e) ?: throw IOException("Öğe çöp kutusunda bulunamadı")
        val parent = File(item.originalPath).parentFile ?: root
        if (!parent.isDirectory && !parent.mkdirs()) throw IOException("Eski klasör oluşturulamadı: ${parent.path}")
        val target = File(parent, Names.unique(File(item.originalPath).name, item.isDir) { Trees.present(File(parent, it)) })
        if (!item.file.renameTo(target)) throw IOException("Geri yüklenemedi: ${item.name}")
        Trees.delete(e)
        return target
    }

    /** Kalıcı siler; silinemeyen öğe sayısını döndürür. */
    fun remove(id: String, onItem: ((File) -> Unit)? = null): Int = entry(id)?.let { Trees.delete(it, onItem) } ?: 0

    /** [before] anından önce silinenleri (ve boş kayıtları) kalıcı siler. */
    fun purge(before: Long): Int {
        var n = 0
        dir.listFiles()?.filter { it.isDirectory }?.forEach { e ->
            val item = read(e)
            if (item == null) {
                // Yarım kalmış kayıt: içinde öğe yok. O an sürmekte olan bir silmeyi bozmamak için yenilere dokunma.
                if (e.lastModified() < before) Trees.delete(e)
            } else if (item.deletedAt < before) {
                if (remove(item.id) == 0) n++
            }
        }
        return n
    }

    companion object {
        const val DIR_NAME = ".adt_cop"
        private const val HOLDER = "oge"
        private const val INFO = "bilgi.txt"
        private val counter = AtomicLong(0)
        private val VOLUME = Regex("^(/storage/emulated/\\d+|/storage/(?!emulated(?:/|$)|self(?:/|$))[^/]+)/.+")

        /** Yolun ait olduğu birim kökü; çöp desteklenmeyen konumlarda null. */
        fun volumeRootOf(path: String): String? = VOLUME.matchEntire(path)?.groupValues?.get(1)
    }
}

package com.alideniz.adtfiles.core

import java.io.File
import java.io.IOException

/**
 * Arşivden gelen yolları hedef klasörün içine hapseder (Zip Slip koruması). Tüm arka uçlar
 * (7-Zip, zip4j, tar, tek dosya) diske yazmadan önce buradan geçer.
 */
object SafePath {
    /** Arşiv içi yolu normalleştirir: "\" → "/", baştaki "/" ve "./", sondaki "/" ve çift "//" atılır. */
    fun normalize(raw: String?): String {
        if (raw.isNullOrEmpty()) return ""
        var p = if (raw.indexOf('\\') >= 0) raw.replace('\\', '/') else raw
        while (p.contains("//")) p = p.replace("//", "/")
        while (p.startsWith("./") || p.startsWith("/")) p = if (p.startsWith("/")) p.substring(1) else p.substring(2)
        return p.trimEnd('/')
    }

    /** Android depolamasında geçersiz karakterleri "_" yapar; "." ve ".." asla dönmez; çok uzun ad kırpılır. */
    fun sanitizeName(name: String): String {
        val sb = StringBuilder(name.length)
        for (c in name) {
            sb.append(if (c < ' ' || c == '\u007F' || c == '/' || c in "\"*:<>?\\|") '_' else c)
        }
        val s = sb.toString().trimEnd(' ', '.')
        return if (s.isEmpty()) "_" else Names.fit(s)
    }

    /**
     * Hedefe göre güvenli göreli yol; güvenli değilse null. ".." bir parça olarak geçiyorsa düzeltmeye
     * çalışılmaz, girdi reddedilir: böyle bir yol ya bozuktur ya kötü niyetlidir.
     */
    fun relative(raw: String): String? {
        val parts = normalize(raw).split('/').filter { it.isNotEmpty() && it != "." }
        if (parts.isEmpty() || parts.any { it.trim() == ".." }) return null
        return parts.joinToString("/") { sanitizeName(it) }
    }

    /**
     * [rel] için [base] içindeki dosya. Yol üzerindeki sembolik bağ hedefin dışına çıkarıyorsa null
     * (arşiv açılmadan önce orada duran bir bağ da olabilir, o yüzden kanonik yol denetlenir).
     */
    fun resolve(base: File, rel: String): File? = Resolver(base).resolve(rel)

    /** Aynı hedefe binlerce dosya için [resolve]: hedefin kendisi ve her üst klasör bir kez denetlenir. */
    class Resolver(private val base: File) {
        private val root = base.canonicalPath.trimEnd('/')
        private val safeDirs = HashMap<String, Boolean>()

        private fun inside(f: File): Boolean {
            val canon = try { f.canonicalPath } catch (_: IOException) { return false }
            return canon == root || canon.startsWith("$root/")
        }

        fun resolve(rel: String): File? {
            val f = File(base, rel)
            val dir = rel.substringBeforeLast('/', "")
            if (dir.isNotEmpty() && !safeDirs.getOrPut(dir) { inside(File(base, dir)) }) return null
            // Son parça ancak kendisi bir bağsa dışarı çıkabilir
            if (Trees.isSymlink(f) && !inside(f)) return null
            return f
        }
    }
}

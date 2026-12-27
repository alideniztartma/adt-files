package com.alideniz.adtfiles.core

import java.io.File
import java.io.IOException

/** Toplu ad değiştirme kuralı. Boş bırakılan alanlar bir şey değiştirmez. */
data class RenameRule(
    val find: String = "",
    val replace: String = "",
    /** Uzantının önüne gelen gövdenin başına / sonuna eklenir. */
    val prefix: String = "",
    val suffix: String = "",
    /** Doluysa gövde tümden bununla değişir ("Tatil" → "Tatil 1", "Tatil 2"…). */
    val base: String = "",
    val number: Boolean = false,
    val start: Int = 1,
    val case: Case = Case.KEEP,
) {
    enum class Case { KEEP, LOWER, UPPER }
}

/** Toplu ad değiştirme: önce hesaplanır ve denetlenir, sonra ya hepsi değişir ya hiçbiri. */
object BatchRename {
    /** [items]: (ad, klasör mü). Uzantı korunur; klasörde uzantı yoktur. */
    fun plan(items: List<Pair<String, Boolean>>, rule: RenameRule): List<String> {
        val digits = (rule.start + items.size - 1).coerceAtLeast(1).toString().length
        return items.mapIndexed { i, (name, isDir) ->
            val ext = if (isDir) "" else Names.extOf(name)
            val cut = if (ext.isEmpty()) name.length else name.length - ext.length - 1
            val tail = name.substring(cut)
            var stem = rule.base.ifEmpty { name.substring(0, cut) }
            if (rule.find.isNotEmpty() && rule.base.isEmpty()) stem = stem.replace(rule.find, rule.replace, ignoreCase = true)
            stem = when (rule.case) {
                RenameRule.Case.KEEP -> stem
                RenameRule.Case.LOWER -> stem.lowercase(TR_LOCALE)
                RenameRule.Case.UPPER -> stem.uppercase(TR_LOCALE)
            }
            stem = rule.prefix + stem + rule.suffix
            if (rule.number) {
                val n = (rule.start + i).toString().padStart(digits, '0')
                stem = if (stem.isEmpty()) n else "$stem $n"
            }
            stem.trim() + tail
        }
    }

    /** İlk sorun ya da null. [others]: aynı klasörde duran ama adı değişmeyecek öğeler. */
    fun problem(newNames: List<String>, others: Collection<String>): String? {
        val seen = HashSet<String>()
        val taken = others.mapTo(HashSet()) { it.lowercase(java.util.Locale.ROOT) }
        for (n in newNames) {
            Names.problem(n)?.let { return "“$n”: $it" }
            val k = n.lowercase(java.util.Locale.ROOT) // telefon belleği harf duyarsızdır
            if (!seen.add(k)) return "İki öğe de “$n” olurdu"
            if (k in taken) return "“$n” adında başka bir öğe var"
        }
        return null
    }

    /**
     * [pairs]'i (dosya → yeni ad) uygular. Birinin yeni adı ötekinin eski adı olabilir (1↔2 gibi): boş yer
     * açıldıkça ilerlenir, düğümde ara ad kullanılır. Bir adım başarısızsa yapılanlar geri alınır.
     */
    fun apply(pairs: List<Pair<File, String>>, rename: (File, File) -> Boolean = { a, b -> a.renameTo(b) }): Int {
        val done = ArrayList<Pair<File, File>>() // (eski, yeni)
        fun step(from: File, to: File) {
            if (!rename(from, to)) throw IOException("“${from.name}” yeniden adlandırılamadı")
            done.add(from to to)
        }
        val pending = ArrayDeque<Pair<File, File>>()
        for ((f, n) in pairs) if (f.name != n) pending.add(f to File(f.absoluteFile.parentFile, n))
        val total = pending.size
        try {
            var stuck = 0
            while (pending.isNotEmpty()) {
                val (from, to) = pending.removeFirst()
                val caseOnly = from.name.equals(to.name, ignoreCase = true)
                val busy = Trees.present(to) && !(caseOnly && Trees.sameFile(from, to))
                if (!busy && !caseOnly) {
                    step(from, to)
                    stuck = 0
                } else if (caseOnly && !busy || stuck >= pending.size) {
                    // Yalnızca harf büyüklüğü değişiyor ya da döngü var: ara addan geç.
                    if (busy && pending.none { it.first == to }) throw IOException("“${to.name}” adında başka bir öğe var")
                    val mid = File(from.absoluteFile.parentFile, Names.fit(".adt_ad_" + java.lang.Long.toString(System.nanoTime(), 36) + "_" + from.name))
                    step(from, mid)
                    if (busy) pending.addLast(mid to to) else step(mid, to)
                    stuck = 0
                } else {
                    pending.addLast(from to to)
                    stuck++
                }
            }
        } catch (e: IOException) {
            var lost = 0
            for ((from, to) in done.asReversed()) if (!rename(to, from)) lost++
            throw if (lost == 0) IOException(e.message + "; hiçbir ad değişmedi", e) else IOException("${e.message}; $lost öğe yeni adında kaldı", e)
        }
        return total
    }
}

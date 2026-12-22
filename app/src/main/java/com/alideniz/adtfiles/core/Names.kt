package com.alideniz.adtfiles.core

import java.text.CollationKey
import java.text.Collator
import java.util.Locale

/*
 * Dosya adlarıyla ilgili saf mantık: Android'e bağlı değildir, JVM testleriyle denetlenir.
 */

val TR_LOCALE: Locale = Locale.forLanguageTag("tr-TR")

object Names {
    /** Dosya sistemlerinin (ext4/f2fs) bir ad için izin verdiği en fazla bayt. */
    const val MAX_NAME_BYTES = 255

    private val COMPOUND_EXTS = listOf(
        "tar.gz", "tar.bz2", "tar.xz", "tar.lz4", "tar.zst", "tar.lzma", "tar.lz", "tar.z", "tar.br",
    )

    /** "a.tar.gz" → "tar.gz", "b.TXT" → "txt", ".bashrc" → "", "x" → "". */
    fun extOf(name: String): String {
        val lower = name.lowercase(Locale.ROOT)
        for (c in COMPOUND_EXTS) {
            if (lower.length > c.length + 1 && lower.endsWith(".$c")) return c
        }
        val dot = lower.lastIndexOf('.')
        if (dot <= 0 || dot == lower.length - 1) return ""
        return lower.substring(dot + 1)
    }

    private val COPY_SUFFIX = Regex("^(.*) \\((\\d+)\\)$")

    /**
     * [exists] doğru döndükçe sayaç ekler: "a.txt" → "a (1).txt", "x.tar.gz" → "x (1).tar.gz",
     * "a (1).txt" → "a (2).txt". Ad sınırı aşılacaksa gövde kırpılır.
     */
    fun unique(name: String, isDir: Boolean, exists: (String) -> Boolean): String {
        if (!exists(name)) return name
        val ext = if (isDir) "" else extOf(name)
        val cut = if (ext.isNotEmpty() && name.length > ext.length + 1) name.length - ext.length - 1 else name.length
        val stem = name.substring(0, cut)
        val suffix = name.substring(cut)
        var base = stem
        var n = 1L
        COPY_SUFFIX.matchEntire(stem)?.let { m ->
            m.groupValues[2].toLongOrNull()?.let { old ->
                base = m.groupValues[1]
                n = old + 1
            }
        }
        while (true) {
            val tail = " ($n)$suffix"
            val candidate = truncateUtf8(base, MAX_NAME_BYTES - tail.toByteArray(Charsets.UTF_8).size) + tail
            if (!exists(candidate)) return candidate
            n++
        }
    }

    /** Karakterleri bölmeden en fazla [maxBytes] UTF-8 baytına kırpar. */
    fun truncateUtf8(s: String, maxBytes: Int): String {
        if (maxBytes <= 0) return ""
        if (s.length * 3 <= maxBytes || s.toByteArray(Charsets.UTF_8).size <= maxBytes) return s
        var used = 0
        var i = 0
        while (i < s.length) {
            val cp = s.codePointAt(i)
            val len = when {
                cp < 0x80 -> 1
                cp < 0x800 -> 2
                cp < 0x10000 -> 3
                else -> 4
            }
            if (used + len > maxBytes) break
            used += len
            i += Character.charCount(cp)
        }
        return s.substring(0, i)
    }

    /** Uzantıyı koruyarak adı dosya sistemi sınırına sığdırır. */
    fun fit(name: String, maxBytes: Int = MAX_NAME_BYTES): String {
        if (name.toByteArray(Charsets.UTF_8).size <= maxBytes) return name
        val ext = extOf(name)
        val suffix = if (ext.isNotEmpty() && ext.length <= 16) name.substring(name.length - ext.length - 1) else ""
        val stem = name.substring(0, name.length - suffix.length)
        return truncateUtf8(stem, maxBytes - suffix.toByteArray(Charsets.UTF_8).size) + suffix
    }

    /** Kullanıcının yazdığı ad geçersizse nedeni, geçerliyse null. */
    fun problem(name: String): String? = when {
        name.isBlank() -> "Ad boş olamaz"
        name == "." || name == ".." -> "Geçersiz ad"
        name.contains('/') || name.contains('\u0000') -> "Ad “/” içeremez"
        name.toByteArray(Charsets.UTF_8).size > MAX_NAME_BYTES -> "Ad çok uzun"
        else -> null
    }
}

/** İnsan okunur boyut: "1,5 MB". [binary] ise 1024 tabanlı. */
fun formatBytes(bytes: Long, binary: Boolean): String {
    if (bytes < 0) return "—"
    val unit = if (binary) 1024.0 else 1000.0
    if (bytes < unit) return "$bytes B"
    val units = arrayOf("KB", "MB", "GB", "TB", "PB", "EB")
    var v = bytes.toDouble() / unit
    var i = 0
    // 999,6 KB → "1000 KB" yazmasın diye yuvarlanmış değere bakılır.
    while (i < units.size - 1 && Math.round(v) >= unit) {
        v /= unit
        i++
    }
    val num = when {
        v >= 99.95 -> String.format(TR_LOCALE, "%.0f", v)
        v >= 9.995 -> String.format(TR_LOCALE, "%.1f", v)
        else -> String.format(TR_LOCALE, "%.2f", v).trimEnd('0').trimEnd(',', '.')
    }
    return "$num ${units[i]}"
}

/**
 * Doğal ad sıralaması (a2 < a10), Türkçe harf duyarlı. Anahtar bir kez üretilir ki
 * 10.000 dosyalık klasörde her karşılaştırmada harmanlama (collation) yapılmasın.
 */
class NameKey private constructor(private val name: String, private val parts: Array<Any>) : Comparable<NameKey> {
    override fun compareTo(other: NameKey): Int {
        val n = minOf(parts.size, other.parts.size)
        for (i in 0 until n) {
            val x = parts[i]
            val y = other.parts[i]
            val c = when {
                x is String && y is String -> compareDigits(x, y)
                x is CollationKey && y is CollationKey -> x.compareTo(y)
                x is String -> -1 // sayı metinden önce
                else -> 1
            }
            if (c != 0) return c
        }
        if (parts.size != other.parts.size) return parts.size - other.parts.size
        return name.compareTo(other.name)
    }

    companion object {
        fun collator(): Collator = Collator.getInstance(TR_LOCALE).apply { strength = Collator.SECONDARY }

        private fun isDigit(ch: Char) = ch in '0'..'9'

        fun of(name: String, collator: Collator): NameKey {
            val parts = ArrayList<Any>(4)
            var i = 0
            while (i < name.length) {
                val start = i
                val digit = isDigit(name[i])
                while (i < name.length && isDigit(name[i]) == digit) i++
                val chunk = name.substring(start, i)
                parts.add(if (digit) chunk else collator.getCollationKey(chunk))
            }
            return NameKey(name, parts.toTypedArray())
        }

        private fun compareDigits(a: String, b: String): Int {
            val ta = a.trimStart('0')
            val tb = b.trimStart('0')
            if (ta.length != tb.length) return ta.length - tb.length
            val c = ta.compareTo(tb)
            if (c != 0) return c
            return a.length - b.length
        }
    }
}

package com.alideniz.adtfiles.core

import java.io.File
import java.nio.file.Files

/** Ağaç işlemleri. Hiçbiri sembolik bağların içine girmez: bağın hedefi başka bir klasördür, bizim değildir. */
object Trees {
    fun isSymlink(f: File): Boolean =
        try { Files.isSymbolicLink(f.toPath()) } catch (_: Throwable) { false }

    /** Bağ değil, gerçek klasör. */
    fun isRealDir(f: File): Boolean = f.isDirectory && !isSymlink(f)

    /** Kopuk bağlar dahil: bu adda bir şey var mı? */
    fun present(f: File): Boolean = f.exists() || isSymlink(f)

    fun sameFile(a: File, b: File): Boolean =
        try { Files.isSameFile(a.toPath(), b.toPath()) } catch (_: Throwable) { false }

    /** [inner], [outer] ile aynı ya da onun altında mı (kanonik yollarla)? */
    fun isInside(inner: File, outer: File): Boolean {
        val i = inner.canonicalPath
        val o = outer.canonicalPath.trimEnd('/')
        return i == o || i.startsWith("$o/")
    }

    /**
     * Özyinelemeli silme. Kotlin'in deleteRecursively'si klasör bağlarını izleyip hedefin içini de
     * siler; bu, bağın yalnızca kendisini siler. Silinemeyen öğe sayısını döndürür.
     */
    fun delete(f: File, onItem: ((File) -> Unit)? = null): Int {
        var failed = 0
        if (isRealDir(f)) f.listFiles()?.forEach { failed += delete(it, onItem) }
        if (!f.delete() && present(f)) failed++
        onItem?.invoke(f)
        return failed
    }

    /** Toplam bayt (bağların içi sayılmaz). */
    fun size(f: File, isCancelled: () -> Boolean = { false }): Long {
        if (!isRealDir(f)) return f.length()
        var bytes = 0L
        val stack = ArrayDeque<File>()
        stack.addLast(f)
        while (stack.isNotEmpty() && !isCancelled()) {
            stack.removeLast().listFiles()?.forEach { c ->
                if (isRealDir(c)) stack.addLast(c) else bytes += c.length()
            }
        }
        return bytes
    }
}

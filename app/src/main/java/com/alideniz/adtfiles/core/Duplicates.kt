package com.alideniz.adtfiles.core

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.security.MessageDigest

/** İçeriği bayt bayt aynı dosyalar; en eskisi (büyük olasılıkla aslı) başta. */
class DuplicateGroup(val size: Long, val files: List<BigFile>) {
    /** Biri kalıp ötekiler silinirse açılacak yer. */
    val wasted: Long get() = size * (files.size - 1)
}

/**
 * Aynı dosyaları bulur. Önce boyut, sonra baştan ve sondan birer parça, en son dosyanın tamamı karşılaştırılır;
 * böylece on binlerce dosyada yalnızca gerçekten benzeyenler baştan sona okunur.
 */
object Duplicates {
    private const val EDGE = 32 * 1024
    /** Bundan küçükler yer kazandırmaz; listeyi doldurur. */
    const val MIN_SIZE = 16L * 1024

    fun find(
        root: File,
        minSize: Long = MIN_SIZE,
        isCancelled: () -> Boolean = { false },
        onProgress: (done: Long, total: Long) -> Unit = { _, _ -> },
    ): List<DuplicateGroup> {
        val bySize = HashMap<Long, ArrayList<BigFile>>()
        Files.walkFileTree(root.toPath(), object : SimpleFileVisitor<Path>() {
            override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                if (isCancelled()) return FileVisitResult.TERMINATE
                val name = dir.fileName?.toString().orEmpty()
                // Çöp ve gizli klasörler (uygulama önbellekleri) sayılmaz: orada silmek ya anlamsız ya risklidir.
                return if (dir != root.toPath() && name.startsWith(".")) FileVisitResult.SKIP_SUBTREE else FileVisitResult.CONTINUE
            }

            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                if (isCancelled()) return FileVisitResult.TERMINATE
                if (attrs.isRegularFile && attrs.size() >= minSize && !file.fileName.toString().startsWith(".")) {
                    bySize.getOrPut(attrs.size()) { ArrayList(1) }.add(BigFile(file.toString(), attrs.size(), attrs.lastModifiedTime().toMillis()))
                }
                return FileVisitResult.CONTINUE
            }

            override fun visitFileFailed(file: Path, exc: IOException) = FileVisitResult.CONTINUE
        })
        val suspects = bySize.values.filter { it.size > 1 }
        val total = suspects.sumOf { g -> g.sumOf { it.size } }
        var done = 0L
        val out = ArrayList<DuplicateGroup>()
        val buf = ByteArray(256 * 1024)
        for (same in suspects) {
            if (isCancelled()) return emptyList()
            val size = same[0].size
            val likely = same.groupBy { edgeHash(it) }.filterKeys { it != null }.values.filter { it.size > 1 }
            done += size * (same.size - likely.sumOf { it.size })
            onProgress(done, total)
            for (g in likely) {
                val full = if (size <= 2L * EDGE) listOf(g) else g.groupBy { f ->
                    val h = fullHash(File(f.path), size, buf, isCancelled) { n -> done += n; onProgress(done, total) }
                    if (isCancelled()) return emptyList()
                    h
                }.filterKeys { it != null }.values
                for (x in full) if (x.size > 1) out.add(DuplicateGroup(size, x.sortedBy { it.modified }))
            }
        }
        return out.sortedByDescending { it.wasted }
    }

    private fun hex(md: MessageDigest) = md.digest().joinToString("") { "%02x".format(it) }

    /** Baş ve son parçanın özeti; [2·EDGE]'den küçük dosyada dosyanın tamamıdır. Okunamazsa null. */
    private fun edgeHash(f: BigFile): String? = try {
        RandomAccessFile(f.path, "r").use { r ->
            if (r.length() != f.size) return null // biz bakarken değişti
            val md = MessageDigest.getInstance("SHA-256")
            val head = ByteArray(minOf(f.size, 2L * EDGE).toInt().let { if (f.size <= 2L * EDGE) it else EDGE })
            r.readFully(head)
            md.update(head)
            if (f.size > 2L * EDGE) {
                r.seek(f.size - EDGE)
                r.readFully(head)
                md.update(head)
            }
            hex(md)
        }
    } catch (_: IOException) {
        null
    }

    private fun fullHash(f: File, size: Long, buf: ByteArray, isCancelled: () -> Boolean, onBytes: (Long) -> Unit): String? = try {
        f.inputStream().use { s ->
            val md = MessageDigest.getInstance("SHA-256")
            var n = 0L
            while (!isCancelled()) {
                val r = s.read(buf)
                if (r < 0) break
                md.update(buf, 0, r)
                n += r
                onBytes(r.toLong())
            }
            if (n == size) hex(md) else null
        }
    } catch (_: IOException) {
        null
    }
}

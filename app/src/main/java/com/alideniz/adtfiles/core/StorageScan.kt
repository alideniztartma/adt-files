package com.alideniz.adtfiles.core

import java.io.File
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.util.PriorityQueue

/** Analizde bir klasör: [bytes] ve [files] alt klasörler dahil toplamdır. */
class DirNode(val name: String, val path: String, val parent: DirNode?) {
    var bytes = 0L
        internal set
    var files = 0
        internal set
    /** Doğrudan bu klasördeki dosyaların toplamı. */
    var ownBytes = 0L
        internal set
    var children: List<DirNode> = emptyList()
        internal set
}

data class BigFile(val path: String, val size: Long, val modified: Long) {
    val name: String get() = path.substringAfterLast('/')
}

class KindUsage<K>(val kind: K, val bytes: Long, val count: Int, val largest: List<BigFile>)

class StorageReport<K>(
    val root: DirNode,
    /** Büyükten küçüğe türler. */
    val kinds: List<KindUsage<K>>,
    val largest: List<BigFile>,
    val trashBytes: Long,
    /** Okunamayan klasör sayısı (ör. Android/data). */
    val unreadable: Int,
)

/** Bir klasörü tek geçişte tarar. Bağların içine girmez, okuyamadığı yeri atlar. */
object StorageScan {
    const val TOP = 200

    private class Acc {
        var bytes = 0L
        var count = 0
        val top = PriorityQueue<BigFile>(16, compareBy { it.size })
    }

    private fun PriorityQueue<BigFile>.offerTop(f: () -> BigFile, size: Long) {
        if (this.size < TOP) add(f())
        else if ((peek()?.size ?: 0L) < size) { poll(); add(f()) }
    }

    fun <K> scan(
        root: File,
        kindOf: (String) -> K,
        isCancelled: () -> Boolean = { false },
        onProgress: (files: Int, bytes: Long) -> Unit = { _, _ -> },
    ): StorageReport<K> {
        val rootNode = DirNode(root.name, root.path, null)
        var current: DirNode? = null
        val kids = HashMap<DirNode, ArrayList<DirNode>>()
        val accs = HashMap<K, Acc>()
        val all = PriorityQueue<BigFile>(64, compareBy { it.size })
        var trash = 0L
        var trashDepth = 0
        var unreadable = 0
        var files = 0
        var bytes = 0L

        Files.walkFileTree(root.toPath(), object : SimpleFileVisitor<Path>() {
            override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                if (isCancelled()) return FileVisitResult.TERMINATE
                val cur = current
                if (cur == null) {
                    current = rootNode
                    return FileVisitResult.CONTINUE
                }
                val name = dir.fileName.toString()
                if (trashDepth > 0 || name == TrashBin.DIR_NAME) {
                    trashDepth++
                    return FileVisitResult.CONTINUE
                }
                val node = DirNode(name, cur.path + "/" + name, cur)
                kids.getOrPut(cur) { ArrayList() }.add(node)
                current = node
                return FileVisitResult.CONTINUE
            }

            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                if (isCancelled()) return FileVisitResult.TERMINATE
                if (!attrs.isRegularFile) return FileVisitResult.CONTINUE
                val size = attrs.size()
                if (trashDepth > 0) {
                    trash += size
                    return FileVisitResult.CONTINUE
                }
                val node = current ?: return FileVisitResult.CONTINUE
                node.ownBytes += size
                node.bytes += size
                node.files++
                files++
                bytes += size
                val name = file.fileName.toString()
                val make = { BigFile(node.path + "/" + name, size, attrs.lastModifiedTime().toMillis()) }
                all.offerTop(make, size)
                val acc = accs.getOrPut(kindOf(name)) { Acc() }
                acc.bytes += size
                acc.count++
                acc.top.offerTop(make, size)
                if (files % 256 == 0) onProgress(files, bytes)
                return FileVisitResult.CONTINUE
            }

            override fun visitFileFailed(file: Path, exc: IOException): FileVisitResult {
                unreadable++
                return FileVisitResult.CONTINUE
            }

            override fun postVisitDirectory(dir: Path, exc: IOException?): FileVisitResult {
                if (trashDepth > 0) {
                    trashDepth--
                    return FileVisitResult.CONTINUE
                }
                val node = current ?: return FileVisitResult.CONTINUE
                node.children = kids.remove(node)?.sortedByDescending { it.bytes } ?: emptyList()
                node.parent?.let { p ->
                    p.bytes += node.bytes
                    p.files += node.files
                    current = p
                }
                return FileVisitResult.CONTINUE
            }
        })
        onProgress(files, bytes)
        fun PriorityQueue<BigFile>.desc() = sortedByDescending { it.size }
        return StorageReport(
            root = rootNode,
            kinds = accs.map { (k, a) -> KindUsage(k, a.bytes, a.count, a.top.desc()) }.sortedByDescending { it.bytes },
            largest = all.desc(),
            trashBytes = trash,
            unreadable = unreadable,
        )
    }
}

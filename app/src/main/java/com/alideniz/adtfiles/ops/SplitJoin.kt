package com.alideniz.adtfiles.ops

import com.alideniz.adtfiles.archive.Volumes
import com.alideniz.adtfiles.core.Names
import com.alideniz.adtfiles.core.Space
import com.alideniz.adtfiles.core.TempFiles
import com.alideniz.adtfiles.core.Trees
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException

/** Büyük dosyayı "ad.001, ad.002…" parçalarına böler ve geri birleştirir (7-Zip ve "copy /b" ile uyumlu). */
object SplitJoin {
    private const val BUFFER = 256 * 1024
    const val MAX_PARTS = 999

    /** Asıl dosyaya dokunmaz. Parçaların hepsi yazılmadan hiçbiri görünmez. İlk parçayı döndürür. */
    fun split(source: File, partSize: Long, ctx: TaskContext): File {
        val total = source.length()
        if (partSize <= 0 || total <= partSize) throw IOException("Dosya zaten bu boyuttan küçük")
        val count = (total + partSize - 1) / partSize
        if (count > MAX_PARTS) throw IOException("$count parça olurdu; en çok $MAX_PARTS. Daha büyük bir parça boyutu seç")
        val dir = source.absoluteFile.parentFile ?: throw IOException("Geçersiz konum")
        fun part(i: Int) = File(dir, source.name + "." + (i + 1).toString().padStart(3, '0'))
        for (i in 0 until count.toInt()) if (Trees.present(part(i))) throw IOException("“${part(i).name}” zaten var; önce onu taşı ya da sil")
        Space.require(dir, total, Space.RESERVE)
        val tmps = ArrayList<File>()
        val placed = ArrayList<File>()
        try {
            val buf = ByteArray(BUFFER)
            var done = 0L
            FileInputStream(source).use { input ->
                for (i in 0 until count.toInt()) {
                    val want = minOf(partSize, total - i * partSize)
                    val tmp = TempFiles.create(dir).also { tmps.add(it) }
                    var left = want
                    FileOutputStream(tmp).use { out ->
                        while (left > 0) {
                            ctx.ensureActive()
                            val n = input.read(buf, 0, minOf(left, buf.size.toLong()).toInt())
                            if (n < 0) throw IOException("Dosya bölünürken kısaldı")
                            out.write(buf, 0, n)
                            left -= n
                            done += n
                            ctx.progress(done, total, part(i).name)
                        }
                    }
                    if (tmp.length() != want) throw IOException("Parça doğrulanamadı: ${part(i).name}")
                }
                if (input.read() >= 0) throw IOException("Dosya bölünürken büyüdü")
            }
            tmps.forEachIndexed { i, t ->
                CopyEngine.moveOver(t, part(i))
                TempFiles.placed(t)
                placed.add(part(i))
            }
        } catch (e: Throwable) {
            tmps.forEach { TempFiles.release(it) }
            placed.forEach { it.delete() }
            throw e
        }
        return part(0)
    }

    /** Parçalardan birinin yolu yeter. Parçalara dokunmaz; oluşan dosyayı döndürür. */
    fun join(anyPart: File, ctx: TaskContext): File {
        val first = File(Volumes.firstVolume(anyPart.path))
        if (!first.name.endsWith(".001")) throw IOException("İlk parça (.001) bulunamadı")
        Volumes.missingPart(first.path)?.let { throw IOException("Eksik parça: “$it” bulunamadı") }
        val parts = Volumes.numberedParts(first.path)
        if (parts.size < 2) throw IOException("Birleştirilecek başka parça yok")
        val dir = first.absoluteFile.parentFile ?: throw IOException("Geçersiz konum")
        val total = parts.sumOf { it.length() }
        // Son parça dışındakiler eşit boyda olmalı; değilse biri yarım inmiştir.
        val size = parts[0].length()
        parts.dropLast(1).firstOrNull { it.length() != size }?.let { throw IOException("“${it.name}” ötekilerden farklı boyda; yarım inmiş olabilir") }
        if (parts.last().length() > size) throw IOException("“${parts.last().name}” ötekilerden büyük; parçalar aynı dosyaya ait olmayabilir")
        Space.require(dir, total, Space.RESERVE)
        val target = File(dir, Names.unique(first.name.removeSuffix(".001"), false) { Trees.present(File(dir, it)) })
        val tmp = TempFiles.create(dir)
        try {
            val buf = ByteArray(BUFFER)
            var done = 0L
            FileOutputStream(tmp).use { out ->
                for (p in parts) FileInputStream(p).use { input ->
                    while (true) {
                        ctx.ensureActive()
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        ctx.progress(done, total, p.name)
                    }
                }
            }
            if (done != total || tmp.length() != total) throw IOException("Birleştirme doğrulanamadı")
            CopyEngine.moveOver(tmp, target)
            TempFiles.placed(tmp)
        } finally {
            TempFiles.release(tmp)
        }
        return target
    }
}

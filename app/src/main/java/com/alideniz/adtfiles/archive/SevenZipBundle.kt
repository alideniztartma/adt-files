package com.alideniz.adtfiles.archive

import com.alideniz.adtfiles.core.Names
import com.alideniz.adtfiles.ops.TaskContext
import net.sf.sevenzipjbinding.ICryptoGetTextPassword
import net.sf.sevenzipjbinding.IOutCreateCallback
import net.sf.sevenzipjbinding.IOutItem7z
import net.sf.sevenzipjbinding.ISequentialInStream
import net.sf.sevenzipjbinding.SevenZip
import net.sf.sevenzipjbinding.SevenZipException
import net.sf.sevenzipjbinding.impl.OutItemFactory
import java.io.Closeable
import java.io.FileInputStream
import java.io.IOException
import java.util.Date
import java.util.zip.CRC32

/**
 * Çok dosyalı katı 7z'yi hızlı oluşturur.
 *
 * 7-Zip'in Android köprüsü, okunan HER dosya için sözlük boyunda (10-25 MB) yeni bir dizi ayırıyor; 10.000 küçük
 * dosyada iki dakika yalnızca buna gidiyordu. Burada dosyalar bloklar hâlinde uç uca eklenip 7-Zip'e birkaç uzun
 * akış olarak verilir, sonra dizin gerçek dosyaları anlatacak şekilde yeniden yazılır. Çıkan arşiv sıradan bir
 * katı 7z'dir; blokların sınırlı olması tek dosyayı açmayı da hızlandırır.
 */
internal object SevenZipBundle {
    private const val MB = 1024L * 1024

    /** Bundan büyük bloklar açarken bekletir, küçükleri sıkıştırmayı düşürür. */
    private fun blockSize(level: Int): Long = when {
        level <= 3 -> 32 * MB
        level <= 5 -> 64 * MB
        else -> 192 * MB
    }

    fun suits(items: List<SourceItem>, opts: CompressOptions): Boolean =
        opts.solid && items.count { !it.isDir && it.size > 0 } > 1

    /** Benzer dosyalar yan yana gelsin diye uzantıya göre sıralanıp bloklara bölünür. */
    fun plan(items: List<SourceItem>, limit: Long): List<List<SourceItem>> {
        val files = items.filter { !it.isDir && it.size > 0 }.sortedWith(compareBy({ Names.extOf(it.file.name) }, { it.entryPath }))
        val blocks = ArrayList<List<SourceItem>>()
        var cur = ArrayList<SourceItem>()
        var bytes = 0L
        for (f in files) {
            if (cur.isNotEmpty() && bytes + f.size > limit) {
                blocks.add(cur)
                cur = ArrayList()
                bytes = 0
            }
            cur.add(f)
            bytes += f.size
        }
        if (cur.isNotEmpty()) blocks.add(cur)
        return blocks
    }

    /** Bir bloğun dosyalarını uç uca okur; her birinin sağlamasını hesaplar, boyutu değişen dosyada durur. */
    private class BlockStream(private val files: List<Pair<SourceItem, BundleFile>>, private val ctx: TaskContext, private val onFile: (String) -> Unit) :
        ISequentialInStream, Closeable {
        private var i = -1
        private var input: FileInputStream? = null
        private var left = 0L
        private val crc = CRC32()

        private fun next(): Boolean {
            if (++i >= files.size) return false
            val s = files[i].first
            input = FileInputStream(s.file)
            left = s.size
            crc.reset()
            onFile(s.file.name)
            return true
        }

        override fun read(data: ByteArray): Int {
            var n = 0
            try {
                // Dizi ne kadar doldurulursa o kadar az çağrı: her çağrı yeni bir büyük dizi demek.
                while (n < data.size) {
                    if (ctx.isCancelled) throw SevenZipException("İptal edildi")
                    if (input == null && !next()) break
                    val s = files[i]
                    val r = input!!.read(data, n, minOf(left, (data.size - n).toLong(), 1024L * 1024).toInt())
                    if (r <= 0) throw IOException("“${s.first.file.name}” bu sırada değişti")
                    crc.update(data, n, r)
                    n += r
                    left -= r
                    if (left == 0L) {
                        if (input!!.read() >= 0) throw IOException("“${s.first.file.name}” bu sırada değişti")
                        s.second.crc = crc.value
                        close()
                    }
                }
            } catch (e: SevenZipException) {
                throw e
            } catch (e: IOException) {
                throw SevenZipException(e.message ?: "Okunamadı", e)
            }
            return n
        }

        override fun close() {
            closeQuietly(input)
            input = null
        }
    }

    private class Callback(
        private val blocks: List<List<Pair<SourceItem, BundleFile>>>, private val password: String?, private val ctx: TaskContext,
    ) : IOutCreateCallback<IOutItem7z>, ICryptoGetTextPassword {
        private var total = 0L
        private var name = ""
        private var stream: BlockStream? = null

        override fun setTotal(total: Long) { this.total = total }

        override fun setCompleted(complete: Long) {
            if (ctx.isCancelled) throw SevenZipException("İptal edildi")
            ctx.progress(complete, total, name)
        }

        override fun setOperationResult(operationResultOk: Boolean) = close()

        override fun getItemInformation(index: Int, outItemFactory: OutItemFactory<IOutItem7z>): IOutItem7z =
            outItemFactory.createOutItem().also {
                it.setPropertyPath(index.toString())
                it.setPropertyIsDir(false)
                it.setPropertyLastModificationTime(Date())
                it.setDataSize(blocks[index].sumOf { f -> f.first.size })
            }

        override fun getStream(index: Int): ISequentialInStream {
            if (ctx.isCancelled) throw SevenZipException("İptal edildi")
            close()
            return BlockStream(blocks[index], ctx) { name = it }.also { stream = it }
        }

        override fun cryptoGetTextPassword(): String? = password

        fun close() {
            closeQuietly(stream)
            stream = null
        }
    }

    /** [out] açık ve boş; yazma bitince içinde tam bir 7z bulunur. */
    fun create(items: List<SourceItem>, out: VolumedOutStream, opts: CompressOptions, level: Int, password: String?, ctx: TaskContext) {
        val blocks = plan(items, blockSize(level)).map { b -> b.map { it to BundleFile(it.entryPath, false, it.size, time(it)) } }
        val empties = items.filter { it.isDir || it.size == 0L }.map { BundleFile(it.entryPath, it.isDir, 0, time(it)) }
        val arc = SevenZip.openOutArchive7z()
        val cb = Callback(blocks, password, ctx)
        try {
            arc.setLevel(level)
            arc.setSolid(false) // her öğe zaten bir blok
            if (opts.threads > 0) arc.setThreadCount(opts.threads)
            arc.createArchive(out, blocks.size, cb)
        } finally {
            cb.close()
            closeQuietly(arc)
        }
        ctx.ensureActive()
        out.apply(
            SevenZipHeader.rebuild(out::readAt, blocks.map { b -> b.map { it.second } }, empties, password?.takeIf { opts.encryptNames }),
        )
    }

    private fun time(s: SourceItem) = if (s.modified > 0) s.modified else System.currentTimeMillis()
}

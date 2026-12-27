package com.alideniz.adtfiles.archive

import net.sf.sevenzipjbinding.IArchiveOpenCallback
import net.sf.sevenzipjbinding.IArchiveOpenVolumeCallback
import net.sf.sevenzipjbinding.ICryptoGetTextPassword
import net.sf.sevenzipjbinding.IInStream
import net.sf.sevenzipjbinding.IOutStream
import net.sf.sevenzipjbinding.ISeekableStream
import net.sf.sevenzipjbinding.PropID
import net.sf.sevenzipjbinding.SevenZipException
import net.sf.sevenzipjbinding.impl.RandomAccessFileInStream
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

/*
 * Çok ciltli (parçalı) arşivler için akışlar ve ad yardımcıları.
 */

internal object Volumes {
    private val numExt = Regex("""^(.*)\.(\d{3})$""")
    private val partRar = Regex("""^(.*)\.part(\d+)\.rar$""", RegexOption.IGNORE_CASE)
    private val rNN = Regex("""^(.*)\.r(\d{2,3})$""", RegexOption.IGNORE_CASE)
    private val zNN = Regex("""^(.*)\.z(\d{2,3})$""", RegexOption.IGNORE_CASE)

    /** ".001", ".002"… biçiminde düz bölünmüş parça mı? */
    fun isNumberedPart(name: String): Boolean = numExt.matches(name)

    fun isRarVolumeName(name: String): Boolean = partRar.matches(name) || rNN.matches(name)

    fun isZipPartName(name: String): Boolean = zNN.matches(name)

    /** Herhangi bir parçadan ilk parçanın yolunu bulur. Parça değilse aynı yolu döner. */
    fun firstVolume(path: String): String {
        val f = File(path)
        val dir = f.parentFile
        val name = f.name
        numExt.matchEntire(name)?.let { m ->
            val first = File(dir, m.groupValues[1] + ".001")
            return if (first.exists()) first.path else path
        }
        partRar.matchEntire(name)?.let { m ->
            val digits = m.groupValues[2].length
            val first = File(dir, m.groupValues[1] + ".part" + "1".padStart(digits, '0') + ".rar")
            return if (first.exists()) first.path else path
        }
        rNN.matchEntire(name)?.let { m ->
            val first = File(dir, m.groupValues[1] + ".rar")
            return if (first.exists()) first.path else path
        }
        zNN.matchEntire(name)?.let { m ->
            val first = File(dir, m.groupValues[1] + ".zip")
            return if (first.exists()) first.path else path
        }
        return path
    }

    /** ".001" ile başlayan ardışık parçaların listesi. */
    fun numberedParts(firstPath: String): List<File> {
        val f = File(firstPath)
        val m = numExt.matchEntire(f.name) ?: return listOf(f)
        val base = m.groupValues[1]
        val list = ArrayList<File>()
        var i = 1
        while (true) {
            val p = File(f.parentFile, base + "." + i.toString().padStart(3, '0'))
            if (!p.exists()) break
            list.add(p)
            i++
        }
        if (list.isEmpty()) list.add(f)
        return list
    }

    /** Ortadan eksik parça varsa adı (ör. "arşiv.7z.003"): birleştirilip bozuk dosya çıkarılmasın. */
    fun missingPart(firstPath: String): String? {
        val f = File(firstPath)
        val base = numExt.matchEntire(f.name)?.groupValues?.get(1) ?: return null
        val have = f.absoluteFile.parentFile?.list().orEmpty()
            .mapNotNull { n -> numExt.matchEntire(n)?.takeIf { it.groupValues[1] == base }?.groupValues?.get(2)?.toIntOrNull() }.toHashSet()
        val last = have.maxOrNull() ?: return null
        return (1..last).firstOrNull { it !in have }?.let { base + "." + it.toString().padStart(3, '0') }
    }

    /** Bölünmüş zip (zip4j/WinZip): "x.zip" yanında "x.z01" var mı? */
    fun isSplitZip(path: String): Boolean {
        val f = File(path)
        if (!f.name.lowercase().endsWith(".zip")) return false
        val base = f.name.substring(0, f.name.length - 4)
        return File(f.parentFile, "$base.z01").exists() || File(f.parentFile, "$base.Z01").exists()
    }

    /** Arşive ait tüm cilt dosyaları (silme için). */
    fun allVolumeFiles(path: String): List<File> {
        val first = File(firstVolume(path))
        val name = first.name
        val dir = first.parentFile
        numExt.matchEntire(name)?.let { return numberedParts(first.path) }
        partRar.matchEntire(name)?.let { m ->
            val base = m.groupValues[1]
            val rx = Regex("^" + Regex.escape(base) + """\.part\d+\.rar$""", RegexOption.IGNORE_CASE)
            return dir?.listFiles()?.filter { rx.matches(it.name) } ?: listOf(first)
        }
        val lower = name.lowercase()
        if (lower.endsWith(".rar") || lower.endsWith(".zip")) {
            val base = name.substring(0, name.length - 4)
            val letter = if (lower.endsWith(".rar")) "r" else "z"
            val rx = Regex("^" + Regex.escape(base) + """\.""" + letter + """\d{2,3}$""", RegexOption.IGNORE_CASE)
            val extra = dir?.listFiles()?.filter { rx.matches(it.name) } ?: emptyList()
            return listOf(first) + extra
        }
        return listOf(first)
    }
}

/** Birden çok dosyayı tek, aranabilir akış gibi gösterir (.001, .002…). */
internal class MultiPartInStream(files: List<File>) : IInStream, Closeable {
    private val rafs: List<RandomAccessFile> = files.map { RandomAccessFile(it, "r") }
    private val starts = LongArray(rafs.size)
    private val total: Long
    private var pos = 0L

    init {
        var acc = 0L
        for (i in rafs.indices) {
            starts[i] = acc
            acc += rafs[i].length()
        }
        total = acc
    }

    @Synchronized
    override fun seek(offset: Long, seekOrigin: Int): Long {
        val np = when (seekOrigin) {
            ISeekableStream.SEEK_SET -> offset
            ISeekableStream.SEEK_CUR -> pos + offset
            ISeekableStream.SEEK_END -> total + offset
            else -> throw SevenZipException("Geçersiz seek kökeni: $seekOrigin")
        }
        if (np < 0) throw SevenZipException("Negatif konum")
        pos = np
        return pos
    }

    @Synchronized
    override fun read(data: ByteArray): Int {
        if (data.isEmpty() || pos >= total) return 0
        var idx = rafs.size - 1
        for (i in rafs.indices) {
            if (pos < starts[i] + rafs[i].length()) { idx = i; break }
        }
        val raf = rafs[idx]
        val local = pos - starts[idx]
        val avail = (raf.length() - local).coerceAtMost(data.size.toLong()).toInt()
        if (avail <= 0) return 0
        try {
            raf.seek(local)
            val n = raf.read(data, 0, avail)
            if (n <= 0) return 0
            pos += n
            return n
        } catch (e: IOException) {
            throw SevenZipException("Parça okunamadı", e)
        }
    }

    override fun close() {
        for (r in rafs) closeQuietly(r)
    }
}

/**
 * Aranabilir 7z çıkış akışı: [split] ise parçalara bölünür ("<base>.001", "<base>.002"…), değilse tek dosyadır.
 * 7z biçimi sonunda başa dönüp başlığı yazdığı için seek desteği şarttır.
 */
internal class VolumedOutStream private constructor(private val basePath: String, private val volumeSize: Long, private val split: Boolean) :
    IOutStream, Closeable {
    constructor(basePath: String, volumeSize: Long) : this(basePath, volumeSize, true)
    constructor(file: File) : this(file.path, Long.MAX_VALUE, false)

    private val vols = ArrayList<RandomAccessFile?>()
    private var pos = 0L
    private var length = 0L

    init {
        require(volumeSize > 0)
    }

    fun volumeFile(i: Int): File = if (!split) File(basePath) else File(basePath + "." + (i + 1).toString().padStart(3, '0'))

    private fun vol(i: Int): RandomAccessFile {
        while (vols.size <= i) vols.add(null)
        var r = vols[i]
        if (r == null) {
            r = RandomAccessFile(volumeFile(i), "rw")
            vols[i] = r
        }
        return r
    }

    /** Yazılmış bir yeri geri okur (konumu değiştirmez). */
    @Synchronized
    fun readAt(at: Long, len: Int): ByteArray {
        if (at < 0 || len < 0 || at + len > length) throw IOException("Arşivin sonu beklenmedik yerde")
        val out = ByteArray(len)
        var n = 0
        while (n < len) {
            val p = at + n
            val r = vol((p / volumeSize).toInt())
            val local = p % volumeSize
            val part = minOf((len - n).toLong(), volumeSize - local).toInt()
            r.seek(local)
            r.readFully(out, n, part)
            n += part
        }
        return out
    }

    @Synchronized
    override fun write(data: ByteArray): Int {
        var off = 0
        try {
            while (off < data.size) {
                val vi = (pos / volumeSize).toInt()
                val local = pos % volumeSize
                val n = minOf((data.size - off).toLong(), volumeSize - local).toInt()
                val r = vol(vi)
                r.seek(local)
                r.write(data, off, n)
                off += n
                pos += n
                if (pos > length) length = pos
            }
        } catch (e: IOException) {
            throw SevenZipException("Parça yazılamadı", e)
        }
        return data.size
    }

    @Synchronized
    override fun seek(offset: Long, seekOrigin: Int): Long {
        val np = when (seekOrigin) {
            ISeekableStream.SEEK_SET -> offset
            ISeekableStream.SEEK_CUR -> pos + offset
            ISeekableStream.SEEK_END -> length + offset
            else -> throw SevenZipException("Geçersiz seek kökeni: $seekOrigin")
        }
        if (np < 0) throw SevenZipException("Negatif konum")
        pos = np
        return pos
    }

    @Synchronized
    override fun setSize(newSize: Long) {
        try {
            length = newSize
            val lastIdx = if (newSize == 0L) 0 else ((newSize - 1) / volumeSize).toInt()
            for (i in vols.indices.reversed()) {
                if (i > lastIdx) {
                    closeQuietly(vols[i])
                    vols[i] = null
                    volumeFile(i).delete()
                }
            }
            vol(lastIdx).setLength(newSize - lastIdx.toLong() * volumeSize)
        } catch (e: IOException) {
            throw SevenZipException("Parça boyutu ayarlanamadı", e)
        }
    }

    /** Dizini yenisiyle değiştirir. */
    fun apply(p: SevenZipHeader.Patch) {
        setSize(p.at)
        seek(p.at, ISeekableStream.SEEK_SET)
        write(p.tail)
        seek(0, ISeekableStream.SEEK_SET)
        write(p.signature)
    }

    override fun close() {
        for (r in vols) closeQuietly(r)
    }

    companion object {
        /** Bitmiş, tek parça bir 7z'yi dizinini değiştirmek üzere açar. */
        fun existing(file: File): VolumedOutStream = VolumedOutStream(file).also { it.length = file.length() }
    }
}

/**
 * 7-Zip açma geri çağrısı: çok ciltli RAR vb. için sonraki cilt dosyalarını verir,
 * başlık şifreliyse parolayı verir ve parola istenip istenmediğini kaydeder.
 */
internal class OpenCallback(
    private val firstPath: String,
    private val password: String?,
    /**
     * 7-Zip'e bildirilecek ad (PropID.NAME). ".001" parçaları zaten [MultiPartInStream] ile birleştirildiğinden
     * burada uzantısız ad verilir; aksi halde biçim taramasında 7z'den önce kayıtlı "Split" işleyicisi adı
     * ".001" görüp arşivi tek girdili (ve parçaları iki kez sayan) bölünmüş dosya olarak açar.
     */
    private val reportedName: String = firstPath,
) : IArchiveOpenCallback, IArchiveOpenVolumeCallback, ICryptoGetTextPassword, Closeable {
    @Volatile
    var passwordAsked = false
        private set
    private val opened = HashMap<String, RandomAccessFile>()

    override fun setTotal(files: Long?, bytes: Long?) {}
    override fun setCompleted(files: Long?, bytes: Long?) {}

    override fun getProperty(propID: PropID?): Any? =
        if (propID == PropID.NAME) reportedName else null

    override fun getStream(filename: String?): IInStream? {
        if (filename == null) return null
        try {
            val f = if (File(filename).isAbsolute) File(filename) else File(File(firstPath).parentFile, filename)
            val key = f.absolutePath
            val existing = opened[key]
            if (existing != null) {
                existing.seek(0)
                return RandomAccessFileInStream(existing)
            }
            if (!f.exists()) return null
            val raf = RandomAccessFile(f, "r")
            opened[key] = raf
            return RandomAccessFileInStream(raf)
        } catch (e: IOException) {
            return null
        }
    }

    override fun cryptoGetTextPassword(): String {
        passwordAsked = true
        return password ?: ""
    }

    override fun close() {
        for (r in opened.values) closeQuietly(r)
        opened.clear()
    }
}

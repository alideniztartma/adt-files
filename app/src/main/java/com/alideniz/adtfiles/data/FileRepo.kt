package com.alideniz.adtfiles.data

import android.content.Context
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.os.storage.StorageManager
import android.webkit.MimeTypeMap
import com.alideniz.adtfiles.core.NameKey
import com.alideniz.adtfiles.core.Names
import com.alideniz.adtfiles.core.TempFiles
import com.alideniz.adtfiles.core.TrashBin
import com.alideniz.adtfiles.core.Trees
import com.alideniz.adtfiles.core.formatBytes
import com.alideniz.adtfiles.ui.components.foldForSearch
import com.alideniz.adtfiles.ui.components.queryWords
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale

/** Klasör istatistiği: içindeki dosya ve alt klasör sayısı (kök hariç) ve toplam bayt. */
data class DirStats(val files: Int, val dirs: Int, val bytes: Long)

/** Dosya sistemi okuma yardımcıları: listeleme, sıralama, türler, birimler, arama. */
object FileRepo {
    private lateinit var appContext: Context

    private val TR: Locale = Locale.forLanguageTag("tr-TR")

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    // ------------------------------------------------------------------ uzantı / tür / mime

    /** "a.tar.gz" → "tar.gz", "b.TXT" → "txt", ".bashrc" → "", "x" → "". */
    fun extOf(name: String): String = Names.extOf(name)

    private fun hs(vararg s: String): Set<String> = s.toHashSet()

    private val ARCHIVE = hs(
        "7z", "zip", "zipx", "rar", "tar", "gz", "tgz", "bz2", "tbz", "tbz2", "xz", "txz", "lzma", "tlz", "lz4", "zst",
        "tzst", "z", "taz", "lz", "lzh", "lha", "arj", "cab", "iso", "img", "wim", "swm", "dmg", "cpio", "rpm", "deb",
        "xar", "jar", "war", "ear", "cbz", "cbr", "cb7", "cbt", "udf", "vhd", "vhdx", "squashfs", "hfs", "ar", "a",
        "nsis", "msi",
    )
    private val APK = hs("apk", "apks", "xapk", "apkm")
    private val IMAGE = hs(
        "jpg", "jpeg", "jpe", "png", "gif", "webp", "bmp", "heic", "heif", "svg", "ico", "avif", "tif", "tiff",
        "dng", "cr2", "nef", "arw", "raf", "orf", "rw2", "psd", "jfif",
    )
    private val VIDEO = hs(
        "mp4", "mkv", "webm", "avi", "mov", "3gp", "3g2", "m4v", "flv", "wmv", "ts", "mts", "m2ts", "mpeg", "mpg",
        "vob", "ogv", "rmvb", "rm", "asf", "divx",
    )
    private val AUDIO = hs(
        "mp3", "m4a", "aac", "flac", "wav", "ogg", "oga", "opus", "wma", "amr", "mid", "midi", "ape", "aiff", "aif",
        "m4b", "mka", "wv", "dsf", "dff", "ac3", "mp2", "3ga", "awb",
    )
    private val TEXT = hs(
        "txt", "log", "md", "markdown", "ini", "cfg", "conf", "srt", "ass", "ssa", "vtt", "sub", "nfo", "properties",
        "rst", "readme", "diff", "patch", "env", "lst", "m3u", "m3u8", "pls", "cue",
    )
    private val CODE = hs(
        "kt", "kts", "java", "c", "cc", "cpp", "cxx", "h", "hpp", "hh", "py", "js", "mjs", "cjs", "jsx", "tsx",
        "json", "xml", "html", "htm", "xhtml", "css", "scss", "sass", "less", "sh", "bash", "zsh", "bat", "cmd", "ps1",
        "yml", "yaml", "toml", "gradle", "go", "rs", "rb", "php", "swift", "sql", "lua", "dart", "smali", "cs", "vue",
        "pl", "r", "scala", "groovy", "m", "mm", "asm", "s", "makefile", "cmake", "proto", "svelte", "ino", "vb",
    )
    private val DOC = hs("doc", "docx", "odt", "rtf", "pages", "wps", "dot", "dotx", "docm")
    private val SHEET = hs("xls", "xlsx", "xlsm", "ods", "csv", "tsv", "numbers")
    private val SLIDE = hs("ppt", "pptx", "pps", "ppsx", "odp", "key")
    private val FONT = hs("ttf", "otf", "woff", "woff2", "ttc", "fon", "pfb")
    private val EBOOK = hs("epub", "mobi", "azw", "azw3", "fb2", "djvu", "djv", "chm", "lit")

    private val PART_RE = Regex("(\\d{3}|r\\d{2}|z\\d{2})")

    fun kindOf(name: String, isDir: Boolean): FileKind {
        if (isDir) return FileKind.FOLDER
        val ext = extOf(name)
        if (ext.isEmpty()) return FileKind.OTHER
        if (ext.startsWith("tar.")) return FileKind.ARCHIVE
        return when (ext) {
            in APK -> FileKind.APK
            in ARCHIVE -> FileKind.ARCHIVE
            in IMAGE -> FileKind.IMAGE
            in VIDEO -> FileKind.VIDEO
            in AUDIO -> FileKind.AUDIO
            "pdf" -> FileKind.PDF
            in TEXT -> FileKind.TEXT
            in CODE -> FileKind.CODE
            in DOC -> FileKind.DOC
            in SHEET -> FileKind.SHEET
            in SLIDE -> FileKind.SLIDE
            in FONT -> FileKind.FONT
            in EBOOK -> FileKind.EBOOK
            else -> if (PART_RE.matches(ext)) FileKind.ARCHIVE else FileKind.OTHER
        }
    }

    private val EXTRA_MIME = mapOf(
        "7z" to "application/x-7z-compressed",
        "rar" to "application/vnd.rar",
        "zip" to "application/zip",
        "zipx" to "application/zip",
        "tar" to "application/x-tar",
        "gz" to "application/gzip",
        "tgz" to "application/gzip",
        "bz2" to "application/x-bzip2",
        "xz" to "application/x-xz",
        "lzma" to "application/x-lzma",
        "zst" to "application/zstd",
        "lz4" to "application/x-lz4",
        "iso" to "application/x-iso9660-image",
        "cab" to "application/vnd.ms-cab-compressed",
        "apk" to "application/vnd.android.package-archive",
        "apks" to "application/octet-stream",
        "xapk" to "application/octet-stream",
        "apkm" to "application/octet-stream",
        "md" to "text/markdown",
        "markdown" to "text/markdown",
        "log" to "text/plain",
        "ini" to "text/plain",
        "cfg" to "text/plain",
        "conf" to "text/plain",
        "srt" to "application/x-subrip",
        "json" to "application/json",
        "xml" to "text/xml",
        "csv" to "text/csv",
        "kt" to "text/plain",
        "kts" to "text/plain",
        "java" to "text/plain",
        "py" to "text/plain",
        "sh" to "text/plain",
        "yml" to "text/plain",
        "yaml" to "text/plain",
        "toml" to "text/plain",
        "gradle" to "text/plain",
        "properties" to "text/plain",
        "smali" to "text/plain",
        "js" to "text/javascript",
        "css" to "text/css",
        "html" to "text/html",
        "htm" to "text/html",
        "svg" to "image/svg+xml",
        "webp" to "image/webp",
        "heic" to "image/heic",
        "heif" to "image/heif",
        "avif" to "image/avif",
        "mkv" to "video/x-matroska",
        "webm" to "video/webm",
        "ts" to "video/mp2t",
        "opus" to "audio/ogg",
        "flac" to "audio/flac",
        "m4a" to "audio/mp4",
        "epub" to "application/epub+zip",
        "ttf" to "font/ttf",
        "otf" to "font/otf",
        "pdf" to "application/pdf",
    )

    /** Dosya yolundan MIME türü; bilinmiyorsa joker tür (her şey). */
    fun mimeOf(path: String): String {
        val name = path.substringAfterLast('/')
        val ext = extOf(name)
        if (ext.isEmpty()) return "*/*"
        if (ext.startsWith("tar.")) {
            return when (ext) {
                "tar.gz" -> "application/gzip"
                "tar.bz2" -> "application/x-bzip2"
                "tar.xz" -> "application/x-xz"
                "tar.zst" -> "application/zstd"
                else -> "application/x-tar"
            }
        }
        EXTRA_MIME[ext]?.let { return it }
        val fromMap = runCatching { MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) }.getOrNull()
        if (!fromMap.isNullOrEmpty()) return fromMap
        return when (kindOf(name, false)) {
            FileKind.TEXT, FileKind.CODE -> "text/plain"
            else -> "*/*"
        }
    }

    // ------------------------------------------------------------------ listeleme

    fun toItem(file: File, countChildren: Boolean = false): FileItem {
        val path = file.toPath()
        // Tek sistem çağrısıyla tür, boyut ve tarih: File.isDirectory + length + lastModified ayrı ayrı
        // sorulduğunda 10.000 dosyalık klasör saniyeler sürüyordu.
        var attrs = readAttrs(path, LinkOption.NOFOLLOW_LINKS)
        val link = attrs?.isSymbolicLink == true
        if (link) attrs = readAttrs(path) ?: attrs
        val isDir = attrs?.isDirectory == true
        val name = file.name.ifEmpty { file.path }
        return FileItem(
            path = file.absolutePath,
            name = name,
            isDir = isDir,
            size = if (isDir) 0L else attrs?.size() ?: 0L,
            modified = attrs?.lastModifiedTime()?.toMillis() ?: 0L,
            hidden = name.startsWith("."),
            childCount = if (isDir && countChildren) childCount(file.path) else -1,
            kind = kindOf(name, isDir),
            ext = if (isDir) "" else extOf(name),
            isSymlink = link,
        )
    }

    private fun readAttrs(p: Path, vararg opts: LinkOption): BasicFileAttributes? =
        try { Files.readAttributes(p, BasicFileAttributes::class.java, *opts) } catch (_: Exception) { null }

    /** Klasördeki öğe sayısı (okunamazsa -1). Listede yalnızca görünen satırlar için istenir. */
    fun childCount(dir: String): Int = File(dir).list()?.size ?: -1

    private const val PARALLEL_FROM = 200
    private const val WORKERS = 6
    @OptIn(ExperimentalCoroutinesApi::class)
    private val statIo = Dispatchers.IO.limitedParallelism(WORKERS)

    suspend fun list(dir: String, showHidden: Boolean, sort: SortSpec, countChildren: Boolean): List<FileItem> =
        withContext(Dispatchers.IO) {
            if (Saf.isRestricted(dir)) return@withContext sorted(Saf.list(dir, showHidden), sort)
            val d = File(dir)
            if (!d.exists()) throw FileNotFoundException("Klasör bulunamadı: $dir")
            if (!d.isDirectory) throw IOException("Bir klasör değil: $dir")
            val children = d.listFiles() ?: throw SecurityException("Bu klasöre erişim izni yok: $dir")
            // Çöp kutusu ve sürmekte olan işlerin geçici dosyaları gizliler açıkken de görünmez:
            // çöpün kendi ekranı var, içindekilerin elle karıştırılması geri almayı bozar.
            val shown = children.filter { f ->
                val name = f.name
                (showHidden || !name.startsWith(".")) && name != TrashBin.DIR_NAME && !TempFiles.isTemp(name)
            }
            // Telefon belleği her dosya bilgisini ayrı bir uygulama katmanından geçirir; bekleme payı büyük
            // olduğundan kalabalık klasörde birkaç kol birden sormak süreyi belirgin kısaltır.
            val out: List<FileItem> = if (shown.size < PARALLEL_FROM) {
                shown.mapIndexed { i, f -> if (i and 0xFF == 0) ensureActive(); toItem(f, countChildren) }
            } else {
                shown.chunked((shown.size / (WORKERS * 4)).coerceAtLeast(32))
                    .map { part -> async(statIo) { ensureActive(); part.map { toItem(it, countChildren) } } }
                    .awaitAll().flatten()
            }
            ensureActive()
            sorted(out, sort)
        }

    // ------------------------------------------------------------------ sıralama

    /** Doğal sıralama (a2 < a10), Türkçe harf duyarlı; klasörler (istenirse) her zaman önce. */
    fun sorted(items: List<FileItem>, sort: SortSpec): List<FileItem> {
        if (items.size < 2) return items.toList()
        val collator = NameKey.collator()
        val keyed = items.map { it to NameKey.of(it.name, collator) }
        val dir = if (sort.ascending) 1 else -1
        val cmp = Comparator<Pair<FileItem, NameKey>> { p, q ->
            val a = p.first
            val b = q.first
            if (sort.foldersFirst && a.isDir != b.isDir) return@Comparator if (a.isDir) -1 else 1
            val primary = when (sort.by) {
                SortBy.NAME -> 0
                // Klasör (öğe sayısı) ile dosya (bayt) karşılaştırılamaz: önce grup, sonra değer — geçişli kalsın
                // (aksi halde TimSort "Comparison method violates its general contract" fırlatabilir).
                SortBy.SIZE -> when {
                    a.isDir != b.isDir -> if (a.isDir) -1 else 1
                    a.isDir -> a.childCount.compareTo(b.childCount)
                    else -> a.size.compareTo(b.size)
                }
                SortBy.DATE -> a.modified.compareTo(b.modified)
                SortBy.TYPE -> a.ext.compareTo(b.ext)
            }
            if (primary != 0) return@Comparator primary * dir
            val byName = p.second.compareTo(q.second)
            if (sort.by == SortBy.NAME) byName * dir else byName
        }
        return keyed.sortedWith(cmp).map { it.first }
    }

    // ------------------------------------------------------------------ birimler

    suspend fun volumes(context: Context): List<StorageVolumeInfo> = withContext(Dispatchers.IO) {
        val sm = context.getSystemService(Context.STORAGE_SERVICE) as StorageManager
        val primaryPath = Environment.getExternalStorageDirectory().absolutePath
        val roots = LinkedHashMap<String, StorageVolumeInfo>()

        fun add(dir: File) {
            val path = dir.absolutePath.trimEnd('/').ifEmpty { "/" }
            if (roots.containsKey(path)) return
            if (!dir.exists()) return
            val sv = try { sm.getStorageVolume(dir) } catch (_: Throwable) { null }
            val primary = sv?.isPrimary ?: (path == primaryPath)
            val removable = sv?.isRemovable ?: !primary
            val desc = try { sv?.getDescription(context) } catch (_: Throwable) { null }
            val label = when {
                primary -> "Dahili bellek"
                !desc.isNullOrBlank() -> desc
                else -> "SD kart"
            }
            var total = 0L
            var free = 0L
            try {
                val st = StatFs(path)
                total = st.totalBytes
                free = st.availableBytes
            } catch (_: Throwable) {
                total = dir.totalSpace
                free = dir.usableSpace
            }
            roots[path] = StorageVolumeInfo(path, label, total, free, primary, removable)
        }

        add(File(primaryPath))
        try {
            context.getExternalFilesDirs(null).forEach { f ->
                if (f != null) {
                    val p = f.absolutePath
                    val i = p.indexOf("/Android/data/")
                    if (i > 0) add(File(p.substring(0, i)))
                }
            }
        } catch (_: Throwable) {
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                for (v in sm.storageVolumes) {
                    val st = v.state
                    if (st != Environment.MEDIA_MOUNTED && st != Environment.MEDIA_MOUNTED_READ_ONLY) continue
                    v.directory?.let { add(it) }
                }
            } catch (_: Throwable) {
            }
        }
        roots.values.sortedWith(compareByDescending<StorageVolumeInfo> { it.isPrimary }.thenBy { it.label })
    }

    // ------------------------------------------------------------------ yol yardımcıları

    fun parentOf(path: String): String? {
        val clean = path.trimEnd('/')
        if (clean.isEmpty()) return null
        return File(clean).parent
    }

    /** "a.txt" varsa "a (1).txt"; "x.tar.gz" → "x (1).tar.gz"; "a (1).txt" varsa "a (2).txt". */
    fun uniqueName(dir: String, name: String): String =
        Names.unique(name, File(dir, name).isDirectory) { Trees.present(File(dir, it)) }

    // ------------------------------------------------------------------ biçimlendirme

    fun formatSize(bytes: Long): String = formatBytes(bytes, Prefs.binaryUnits.value)

    private val dateFmt = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue(): SimpleDateFormat = SimpleDateFormat("d MMM yyyy HH:mm", TR)
    }

    /** "6 Ara 2026 21:14" */
    fun formatDate(ms: Long): String {
        if (ms <= 0) return "—"
        return (dateFmt.get() ?: SimpleDateFormat("d MMM yyyy HH:mm", TR)).format(Date(ms))
    }

    // ------------------------------------------------------------------ istatistik & arama

    suspend fun dirStats(path: String, isCancelled: () -> Boolean = { false }): DirStats =
        withContext(Dispatchers.IO) {
            val root = File(path)
            if (!root.isDirectory || Trees.isSymlink(root)) {
                return@withContext if (root.exists()) DirStats(1, 0, root.length()) else DirStats(0, 0, 0)
            }
            var files = 0
            var dirs = 0
            var bytes = 0L
            val stack = ArrayDeque<File>()
            stack.push(root)
            while (stack.isNotEmpty()) {
                if (isCancelled()) break
                ensureActive()
                val d = stack.pop()
                val children = d.listFiles() ?: continue
                for (c in children) {
                    if (c.isDirectory) {
                        dirs++
                        if (!Trees.isSymlink(c)) stack.push(c)
                    } else {
                        files++
                        bytes += c.length()
                    }
                }
            }
            DirStats(files, dirs, bytes)
        }

    suspend fun search(
        root: String,
        query: String,
        includeHidden: Boolean,
        onFound: (FileItem) -> Unit,
        isCancelled: () -> Boolean,
    ) = withContext(Dispatchers.IO) {
        val q = query.trim()
        if (q.isEmpty()) return@withContext
        val matcher: (String) -> Boolean = if (q.contains('*') || q.contains('?')) {
            val folded = foldForSearch(q)
            val sb = StringBuilder()
            for (ch in folded) {
                when (ch) {
                    '*' -> sb.append(".*")
                    '?' -> sb.append('.')
                    else -> sb.append(Regex.escape(ch.toString()))
                }
            }
            val re = Regex(sb.toString())
            val wildcard: (String) -> Boolean = { name -> re.matches(foldForSearch(name)) }
            wildcard
        } else {
            val words = queryWords(q)
            val plain: (String) -> Boolean = { name ->
                val f = foldForSearch(name)
                words.all { f.contains(it) }
            }
            plain
        }
        val stack = ArrayDeque<File>()
        stack.push(File(root))
        while (stack.isNotEmpty()) {
            if (isCancelled()) return@withContext
            ensureActive()
            val d = stack.pop()
            val children = d.listFiles() ?: continue
            // derinlik öncelikli: ters sırayla it ki alfabetik sırada gezilsin
            for (i in children.indices.reversed()) {
                val c = children[i]
                val name = c.name
                if (name == TrashBin.DIR_NAME || TempFiles.isTemp(name)) continue
                if (!includeHidden && name.startsWith(".")) continue
                val isDir = c.isDirectory
                if (matcher(name)) onFound(toItem(c))
                if (isDir && !Trees.isSymlink(c)) stack.push(c)
            }
        }
    }

    fun quickFolders(): List<Pair<String, String>> {
        val root = Environment.getExternalStorageDirectory()
        val candidates = listOf(
            "İndirilenler" to "Download",
            "Belgeler" to "Documents",
            "Kamera" to "DCIM/Camera",
            "Ekran görüntüleri" to "Pictures/Screenshots",
            "Ekran görüntüleri" to "DCIM/Screenshots",
            "Resimler" to "Pictures",
            "Müzik" to "Music",
            "Filmler" to "Movies",
            "Kayıtlar" to "Recordings",
            "Bluetooth" to "Bluetooth",
            "Bluetooth" to "Download/Bluetooth",
            "WhatsApp" to "Android/media/com.whatsapp/WhatsApp/Media",
            "Telegram" to "Download/Telegram",
            "Telegram" to "Telegram",
        )
        val seenLabels = HashSet<String>()
        val out = ArrayList<Pair<String, String>>()
        for ((label, rel) in candidates) {
            if (label in seenLabels) continue
            val f = File(root, rel)
            if (f.isDirectory) {
                seenLabels.add(label)
                out.add(label to f.absolutePath)
            }
        }
        return out
    }
}

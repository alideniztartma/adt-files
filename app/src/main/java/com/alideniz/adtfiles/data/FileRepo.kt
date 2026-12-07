package com.alideniz.adtfiles.data

import android.content.Context
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.os.storage.StorageManager
import android.webkit.MimeTypeMap
import com.alideniz.adtfiles.ui.components.foldForSearch
import com.alideniz.adtfiles.ui.components.queryWords
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.nio.file.Files
import java.text.CollationKey
import java.text.Collator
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

    private fun isSymlink(f: File): Boolean =
        try { Files.isSymbolicLink(f.toPath()) } catch (_: Throwable) { false }

    fun toItem(file: File, countChildren: Boolean = false): FileItem {
        val isDir = file.isDirectory
        val name = file.name.ifEmpty { file.path }
        return FileItem(
            path = file.absolutePath,
            name = name,
            isDir = isDir,
            size = if (isDir) 0L else file.length(),
            modified = file.lastModified(),
            hidden = name.startsWith("."),
            childCount = if (isDir && countChildren) (file.list()?.size ?: -1) else -1,
            kind = kindOf(name, isDir),
            ext = if (isDir) "" else extOf(name),
            canRead = file.canRead(),
            canWrite = file.canWrite(),
            isSymlink = isSymlink(file),
        )
    }

    suspend fun list(dir: String, showHidden: Boolean, sort: SortSpec, countChildren: Boolean): List<FileItem> =
        withContext(Dispatchers.IO) {
            if (Saf.isRestricted(dir)) return@withContext sorted(Saf.list(dir, showHidden), sort)
            val d = File(dir)
            if (!d.exists()) throw FileNotFoundException("Klasör bulunamadı: $dir")
            if (!d.isDirectory) throw IOException("Bir klasör değil: $dir")
            val children = d.listFiles() ?: throw SecurityException("Bu klasöre erişim izni yok: $dir")
            val out = ArrayList<FileItem>(children.size)
            for (f in children) {
                if (!showHidden && f.name.startsWith(".")) continue
                out.add(toItem(f, countChildren))
            }
            ensureActive()
            sorted(out, sort)
        }

    // ------------------------------------------------------------------ doğal sıralama

    private fun newCollator(): Collator = Collator.getInstance(TR).apply { strength = Collator.SECONDARY }

    /** Bir adın parçaları: sayı parçaları String (rakamlar), metin parçaları CollationKey. */
    private class NameKey(val name: String, val parts: Array<Any>)

    private fun keyOf(name: String, collator: Collator): NameKey {
        val parts = ArrayList<Any>(4)
        var i = 0
        val n = name.length
        while (i < n) {
            val start = i
            val digit = name[i].isDigit()
            while (i < n && name[i].isDigit() == digit) i++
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

    private fun compareKeys(a: NameKey, b: NameKey): Int {
        val pa = a.parts
        val pb = b.parts
        val n = minOf(pa.size, pb.size)
        for (i in 0 until n) {
            val x = pa[i]
            val y = pb[i]
            val c = when {
                x is String && y is String -> compareDigits(x, y)
                x is CollationKey && y is CollationKey -> x.compareTo(y)
                x is String -> -1 // sayı metinden önce
                else -> 1
            }
            if (c != 0) return c
        }
        if (pa.size != pb.size) return pa.size - pb.size
        return a.name.compareTo(b.name)
    }

    /** Doğal sıralama (a2 < a10), Türkçe harf duyarlı; klasörler (istenirse) her zaman önce. */
    fun sorted(items: List<FileItem>, sort: SortSpec): List<FileItem> {
        if (items.size < 2) return items.toList()
        val collator = newCollator()
        val keyed = items.map { it to keyOf(it.name, collator) }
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
            val byName = compareKeys(p.second, q.second)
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

    private val COPY_SUFFIX = Regex("^(.*) \\((\\d+)\\)$")

    /** "a.txt" varsa "a (1).txt"; "x.tar.gz" → "x (1).tar.gz"; "a (1).txt" varsa "a (2).txt". */
    fun uniqueName(dir: String, name: String): String {
        val existing = File(dir, name)
        if (!existing.exists()) return name
        val isDir = existing.isDirectory
        val ext = if (isDir) "" else extOf(name)
        val (base0, suffix) = if (ext.isNotEmpty() && name.length > ext.length + 1) {
            name.substring(0, name.length - ext.length - 1) to name.substring(name.length - ext.length - 1)
        } else name to ""
        var base = base0
        var n = 1
        COPY_SUFFIX.matchEntire(base0)?.let { m ->
            base = m.groupValues[1]
            n = (m.groupValues[2].toIntOrNull() ?: 0) + 1
        }
        while (true) {
            val candidate = "$base ($n)$suffix"
            if (!File(dir, candidate).exists()) return candidate
            n++
        }
    }

    // ------------------------------------------------------------------ biçimlendirme

    fun formatSize(bytes: Long): String {
        if (bytes < 0) return "—"
        val binary = Prefs.binaryUnits.value
        val unit = if (binary) 1024.0 else 1000.0
        if (bytes < unit) return "$bytes B"
        val units = arrayOf("KB", "MB", "GB", "TB", "PB", "EB")
        var v = bytes.toDouble() / unit
        var i = 0
        while (v >= unit && i < units.size - 1) {
            v /= unit
            i++
        }
        val num = when {
            v >= 100 -> String.format(TR, "%.0f", v)
            v >= 10 -> String.format(TR, "%.1f", v)
            else -> String.format(TR, "%.2f", v).trimEnd('0').trimEnd(',', '.')
        }
        return "$num ${units[i]}"
    }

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
            if (!root.isDirectory || isSymlink(root)) {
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
                        if (!isSymlink(c)) stack.push(c)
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
                if (!includeHidden && name.startsWith(".")) continue
                val isDir = c.isDirectory
                if (matcher(name)) onFound(toItem(c))
                if (isDir && !isSymlink(c)) stack.push(c)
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

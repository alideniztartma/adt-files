package com.alideniz.adtfiles.ui.dialogs

import android.content.Context
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import androidx.exifinterface.media.ExifInterface
import com.alideniz.adtfiles.core.TR_LOCALE
import com.alideniz.adtfiles.archive.ArchiveEngine
import com.alideniz.adtfiles.archive.ArchiveEntry
import com.alideniz.adtfiles.archive.ArchiveInfo
import com.alideniz.adtfiles.archive.PasswordRequiredException
import com.alideniz.adtfiles.archive.WrongPasswordException
import com.alideniz.adtfiles.data.FileKind
import com.alideniz.adtfiles.data.FileRepo
import com.alideniz.adtfiles.ops.FileOps
import com.alideniz.adtfiles.ops.Launcher
import com.alideniz.adtfiles.ui.components.AdtDialog
import com.alideniz.adtfiles.ui.components.DialogButtons
import com.alideniz.adtfiles.ui.components.IconBtn
import com.alideniz.adtfiles.ui.components.IconTile
import com.alideniz.adtfiles.ui.components.Line
import com.alideniz.adtfiles.ui.components.TextInput
import com.alideniz.adtfiles.ui.components.Txt
import com.alideniz.adtfiles.ui.components.press
import com.alideniz.adtfiles.ui.icons.AdtIcon
import com.alideniz.adtfiles.ui.icons.AdtIcons
import com.alideniz.adtfiles.ui.theme.AdtTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlin.math.roundToInt

/*
 * Özellikler diyaloğu (dosya/klasör/çoklu seçim) ve arşiv girdisi özellikleri.
 */

private val propAlgorithms = listOf("MD5", "SHA-1", "SHA-256", "SHA-512", "CRC32")

private fun propAlgForLength(len: Int): String? = when (len) {
    8 -> "CRC32"
    32 -> "MD5"
    40 -> "SHA-1"
    64 -> "SHA-256"
    128 -> "SHA-512"
    else -> null
}

private fun propBytes(n: Long): String = String.format(Locale("tr"), "%,d bayt", n)

private fun propSize(n: Long): String = "${FileRepo.formatSize(n)} (${propBytes(n)})"

private fun propYesNo(b: Boolean) = if (b) "Evet" else "Hayır"

private fun propDate(ms: Long): String = if (ms > 0) FileRepo.formatDate(ms) else "—"

private fun propKindIcon(kind: FileKind): ImageVector = when (kind) {
    FileKind.FOLDER -> AdtIcons.Folder
    FileKind.ARCHIVE -> AdtIcons.Archive
    FileKind.IMAGE -> AdtIcons.Image
    FileKind.VIDEO -> AdtIcons.Video
    FileKind.AUDIO -> AdtIcons.Audio
    FileKind.TEXT -> AdtIcons.Doc
    FileKind.CODE -> AdtIcons.Code
    FileKind.PDF -> AdtIcons.Pdf
    FileKind.DOC -> AdtIcons.Doc
    FileKind.SHEET -> AdtIcons.Table
    FileKind.SLIDE -> AdtIcons.Doc
    FileKind.APK -> AdtIcons.Apk
    FileKind.FONT -> AdtIcons.Font
    FileKind.EBOOK -> AdtIcons.Doc
    FileKind.OTHER -> AdtIcons.File
}

private fun propReadImageInfo(path: String): List<Pair<String, String>> {
    val out = mutableListOf<Pair<String, String>>()
    runCatching {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, o)
        if (o.outWidth > 0 && o.outHeight > 0) {
            val mp = o.outWidth.toLong() * o.outHeight / 1_000_000.0
            out += "Çözünürlük" to "${o.outWidth} × ${o.outHeight} (${String.format(Locale("tr"), "%.1f", mp)} MP)"
        }
    }
    runCatching {
        val ex = ExifInterface(path)
        val make = ex.getAttribute(ExifInterface.TAG_MAKE)?.trim().orEmpty()
        val model = ex.getAttribute(ExifInterface.TAG_MODEL)?.trim().orEmpty()
        val camera = when {
            make.isEmpty() -> model
            model.startsWith(make, ignoreCase = true) -> model
            else -> "$make $model".trim()
        }
        if (camera.isNotEmpty()) out += "Kamera" to camera
        val date = ex.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL) ?: ex.getAttribute(ExifInterface.TAG_DATETIME)
        if (!date.isNullOrBlank()) out += "Çekim tarihi" to date
        val fNumber = ex.getAttributeDouble(ExifInterface.TAG_F_NUMBER, 0.0)
        if (fNumber > 0) out += "Diyafram" to "f/" + String.format(Locale("tr"), "%.1f", fNumber)
        val exposure = ex.getAttributeDouble(ExifInterface.TAG_EXPOSURE_TIME, 0.0)
        if (exposure > 0) {
            out += "Pozlama" to if (exposure < 1.0) "1/${(1.0 / exposure).roundToInt()} sn" else String.format(Locale("tr"), "%.1f sn", exposure)
        }
        val iso = ex.getAttribute(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY)
        if (!iso.isNullOrBlank()) out += "ISO" to iso
        val focal = ex.getAttributeDouble(ExifInterface.TAG_FOCAL_LENGTH, 0.0)
        if (focal > 0) out += "Odak uzaklığı" to String.format(Locale("tr"), "%.1f mm", focal)
        val ll = ex.latLong
        if (ll != null && ll.size >= 2) {
            out += "Konum (GPS)" to String.format(Locale.US, "%.5f, %.5f", ll[0], ll[1])
        }
    }
    return out
}

private class PropApk(
    val label: String,
    val pkg: String,
    val version: String,
    val minSdk: String?,
    val icon: ImageBitmap?,
)

private fun propReadApk(context: Context, path: String): PropApk? {
    val a = Launcher.apkInfo(context, path) ?: return null
    val icon = a.icon?.let { d -> runCatching { d.toBitmap(128, 128).asImageBitmap() }.getOrNull() }
    val min: Int? = a.minSdk
    return PropApk(
        label = "${a.label}",
        pkg = "${a.packageName}",
        version = "${a.versionName} (${a.versionCode})",
        minSdk = min?.let { "API $it" },
        icon = icon,
    )
}

private fun propArchiveRows(info: ArchiveInfo, fileLength: Long): List<Pair<String, String>> {
    val files = info.entries.count { !it.isDir }
    val dirs = info.entries.count { it.isDir }
    val packed = if (info.packedSize > 0) info.packedSize else fileLength
    val rows = mutableListOf(
        "Biçim" to info.format,
        "Girdiler" to "$files dosya, $dirs klasör",
        "Açılmış boyut" to FileRepo.formatSize(info.totalSize),
        "Sıkışık boyut" to FileRepo.formatSize(packed),
    )
    if (info.totalSize > 0) rows += "Sıkıştırma oranı" to "%${(packed * 100.0 / info.totalSize).roundToInt()}"
    rows += "Şifreli" to when {
        info.headerEncrypted -> "Evet (başlık dahil)"
        else -> propYesNo(info.encrypted)
    }
    rows += "Katı" to propYesNo(info.solid)
    rows += "Çok ciltli" to propYesNo(info.multiVolume)
    if (!info.comment.isNullOrBlank()) rows += "Yorum" to info.comment
    return rows
}

@Composable
fun PropertiesDialog(paths: List<String>, onDismiss: () -> Unit) {
    AdtDialog(
        title = if (paths.size == 1) "Özellikler" else "${paths.size} öğe",
        onDismiss = onDismiss,
        buttons = { DialogButtons("Tamam", onDismiss, dismiss = null) },
    ) {
        when {
            paths.isEmpty() -> Txt("Seçili öğe yok", AdtTheme.type.body, color = AdtTheme.colors.muted)
            paths.size == 1 -> PropSingle(paths[0])
            else -> PropMulti(paths)
        }
    }
}

@Composable
private fun ColumnScope.PropSingle(path: String) {
    val context = LocalContext.current
    val c = AdtTheme.colors
    val file = remember(path) { File(path) }
    val isDir = remember(path) { file.isDirectory }
    val name = file.name.ifEmpty { path }
    val kind = remember(path) { FileRepo.kindOf(name, isDir) }
    val ext = remember(path) { FileRepo.extOf(name) }
    val length = remember(path) { if (isDir) 0L else file.length() }
    var copied by remember { mutableStateOf(false) }

    // klasör istatistikleri: (dosya, klasör, bayt)
    var dirStats by remember { mutableStateOf<Triple<Int, Int, Long>?>(null) }
    var imageRows by remember { mutableStateOf<List<Pair<String, String>>?>(null) }
    var apk by remember { mutableStateOf<PropApk?>(null) }
    var archiveRows by remember { mutableStateOf<List<Pair<String, String>>?>(null) }

    LaunchedEffect(path) {
        if (isDir) {
            val s = FileRepo.dirStats(path) { !isActive }
            dirStats = Triple(s.files, s.dirs, s.bytes)
        }
    }
    LaunchedEffect(path) {
        if (!isDir && kind == FileKind.IMAGE) imageRows = withContext(Dispatchers.IO) { propReadImageInfo(path) }
    }
    LaunchedEffect(path) {
        if (!isDir && (ext == "apk" || kind == FileKind.APK) && name.endsWith(".apk", ignoreCase = true)) {
            apk = withContext(Dispatchers.IO) { runCatching { propReadApk(context, path) }.getOrNull() }
        }
    }
    LaunchedEffect(path) {
        if (!isDir && ArchiveEngine.isArchive(path)) {
            archiveRows = try {
                val info = withContext(Dispatchers.IO) { ArchiveEngine.open(path) }
                propArchiveRows(info, length)
            } catch (e: CancellationException) {
                throw e
            } catch (e: PasswordRequiredException) {
                listOf("Şifreli" to "Şifreli başlık — içerik şifre olmadan görülemez")
            } catch (e: WrongPasswordException) {
                listOf("Şifreli" to "Şifreli başlık — içerik şifre olmadan görülemez")
            } catch (e: Throwable) {
                listOf("Arşiv" to (e.message ?: "Okunamadı"))
            }
        }
    }

    Row(verticalAlignment = Alignment.CenterVertically) {
        val a = apk
        if (a?.icon != null) {
            Image(bitmap = a.icon, contentDescription = null, modifier = Modifier.size(44.dp))
        } else {
            IconTile(propKindIcon(kind), tint = if (isDir) c.accent else c.ink)
        }
        Spacer(Modifier.width(14.dp))
        Txt(name, AdtTheme.type.title, modifier = Modifier.weight(1f), maxLines = 3)
    }
    Spacer(Modifier.height(8.dp))

    PropRow(
        "Konum", file.parent ?: "/",
        hint = if (copied) "Tam yol kopyalandı" else "Dokun: tam yolu kopyala",
        onClick = { Launcher.copyPathToClipboard(context, path); copied = true },
    )
    PropRow("Tür", if (isDir) "Klasör" else FileRepo.mimeOf(path))
    if (isDir) {
        val s = dirStats
        PropRow("Boyut", s?.let { propSize(it.third) } ?: "hesaplanıyor…")
        PropRow("İçerik", s?.let { "${it.first} dosya, ${it.second} klasör" } ?: "hesaplanıyor…")
    } else {
        PropRow("Boyut", propSize(length))
    }
    PropRow("Değiştirilme", propDate(file.lastModified()))
    PropRow(
        "İzinler",
        listOf(
            if (file.canRead()) "okunur" else "okunamaz",
            if (file.canWrite()) "yazılır" else "salt okunur",
            if (file.isHidden || name.startsWith(".")) "gizli" else "görünür",
        ).joinToString(" · "),
    )

    imageRows?.takeIf { it.isNotEmpty() }?.let { rows ->
        PropSection("Görsel")
        rows.forEach { (k, v) -> PropRow(k, v) }
    }
    apk?.let { a ->
        PropSection("Uygulama")
        PropRow("Ad", a.label)
        PropRow("Paket", a.pkg)
        PropRow("Sürüm", a.version)
        a.minSdk?.let { PropRow("En düşük Android", it) }
    }
    archiveRows?.let { rows ->
        PropSection("Arşiv")
        rows.forEach { (k, v) -> PropRow(k, v) }
    }
    if (!isDir) PropChecksums(path)
}

@Composable
private fun ColumnScope.PropChecksums(path: String) {
    val context = LocalContext.current
    val c = AdtTheme.colors
    val scope = rememberCoroutineScope()
    val sums = remember(path) { mutableStateMapOf<String, String>() }
    val busy = remember(path) { mutableStateMapOf<String, Boolean>() }
    val errors = remember(path) { mutableStateMapOf<String, String>() }
    var compare by remember { mutableStateOf("") }

    fun compute(alg: String) {
        if (busy[alg] == true || sums[alg] != null) return
        busy[alg] = true
        errors.remove(alg)
        scope.launch {
            try {
                val r = withContext(Dispatchers.IO) { FileOps.checksum(path, alg) }
                sums[alg] = r.lowercase()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                errors[alg] = e.message ?: "Hesaplanamadı"
            } finally {
                busy[alg] = false
            }
        }
    }

    PropSection("Sağlama toplamları")
    propAlgorithms.forEach { alg ->
        val value = sums[alg]
        val working = busy[alg] == true
        Column(
            Modifier
                .fillMaxWidth()
                .then(if (value == null && !working) Modifier.press(label = "$alg hesapla", onClick = { compute(alg) }) else Modifier)
                .padding(vertical = 6.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Txt(alg, AdtTheme.type.label, color = c.muted, modifier = Modifier.weight(1f))
                if (value != null) {
                    IconBtn(AdtIcons.Copy, "$alg kopyala", { Launcher.copyPathToClipboard(context, value) }, size = 32.dp, iconSize = 18.dp)
                }
            }
            when {
                value != null -> SelectionContainer {
                    Txt(value, AdtTheme.type.caption.copy(fontFamily = FontFamily.Monospace))
                }
                working -> Txt("hesaplanıyor…", AdtTheme.type.caption, color = c.muted)
                errors[alg] != null -> Txt(errors[alg] ?: "", AdtTheme.type.caption, color = c.muted)
                else -> Txt("Hesaplamak için dokun", AdtTheme.type.caption, color = c.faint)
            }
        }
    }

    Spacer(Modifier.height(8.dp))
    Txt("KARŞILAŞTIR", AdtTheme.type.label, color = c.muted)
    Spacer(Modifier.height(6.dp))
    TextInput(
        value = compare,
        onValueChange = { compare = it },
        placeholder = "Hash yapıştır",
        style = AdtTheme.type.caption.copy(fontFamily = FontFamily.Monospace),
    )
    val normalized = compare.trim().replace(" ", "").lowercase()
    val guess = propAlgForLength(normalized.length)
    LaunchedEffect(guess) { guess?.let { compute(it) } }
    if (normalized.isNotEmpty()) {
        val matchAlg = sums.entries.firstOrNull { it.value == normalized }?.key
        Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            when {
                matchAlg != null -> {
                    AdtIcon(AdtIcons.Check, null, tint = c.accentText, size = 20.dp)
                    Spacer(Modifier.width(8.dp))
                    Txt("Eşleşiyor ($matchAlg)", AdtTheme.type.bodyStrong, color = c.accentText)
                }
                guess == null -> Txt("Tanınmayan uzunlukta hash", AdtTheme.type.caption, color = c.muted)
                busy[guess] == true || sums[guess] == null -> Txt("$guess hesaplanıyor…", AdtTheme.type.caption, color = c.muted)
                else -> {
                    AdtIcon(AdtIcons.Close, null, tint = c.ink, size = 20.dp)
                    Spacer(Modifier.width(8.dp))
                    Txt("Eşleşmiyor ($guess)", AdtTheme.type.bodyStrong, color = c.ink)
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.PropMulti(paths: List<String>) {
    val c = AdtTheme.colors
    var stats by remember { mutableStateOf<Triple<Int, Int, Long>?>(null) }
    var topDirs by remember { mutableStateOf(0) }
    val parents = remember(paths) { paths.mapNotNull { File(it).parent }.distinct() }

    LaunchedEffect(paths) {
        topDirs = 0
        stats = withContext(Dispatchers.IO) {
            var files = 0
            var dirs = 0
            var bytes = 0L
            for (p in paths) {
                if (!isActive) break
                val f = File(p)
                if (f.isDirectory) {
                    topDirs++
                    val s = FileRepo.dirStats(p) { !isActive }
                    dirs += 1 + s.dirs
                    files += s.files
                    bytes += s.bytes
                } else {
                    files += 1
                    bytes += f.length()
                }
            }
            Triple(files, dirs, bytes)
        }
    }

    Row(verticalAlignment = Alignment.CenterVertically) {
        IconTile(AdtIcons.SelectAll, tint = c.accent)
        Spacer(Modifier.width(14.dp))
        Txt("${paths.size} öğe seçili", AdtTheme.type.title, modifier = Modifier.weight(1f))
    }
    Spacer(Modifier.height(8.dp))
    PropRow("Seçim", "${paths.size - topDirs} dosya, $topDirs klasör")
    PropRow("Konum", if (parents.size == 1) parents[0] else "Birden çok klasör")
    val s = stats
    PropRow("Toplam boyut", s?.let { propSize(it.third) } ?: "hesaplanıyor…")
    PropRow("Toplam içerik", s?.let { "${it.first} dosya, ${it.second} klasör" } ?: "hesaplanıyor…")
}

@Composable
fun ArchiveEntryPropertiesDialog(archive: ArchiveInfo, entry: ArchiveEntry, onDismiss: () -> Unit) {
    val c = AdtTheme.colors
    AdtDialog(
        title = "Özellikler",
        onDismiss = onDismiss,
        buttons = { DialogButtons("Tamam", onDismiss, dismiss = null) },
    ) {
        val kind = FileRepo.kindOf(entry.name, entry.isDir)
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconTile(propKindIcon(kind), tint = if (entry.isDir) c.accent else c.ink)
            Spacer(Modifier.width(14.dp))
            Txt(entry.name.ifEmpty { entry.path }, AdtTheme.type.title, modifier = Modifier.weight(1f), maxLines = 3)
        }
        Spacer(Modifier.height(8.dp))
        PropRow("Arşiv", File(archive.path).name)
        PropRow("Arşivdeki yol", entry.path)
        PropRow("Tür", if (entry.isDir) "Klasör" else FileRepo.mimeOf(entry.name))
        if (entry.isDir) {
            val prefix = entry.path.trimEnd('/') + "/"
            val inside = archive.entries.filter { it.path.startsWith(prefix) }
            val bytes = inside.sumOf { if (it.isDir) 0L else it.size }
            PropRow("Boyut", propSize(bytes))
            PropRow("İçerik", "${inside.count { !it.isDir }} dosya, ${inside.count { it.isDir }} klasör")
        } else {
            PropRow("Boyut", propSize(entry.size))
            PropRow("Sıkışık boyut", if (entry.packedSize > 0) propSize(entry.packedSize) else "—")
            if (entry.size > 0 && entry.packedSize > 0) {
                PropRow("Oran", "%${(entry.packedSize * 100.0 / entry.size).roundToInt()}")
            }
        }
        PropRow("Değiştirilme", propDate(entry.modified))
        entry.crc?.let { PropRow("CRC", String.format(Locale.US, "%08X", it and 0xFFFFFFFFL)) }
        if (!entry.method.isNullOrBlank()) PropRow("Yöntem", entry.method)
        PropRow("Şifreli", propYesNo(entry.encrypted))
    }
}

@Composable
private fun PropSection(title: String) {
    Spacer(Modifier.height(14.dp))
    Txt(title, AdtTheme.type.title)
    Spacer(Modifier.height(6.dp))
    Line(color = AdtTheme.colors.ink)
    Spacer(Modifier.height(4.dp))
}

@Composable
private fun PropRow(label: String, value: String, hint: String? = null, onClick: (() -> Unit)? = null) {
    val c = AdtTheme.colors
    Column(
        Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.press(label = label, onClick = onClick) else Modifier)
            .padding(vertical = 6.dp),
    ) {
        Txt(label.uppercase(TR_LOCALE), AdtTheme.type.label, color = c.muted, maxLines = 1)
        Txt(value, AdtTheme.type.body)
        if (hint != null) Txt(hint, AdtTheme.type.caption, color = if (onClick != null) c.accentText else c.faint)
    }
}

package com.alideniz.adtfiles.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.alideniz.adtfiles.data.FileItem
import com.alideniz.adtfiles.data.FileKind
import com.alideniz.adtfiles.data.FileRepo
import com.alideniz.adtfiles.data.FolderInfo
import com.alideniz.adtfiles.ui.icons.AdtIcon
import com.alideniz.adtfiles.ui.icons.AdtIcons
import com.alideniz.adtfiles.ui.theme.AdtTheme
import com.alideniz.adtfiles.ui.theme.tint
import java.io.File

/* Dosya türü → simge, satır ve ızgara hücresi, küçük resim, kırıntı yolu. */

/** Dosya türünün simgesi. */
fun fileKindIcon(kind: FileKind): ImageVector = when (kind) {
    FileKind.FOLDER -> AdtIcons.FolderFilled
    FileKind.ARCHIVE -> AdtIcons.Archive
    FileKind.IMAGE -> AdtIcons.Image
    FileKind.VIDEO -> AdtIcons.Video
    FileKind.AUDIO -> AdtIcons.Audio
    FileKind.TEXT -> AdtIcons.Doc
    FileKind.CODE -> AdtIcons.Code
    FileKind.PDF -> AdtIcons.Pdf
    FileKind.DOC -> AdtIcons.Doc
    FileKind.SHEET -> AdtIcons.Table
    FileKind.SLIDE -> AdtIcons.Grid
    FileKind.APK -> AdtIcons.Apk
    FileKind.FONT -> AdtIcons.Font
    FileKind.EBOOK -> AdtIcons.Bookmark
    FileKind.OTHER -> AdtIcons.File
}

/** Küçük resmi olabilen türler. */
fun fileKindHasThumb(kind: FileKind): Boolean =
    kind == FileKind.IMAGE || kind == FileKind.VIDEO || kind == FileKind.APK

/** Satırın alt yazısı: dosyada "boyut · tarih", klasörde "N öğe · boyut · tarih". */
fun fileItemSubtitle(item: FileItem, showCount: Boolean, count: Int = item.childCount, dirBytes: Long = -1L): String {
    val date = if (item.modified > 0) FileRepo.formatDate(item.modified) else null
    val parts = if (item.isDir) {
        listOfNotNull(
            if (showCount && count >= 0) "$count öğe" else "Klasör",
            if (dirBytes >= 0) FileRepo.formatSize(dirBytes) else null,
            date,
        )
    } else listOfNotNull(FileRepo.formatSize(item.size), date)
    return parts.joinToString(" · ")
}

/** Görünen klasör satırının öğe sayısı ve (istenirse) boyutu; listeleme bunları beklemez. */
@Composable
private fun folderSubtitle(item: FileItem, showCount: Boolean, showSize: Boolean): String {
    val count by produceState(FolderInfo.cachedCount(item), item.path, item.modified, showCount) {
        if (showCount) value = FolderInfo.cachedCount(item).takeIf { it >= 0 } ?: FolderInfo.count(item)
    }
    val bytes by produceState(if (showSize) FolderInfo.cachedSize(item) else -1L, item.path, FolderInfo.version, showSize) {
        value = if (showSize) FolderInfo.size(item) else -1L
    }
    return fileItemSubtitle(item, showCount, count, bytes)
}

/** Türün kare rozeti: arşiv vurgu tonlu, diğerleri yüzey zeminli; bilinmeyen türde uzantı yazılır. */
@Composable
fun FileKindTile(kind: FileKind, ext: String, modifier: Modifier = Modifier) {
    val c = AdtTheme.colors
    val strong = kind == FileKind.ARCHIVE
    val bg = if (strong) c.accentSoft else c.surface
    val fg = if (strong) c.accentText else c.ink
    BoxWithConstraints(modifier.clip(AdtTheme.shape).background(bg), contentAlignment = Alignment.Center) {
        val side = if (maxWidth < maxHeight) maxWidth else maxHeight
        val shortExt = ext.substringAfterLast('.').uppercase()
        if (kind == FileKind.OTHER && shortExt.isNotEmpty() && shortExt.length <= 4) {
            Txt(shortExt, if (side > 72.dp) AdtTheme.type.title else AdtTheme.type.label, color = fg, maxLines = 1)
        } else {
            AdtIcon(fileKindIcon(kind), null, tint = fg, size = side * 0.5f)
        }
    }
}

/** Görsel / video / APK küçük resmi (coil; APK simgesi uygulamanın kendi fetcher'ından gelir). */
@Composable
fun FileThumbImage(path: String, modified: Long, kind: FileKind, modifier: Modifier = Modifier, sizePx: Int = 256) {
    val context = LocalContext.current
    val request = remember(path, modified, sizePx) {
        ImageRequest.Builder(context)
            .data(File(path))
            .size(sizePx)
            .memoryCacheKey("thumb:$sizePx:$path:$modified")
            .crossfade(true)
            .build()
    }
    AsyncImage(
        model = request,
        contentDescription = null,
        contentScale = if (kind == FileKind.APK) ContentScale.Fit else ContentScale.Crop,
        modifier = modifier
            .clip(AdtTheme.shape)
            .then(if (kind == FileKind.APK) Modifier.padding(4.dp) else Modifier),
    )
}

/** Satırdaki simge ya da küçük resim. Klasör: yeşil dolu klasör. */
@Composable
fun FileThumb(item: FileItem, size: Dp, showThumb: Boolean, modifier: Modifier = Modifier) {
    val c = AdtTheme.colors
    Box(
        modifier.size(size).alpha(if (item.hidden) 0.5f else 1f),
        contentAlignment = Alignment.Center,
    ) {
        if (item.isDir) {
            AdtIcon(AdtIcons.FolderFilled, null, tint = c.accent, size = size * 0.78f)
        } else {
            FileKindTile(item.kind, item.ext, Modifier.matchParentSize())
            if (showThumb && fileKindHasThumb(item.kind)) {
                FileThumbImage(item.path, item.modified, item.kind, Modifier.matchParentSize())
            }
        }
    }
}

/** Seçim kutusu: boşken mürekkep çerçeve, seçiliyken yeşil dolu + tik. */
@Composable
fun SelectMark(selected: Boolean, modifier: Modifier = Modifier) {
    val c = AdtTheme.colors
    Box(
        modifier
            .size(24.dp)
            .clip(AdtTheme.pillShape)
            .background(if (selected) c.accent else c.paper.copy(alpha = 0.85f))
            .border(1.5.dp, if (selected) c.accent else c.faint, AdtTheme.pillShape),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) AdtIcon(AdtIcons.Check, null, tint = c.onAccent, size = 16.dp)
    }
}

/**
 * Genel liste satırı çerçevesi (dosya ve arşiv girdisi satırları bunu kullanır).
 * Seçiliyken zemin hafif yeşil, solda yeşil şerit.
 */
@Composable
fun FileListRowFrame(
    title: String,
    subtitle: String,
    selected: Boolean,
    selectionMode: Boolean,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    onMore: (() -> Unit)? = null,
    badge: ImageVector? = null,
    trailing: (@Composable () -> Unit)? = null,
    leading: @Composable () -> Unit,
) {
    val c = AdtTheme.colors
    val accent = c.accent
    Row(
        modifier
            .fillMaxWidth()
            // Büyük yazıda satır uzar; sabit yükseklik alt yazıyı kesiyordu.
            .heightIn(min = 68.dp)
            .background(if (selected) c.tint(0.10f) else Color.Transparent)
            .drawBehind { if (selected) drawRect(accent, size = Size(4.dp.toPx(), size.height)) }
            .pressRow(
                role = null, selected = if (selectionMode) selected else null,
                onLongClick = onLongClick, onClick = onClick,
            )
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Spacer(Modifier.width(16.dp))
        leading()
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Txt(title, AdtTheme.type.bodyStrong, maxLines = 1, modifier = Modifier.weight(1f, fill = false))
                if (badge != null) {
                    Spacer(Modifier.width(6.dp))
                    AdtIcon(badge, null, tint = c.muted, size = 14.dp)
                }
            }
            Spacer(Modifier.height(2.dp))
            Txt(subtitle, AdtTheme.type.caption, color = c.muted, maxLines = 1)
        }
        if (trailing != null) trailing()
        when {
            selectionMode -> {
                Spacer(Modifier.width(8.dp))
                SelectMark(selected)
                Spacer(Modifier.width(18.dp))
            }
            onMore != null -> IconBtn(AdtIcons.More, "Seçenekler", onMore, tint = c.muted, iconSize = 20.dp)
            else -> Spacer(Modifier.width(16.dp))
        }
    }
}

/** Dosya listesi satırı. */
@Composable
fun FileRow(
    item: FileItem,
    selected: Boolean,
    selectionMode: Boolean,
    showThumb: Boolean,
    showCount: Boolean,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)?,
    onMore: (() -> Unit)?,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    trailing: (@Composable () -> Unit)? = null,
    showFolderSize: Boolean = false,
) {
    FileListRowFrame(
        title = item.name,
        subtitle = subtitle ?: if (item.isDir) folderSubtitle(item, showCount, showFolderSize) else fileItemSubtitle(item, showCount),
        selected = selected,
        selectionMode = selectionMode,
        onClick = onClick,
        onLongClick = onLongClick,
        modifier = modifier,
        onMore = onMore,
        badge = if (item.isSymlink) AdtIcons.Link else null,
        trailing = trailing,
    ) {
        FileThumb(item, 44.dp, showThumb)
    }
}

/** Izgara görünümü hücresi. */
@Composable
fun FileGridCell(
    item: FileItem,
    selected: Boolean,
    selectionMode: Boolean,
    showThumb: Boolean,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val c = AdtTheme.colors
    val shape = AdtTheme.shape
    Column(
        modifier
            .clip(shape)
            .background(if (selected) c.tint(0.12f) else Color.Transparent)
            .border(2.dp, if (selected) c.accent else Color.Transparent, shape)
            .press(
                role = null, selected = if (selectionMode) selected else null,
                onLongClick = onLongClick, onClick = onClick,
            )
            .padding(6.dp),
    ) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(1f).alpha(if (item.hidden) 0.5f else 1f),
            contentAlignment = Alignment.Center,
        ) {
            if (item.isDir) {
                AdtIcon(AdtIcons.FolderFilled, null, tint = c.accent, size = 64.dp)
            } else {
                FileKindTile(item.kind, item.ext, Modifier.matchParentSize())
                if (showThumb && fileKindHasThumb(item.kind)) {
                    FileThumbImage(item.path, item.modified, item.kind, Modifier.matchParentSize(), sizePx = 384)
                }
            }
            if (selectionMode) SelectMark(selected, Modifier.align(Alignment.TopEnd).padding(4.dp))
        }
        Spacer(Modifier.height(6.dp))
        Txt(item.name, AdtTheme.type.caption, maxLines = 2, modifier = Modifier.fillMaxWidth())
    }
}

/**
 * Yatay kaydırılan kırıntı yolu: "Dahili bellek / Download / x". Her parça tıklanır;
 * uzun basma [onLongClick]. Yol değişince sona kayar.
 */
@Composable
fun PathCrumbs(
    labels: List<String>,
    onSegment: (Int) -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
) {
    val c = AdtTheme.colors
    val scroll = rememberScrollState()
    LaunchedEffect(labels) {
        snapshotFlow { scroll.maxValue }.collect { if (it > 0 && it < Int.MAX_VALUE) scroll.scrollTo(it) }
    }
    Row(
        modifier.fillMaxWidth().horizontalScroll(scroll),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Start,
    ) {
        labels.forEachIndexed { i, label ->
            val last = i == labels.lastIndex
            if (i > 0) Txt("/", AdtTheme.type.caption, color = c.faint, modifier = Modifier.padding(horizontal = 6.dp))
            Txt(
                label,
                if (last) AdtTheme.type.label else AdtTheme.type.caption,
                color = if (last) c.ink else c.muted,
                maxLines = 1,
                modifier = Modifier
                    .press(onLongClick = onLongClick, onClick = { onSegment(i) })
                    .padding(vertical = 14.dp),
            )
        }
        Spacer(Modifier.width(20.dp))
    }
}

/** Alt eylem çubuğundaki simge + etiket hücresi. */
@Composable
fun BarAction(icon: ImageVector, label: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val c = AdtTheme.colors
    Column(
        modifier
            .heightIn(min = 64.dp)
            .press(enabled = enabled, onClick = onClick)
            .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        AdtIcon(icon, null, tint = if (enabled) c.ink else c.line, size = 22.dp)
        Spacer(Modifier.height(4.dp))
        Txt(label, AdtTheme.type.caption, color = if (enabled) c.muted else c.faint.copy(alpha = 0.6f), maxLines = 1)
    }
}

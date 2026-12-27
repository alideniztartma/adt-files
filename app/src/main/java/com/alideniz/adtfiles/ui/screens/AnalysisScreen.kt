package com.alideniz.adtfiles.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.alideniz.adtfiles.core.BigFile
import com.alideniz.adtfiles.core.DirNode
import com.alideniz.adtfiles.core.StorageReport
import com.alideniz.adtfiles.core.StorageScan
import com.alideniz.adtfiles.data.FileItem
import com.alideniz.adtfiles.data.FileKind
import com.alideniz.adtfiles.data.FileRepo
import com.alideniz.adtfiles.data.Prefs
import com.alideniz.adtfiles.data.StorageVolumeInfo
import com.alideniz.adtfiles.ui.AppSheet
import com.alideniz.adtfiles.ui.AppState
import com.alideniz.adtfiles.ui.Screen
import com.alideniz.adtfiles.ui.components.BarAction
import com.alideniz.adtfiles.ui.components.FileRow
import com.alideniz.adtfiles.ui.components.IconBtn
import com.alideniz.adtfiles.ui.components.Line
import com.alideniz.adtfiles.ui.components.LoadingBlock
import com.alideniz.adtfiles.ui.components.MessageBlock
import com.alideniz.adtfiles.ui.components.ScreenHeader
import com.alideniz.adtfiles.ui.components.Txt
import com.alideniz.adtfiles.ui.components.fileKindIcon
import com.alideniz.adtfiles.ui.components.pressRow
import com.alideniz.adtfiles.ui.components.AccentIcon
import com.alideniz.adtfiles.ui.components.CardRow
import com.alideniz.adtfiles.ui.components.GroupCard
import com.alideniz.adtfiles.ui.components.GroupLabel
import com.alideniz.adtfiles.ui.icons.AdtIcon
import com.alideniz.adtfiles.ui.icons.AdtIcons
import com.alideniz.adtfiles.ui.theme.AdtTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.File

/** Analiz içindeki görünüm. */
private sealed interface AnView {
    data object Overview : AnView
    data class Files(val kind: FileKind?) : AnView
    data class Folder(val node: DirNode) : AnView
    data object Twins : AnView
}

internal fun kindLabel(k: FileKind): String = when (k) {
    FileKind.FOLDER -> "Klasörler"
    FileKind.ARCHIVE -> "Arşivler"
    FileKind.IMAGE -> "Görseller"
    FileKind.VIDEO -> "Videolar"
    FileKind.AUDIO -> "Sesler"
    FileKind.TEXT -> "Metinler"
    FileKind.CODE -> "Kod"
    FileKind.PDF -> "PDF"
    FileKind.DOC -> "Belgeler"
    FileKind.SHEET -> "Tablolar"
    FileKind.SLIDE -> "Sunumlar"
    FileKind.APK -> "Uygulama paketleri"
    FileKind.FONT -> "Yazı tipleri"
    FileKind.EBOOK -> "E-kitaplar"
    FileKind.OTHER -> "Diğer"
}

/** Depolama analizi: ne, nerede, ne kadar yer kaplıyor. Tek tarama; sonuç uygulama açıkken saklanır. */
@Composable
fun AnalysisScreen(state: AppState, root: String) {
    var rescan by remember { mutableIntStateOf(0) }
    var progress by remember { mutableStateOf(0 to 0L) }
    val cached = state.analysis?.takeIf { it.first == root }?.second

    LaunchedEffect(root, rescan) {
        if (state.analysis?.first == root) return@LaunchedEffect
        val r = withContext(Dispatchers.IO) {
            var last = 0L
            StorageScan.scan(
                File(root), { FileRepo.kindOf(it, false) }, isCancelled = { !isActive },
                onProgress = { f, b ->
                    val now = System.nanoTime()
                    if (now - last > 80_000_000L) { last = now; progress = f to b }
                },
            )
        }
        state.analysis = root to r
    }
    AnalysisContent(
        state, root, cached, progress,
        volume = state.volumes.firstOrNull { it.path.trimEnd('/') == root.trimEnd('/') },
        onRescan = { progress = 0 to 0L; state.analysis = null; rescan++ },
    )
}

@Composable
internal fun AnalysisContent(
    state: AppState, root: String, report: StorageReport<FileKind>?, progress: Pair<Int, Long>,
    volume: StorageVolumeInfo?, onRescan: () -> Unit,
) {
    val c = AdtTheme.colors
    var views by remember(root) { mutableStateOf(listOf<AnView>(AnView.Overview)) }
    var selection by remember { mutableStateOf<Set<String>>(emptySet()) }
    // Silinen dosyalar taramayı tekrarlamadan listeden düşer.
    var gone by remember(report) { mutableStateOf<Set<String>>(emptySet()) }
    val tick = state.refreshTick
    LaunchedEffect(tick, report) {
        val r = report ?: return@LaunchedEffect
        gone = withContext(Dispatchers.IO) {
            (r.largest + r.kinds.flatMap { it.largest }).asSequence().map { it.path }.distinct().filterNot { File(it).exists() }.toSet()
        }
        selection = selection - gone
    }
    val view = views.last()
    val selecting = selection.isNotEmpty()
    fun back() {
        when {
            selecting -> selection = emptySet()
            views.size > 1 -> views = views.dropLast(1)
            else -> state.pop()
        }
    }
    BackHandler(enabled = selecting || views.size > 1) { back() }
    fun open(v: AnView) { views = views + v }

    val rootName = volume?.label ?: File(root).name.ifEmpty { root }
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    Column(Modifier.fillMaxSize().background(c.paper)) {
        if (selecting) {
            ScreenHeader(
                "${selection.size} seçili", { selection = emptySet() },
                backIcon = AdtIcons.Close, backLabel = "Seçimi kapat", titleColor = c.accentText,
            )
        } else {
            ScreenHeader(
                when (view) {
                    AnView.Overview -> "Depolama"
                    is AnView.Files -> view.kind?.let { kindLabel(it) } ?: "Büyük dosyalar"
                    is AnView.Folder -> view.node.name.ifEmpty { rootName }
                    AnView.Twins -> "Aynı dosyalar"
                },
                { back() },
                side = when (view) {
                    AnView.Overview -> rootName
                    is AnView.Files -> null
                    is AnView.Folder -> FileRepo.formatSize(view.node.bytes)
                    AnView.Twins -> null
                },
            ) {
                if (view is AnView.Folder) IconBtn(AdtIcons.FolderOpen, "Klasörü aç", { state.goToDir(view.node.path) })
                if (report != null) IconBtn(AdtIcons.Refresh, "Yeniden tara", { state.duplicates = null; views = listOf(AnView.Overview); onRescan() })
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (view == AnView.Twins) {
                TwinsContent(state, root, selection, gone, if (selecting) 16.dp else navBottom + 32.dp) { selection = it }
            } else if (report == null) {
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    LoadingBlock()
                    Txt("Taranıyor…", AdtTheme.type.title)
                    Spacer(Modifier.height(6.dp))
                    Txt("${progress.first} dosya · ${FileRepo.formatSize(progress.second)}", AdtTheme.type.body, color = c.muted)
                }
            } else {
                LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = if (selecting) 16.dp else navBottom + 32.dp),
                ) {
                    val files: (List<BigFile>) -> Unit = { list ->
                        bigFiles(state, list.filterNot { it.path in gone }, selection) { p ->
                            selection = if (p in selection) selection - p else selection + p
                        }
                    }
                    when (view) {
                        AnView.Twins -> Unit // yukarıda ayrı çizilir
                        AnView.Overview -> {
                            item(key = "ozet") { Summary(report, volume, onTrash = { state.openTool(Screen.Trash) }) }
                            if (report.root.files > 1) item(key = "ayni") {
                                Spacer(Modifier.height(16.dp))
                                GroupCard {
                                    CardRow(
                                        "Aynı dosyaları bul", { open(AnView.Twins) }, icon = AdtIcons.Copy,
                                        subtitle = "İçeriği birebir aynı olan kopyaları gösterir, istediğini silersin",
                                    )
                                }
                            }
                            if (report.root.files == 0) {
                                item(key = "bos") { MessageBlock("Burası boş", "Sayılacak dosya yok.", icon = AdtIcons.FolderOpen) }
                            } else {
                                section("Türler")
                                val top = report.kinds.first().bytes
                                items(report.kinds, key = { "k:${it.kind}" }) { k ->
                                    UsageRow(
                                        fileKindIcon(k.kind), kindLabel(k.kind), "${k.count} dosya", k.bytes, top,
                                    ) { open(AnView.Files(k.kind)) }
                                }
                                if (report.root.children.isNotEmpty()) {
                                    section("Klasörler", if (report.root.children.size > 6) ({ open(AnView.Folder(report.root)) }) else null)
                                    folders(report.root, 6) { open(AnView.Folder(it)) }
                                }
                                section("En büyük dosyalar", if (report.largest.size > 8) ({ open(AnView.Files(null)) }) else null)
                                files(report.largest.take(8))
                            }
                        }
                        is AnView.Files -> {
                            val list = if (view.kind == null) report.largest else report.kinds.firstOrNull { it.kind == view.kind }?.largest.orEmpty()
                            files(list)
                        }
                        is AnView.Folder -> {
                            folders(view.node, Int.MAX_VALUE) { open(AnView.Folder(it)) }
                            if (view.node.ownBytes > 0) item(key = "kendi") {
                                UsageRow(
                                    AdtIcons.File, "Bu klasördeki dosyalar", null, view.node.ownBytes,
                                    maxOf(view.node.ownBytes, view.node.children.firstOrNull()?.bytes ?: 0L),
                                ) { state.goToDir(view.node.path) }
                            }
                        }
                    }
                }
            }
        }
        if (selecting) {
            Column(Modifier.fillMaxWidth().background(c.paper).navigationBarsPadding()) {
                Line()
                Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
                    BarAction(AdtIcons.Trash, "Sil", { state.delete(selection.toList()) }, Modifier.weight(1f))
                    BarAction(AdtIcons.Compress, "Sıkıştır", { state.compress(selection.toList()); selection = emptySet() }, Modifier.weight(1f))
                    BarAction(AdtIcons.Share, "Paylaş", { state.share(selection.toList()) }, Modifier.weight(1f))
                }
            }
        }
    }
}

private fun LazyListScope.section(title: String, onAll: (() -> Unit)? = null) {
    item(key = "b:$title") {
        GroupLabel(title, action = if (onAll != null) "Tümü" else null, onAction = onAll)
    }
}

private fun LazyListScope.folders(node: DirNode, limit: Int, onOpen: (DirNode) -> Unit) {
    val list = node.children.take(limit)
    val top = maxOf(node.children.firstOrNull()?.bytes ?: 0L, if (limit == Int.MAX_VALUE) node.ownBytes else 0L)
    items(list, key = { "d:" + it.path }) { d ->
        UsageRow(AdtIcons.FolderFilled, d.name, "${d.files} dosya", d.bytes, top, folder = true) { onOpen(d) }
    }
}

private fun LazyListScope.bigFiles(state: AppState, list: List<BigFile>, selection: Set<String>, onToggle: (String) -> Unit) {
    items(list, key = { "f:" + it.path }) { f ->
        val thumbs by Prefs.showThumbnails.collectAsState()
        val item = remember(f) {
            FileItem(
                path = f.path, name = f.name, isDir = false, size = f.size, modified = f.modified, hidden = false,
                kind = FileRepo.kindOf(f.name, false), ext = FileRepo.extOf(f.name),
            )
        }
        FileRow(
            item = item, selected = f.path in selection, selectionMode = selection.isNotEmpty(), showThumb = thumbs, showCount = false,
            subtitle = "${FileRepo.formatSize(f.size)} · ${f.path.substringBeforeLast('/').substringAfterLast('/')}",
            onClick = { if (selection.isNotEmpty()) onToggle(f.path) else state.openItem(item, listOf(item)) },
            onLongClick = { onToggle(f.path) },
            onMore = { state.sheet = AppSheet.Item(item) },
        )
    }
}

/** Üstteki özet: büyük rakam, dolu/boş çubuğu, çöp. */
@Composable
private fun Summary(report: StorageReport<FileKind>, volume: StorageVolumeInfo?, onTrash: () -> Unit) {
    val c = AdtTheme.colors
    Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 20.dp)) {
        if (volume != null && volume.totalBytes > 0) {
            val used = volume.totalBytes - volume.freeBytes
            Txt(FileRepo.formatSize(volume.freeBytes), AdtTheme.type.display, maxLines = 1)
            Txt("boş · toplam ${FileRepo.formatSize(volume.totalBytes)}", AdtTheme.type.body, color = c.muted)
            Spacer(Modifier.height(14.dp))
            Meter(used.toFloat() / volume.totalBytes, 10)
            Spacer(Modifier.height(8.dp))
            Txt(
                "Dosyaların ${FileRepo.formatSize(report.root.bytes)}, ${if (volume.isPrimary) "uygulamalar ve sistem" else "diğer"} ${FileRepo.formatSize((used - report.root.bytes - report.trashBytes).coerceAtLeast(0))}",
                AdtTheme.type.caption, color = c.muted,
            )
        } else {
            Txt(FileRepo.formatSize(report.root.bytes), AdtTheme.type.display, maxLines = 1)
            Txt("${report.root.files} dosya", AdtTheme.type.body, color = c.muted)
        }
        if (report.unreadable > 0) {
            Txt("Android'in kapalı tuttuğu ${report.unreadable} klasör sayılmadı.", AdtTheme.type.caption, color = c.muted, modifier = Modifier.padding(top = 4.dp))
        }
        if (report.trashBytes > 0) {
            Spacer(Modifier.height(12.dp))
            Row(
                Modifier.fillMaxWidth().heightIn(min = 52.dp).clip(AdtTheme.shape).background(c.surface).pressRow(label = "Çöp kutusunu aç", onClick = onTrash).padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AdtIcon(AdtIcons.Trash, null, size = 20.dp)
                Spacer(Modifier.width(12.dp))
                Txt("Çöp kutusunda ${FileRepo.formatSize(report.trashBytes)}", AdtTheme.type.bodyStrong, modifier = Modifier.weight(1f))
                AdtIcon(AdtIcons.ChevronRight, null, tint = c.muted, size = 18.dp)
            }
        }
    }
}

@Composable
private fun Meter(fraction: Float, height: Int, modifier: Modifier = Modifier) {
    val c = AdtTheme.colors
    Box(modifier.fillMaxWidth().height(height.dp).clip(AdtTheme.pillShape).background(c.line)) {
        Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).height(height.dp).clip(AdtTheme.pillShape).background(c.accent))
    }
}

/** Simge, ad, boyut ve en büyüğe göre oran çubuğu. */
@Composable
private fun UsageRow(
    icon: ImageVector, title: String, detail: String?, bytes: Long, max: Long, folder: Boolean = false, onClick: () -> Unit,
) {
    val c = AdtTheme.colors
    Row(
        Modifier.fillMaxWidth().heightIn(min = 60.dp).pressRow(role = null, onClick = onClick).padding(horizontal = 20.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (folder) Box(Modifier.size(38.dp), contentAlignment = Alignment.Center) { AdtIcon(icon, null, tint = c.accent, size = 30.dp) }
        else AccentIcon(icon)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.Bottom) {
                Txt(title, AdtTheme.type.bodyStrong, maxLines = 1, modifier = Modifier.weight(1f))
                Spacer(Modifier.width(10.dp))
                Txt(FileRepo.formatSize(bytes), AdtTheme.type.bodyStrong, maxLines = 1)
            }
            Spacer(Modifier.height(6.dp))
            Meter(if (max > 0) (bytes.toFloat() / max).coerceAtLeast(0.004f) else 0f, 4)
            if (detail != null) {
                Spacer(Modifier.height(4.dp))
                Txt(detail, AdtTheme.type.caption, color = c.muted, maxLines = 1)
            }
        }
    }
}

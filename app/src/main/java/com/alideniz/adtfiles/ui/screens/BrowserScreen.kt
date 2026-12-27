package com.alideniz.adtfiles.ui.screens

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import com.alideniz.adtfiles.archive.ArchiveEngine
import com.alideniz.adtfiles.data.FileItem
import com.alideniz.adtfiles.data.FileKind
import com.alideniz.adtfiles.data.FileRepo
import com.alideniz.adtfiles.data.Prefs
import com.alideniz.adtfiles.data.SortBy
import com.alideniz.adtfiles.ui.AppSheet
import com.alideniz.adtfiles.ui.AppState
import com.alideniz.adtfiles.ui.components.BarAction
import com.alideniz.adtfiles.ui.components.Btn
import com.alideniz.adtfiles.ui.components.BtnStyle
import com.alideniz.adtfiles.ui.components.FileGridCell
import com.alideniz.adtfiles.ui.components.FileRow
import com.alideniz.adtfiles.ui.components.IconBtn
import com.alideniz.adtfiles.ui.components.Line
import com.alideniz.adtfiles.ui.components.SkeletonRows
import com.alideniz.adtfiles.ui.components.MessageBlock
import com.alideniz.adtfiles.ui.components.PathCrumbs
import com.alideniz.adtfiles.ui.components.TextBtn
import com.alideniz.adtfiles.ui.components.Txt
import com.alideniz.adtfiles.ui.components.press
import com.alideniz.adtfiles.ui.icons.AdtIcon
import com.alideniz.adtfiles.ui.icons.AdtIcons
import com.alideniz.adtfiles.ui.theme.AdtTheme
import kotlinx.coroutines.CancellationException
import java.io.File

/** Ana dosya tarayıcısı (ZArchiver UX'i, ADT Minimal görünümü). */
@Composable
fun BrowserScreen(state: AppState, dir: String) {
    val c = AdtTheme.colors
    val showHidden by Prefs.showHidden.collectAsState()
    val sort by Prefs.sort.collectAsState()
    val viewMode by Prefs.viewMode.collectAsState()
    val showThumbs by Prefs.showThumbnails.collectAsState()
    val showCount by Prefs.showFolderCount.collectAsState()
    val showSize by Prefs.showFolderSize.collectAsState()
    val tick = state.refreshTick

    var items by remember(dir) { mutableStateOf<List<FileItem>?>(null) }
    var error by remember(dir) { mutableStateOf<String?>(null) }
    var grantPath by remember(dir) { mutableStateOf<String?>(null) }

    // Öğe sayıları listeyi bekletmez (görünen satırlar kendi sayısını ister); yalnızca boyuta göre
    // sıralamada klasörler sayıya göre dizildiği için baştan gerekir.
    val countFirst = sort.by == SortBy.SIZE
    LaunchedEffect(dir, showHidden, sort, tick) {
        try {
            val list = FileRepo.list(dir, showHidden, sort, countFirst)
            items = list
            error = null
            grantPath = null
            state.currentItems = list
        } catch (e: CancellationException) {
            throw e
        } catch (e: com.alideniz.adtfiles.data.Saf.AccessRequired) {
            grantPath = e.grantPath
            error = null
            items = emptyList()
            state.currentItems = emptyList()
        } catch (e: SecurityException) {
            error = "Bu klasöre erişim izni yok."
            items = emptyList()
            state.currentItems = emptyList()
        } catch (e: Exception) {
            error = e.message ?: "Klasör okunamadı."
            items = emptyList()
            state.currentItems = emptyList()
        }
    }

    val selection = state.selection
    val selectionMode = selection.isNotEmpty()
    val clip = state.clipboard
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val hasBottomBar = selectionMode || clip != null
    val listBottom = if (hasBottomBar) 24.dp else navBottom + 104.dp

    Column(Modifier.fillMaxSize().background(c.paper)) {
        if (selectionMode) BrowserSelectionHeader(state, selection.size)
        else BrowserHeader(state, dir, items?.size)

        Box(Modifier.weight(1f).fillMaxWidth()) {
            val list = items
            FolderEnter(state, dir, ready = list != null) {
                when {
                    list == null -> SkeletonRows()
                    grantPath != null -> MessageBlock(
                        "Bu klasörü kullan",
                        "Android, bu klasöre yalnızca senin iznin ile girmeye izin veriyor. " +
                            "Açılan pencerede alttaki “BU KLASÖRÜ KULLAN” düğmesine, sonra “İZİN VER”e dokun.",
                        icon = AdtIcons.Lock,
                        action = "İzin ver", onAction = { grantPath?.let { state.requestSafAccess(it) } },
                    )
                    error != null -> MessageBlock(
                        "Açılamadı", error ?: "", icon = AdtIcons.Warning,
                        action = "Yenile", onAction = { state.refresh() },
                    )
                    list.isEmpty() -> MessageBlock(
                        "Klasör boş",
                        if (showHidden) "Burada hiç dosya yok." else "Burada dosya yok. Gizli dosyalar gizleniyor olabilir.",
                        icon = AdtIcons.FolderOpen,
                    )
                    viewMode == "grid" -> BrowserGrid(state, dir, list, showThumbs, listBottom)
                    else -> BrowserList(state, dir, list, showThumbs, showCount, showSize, listBottom)
                }
            }

            if (!selectionMode) {
                Box(
                    Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = 20.dp, bottom = if (hasBottomBar) 16.dp else navBottom + 20.dp)
                        .size(58.dp)
                        .clip(AdtTheme.cardShape)
                        .background(c.accent)
                        .press(label = "Oluştur", onClick = { state.sheet = AppSheet.Create(dir) }),
                    contentAlignment = Alignment.Center,
                ) {
                    AdtIcon(AdtIcons.Plus, "Oluştur", tint = c.onAccent, size = 26.dp)
                }
            }
        }

        if (selectionMode) BrowserSelectionBar(state)
        else if (clip != null) BrowserPasteBar(state, dir, clip.paths.size, clip.cut)
    }
}

/** Klasöre girerken içerik hafifçe yana kayarak belirir: içeri sağdan, yukarı soldan. */
@Composable
private fun FolderEnter(state: AppState, dir: String, ready: Boolean, content: @Composable () -> Unit) {
    val reduce = AdtTheme.reduceMotion
    val deeper = remember(dir) { state.lastDirMove >= 0 }
    val moved = remember(dir) { state.lastDirMove != 0 }
    val t = remember(dir) { Animatable(if (reduce || !moved) 1f else 0f) }
    LaunchedEffect(dir, ready) { if (ready && t.value < 1f) t.animateTo(1f, tween(200, easing = FastOutSlowInEasing)) }
    Box(
        Modifier.fillMaxSize().graphicsLayer {
            val left = 1f - t.value
            alpha = if (ready) t.value else 1f
            translationX = left * 28.dp.toPx() * (if (deeper) 1f else -1f)
        },
    ) { content() }
}

@Composable
private fun BrowserHeader(state: AppState, dir: String, count: Int?) {
    val c = AdtTheme.colors
    val viewMode by Prefs.viewMode.collectAsState()
    val crumbs = remember(dir, state.volumes) { state.crumbsFor(dir) }
    val title = crumbs.lastOrNull()?.first ?: File(dir).name
    Column(Modifier.fillMaxWidth().background(c.paper).statusBarsPadding()) {
        Row(
            Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconBtn(AdtIcons.Menu, "Menü", { state.drawerOpen = true })
            Spacer(Modifier.weight(1f))
            IconBtn(AdtIcons.Search, "Ara", { state.openSearch(dir) })
            IconBtn(AdtIcons.Sort, "Sırala", { state.sheet = AppSheet.Sort })
            IconBtn(
                if (viewMode == "grid") AdtIcons.ListView else AdtIcons.Grid,
                if (viewMode == "grid") "Liste görünümü" else "Izgara görünümü",
                { Prefs.setViewMode(if (viewMode == "grid") "list" else "grid") },
            )
            IconBtn(AdtIcons.More, "Menü", { state.sheet = AppSheet.BrowserMenu(dir) })
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalAlignment = Alignment.Bottom) {
            Txt(title, AdtTheme.type.headline, maxLines = 1, modifier = Modifier.weight(1f))
            if (count != null) {
                Spacer(Modifier.width(10.dp))
                Txt("$count öğe", AdtTheme.type.caption, color = c.muted, maxLines = 1, modifier = Modifier.padding(bottom = 3.dp))
            }
        }
        PathCrumbs(
            labels = crumbs.map { it.first },
            onSegment = { i -> crumbs.getOrNull(i)?.let { state.goToDir(it.second) } },
            modifier = Modifier.padding(start = 20.dp),
            onLongClick = { state.copyPath(dir) },
        )
        Line()
    }
}

@Composable
internal fun BrowserSelectionHeader(state: AppState, count: Int) {
    val c = AdtTheme.colors
    Column(Modifier.fillMaxWidth().background(c.paper).statusBarsPadding()) {
        Row(
            Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconBtn(AdtIcons.Close, "Seçimi kapat", { state.clearSelection() })
            Spacer(Modifier.weight(1f))
            IconBtn(AdtIcons.SelectAll, "Tümünü seç", { state.selectAll() })
            IconBtn(AdtIcons.Swap, "Seçimi tersine çevir", { state.invertSelection() })
        }
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 12.dp), verticalAlignment = Alignment.Bottom) {
            Txt("$count", AdtTheme.type.headline, color = c.accentText)
            Spacer(Modifier.width(8.dp))
            Txt("seçili", AdtTheme.type.headline)
        }
        Line()
    }
}

@Composable
private fun BrowserList(
    state: AppState,
    dir: String,
    list: List<FileItem>,
    showThumbs: Boolean,
    showCount: Boolean,
    showSize: Boolean,
    bottom: androidx.compose.ui.unit.Dp,
) {
    val listState = remember(dir) {
        val s = state.scrollMemory[dir]
        LazyListState(s?.first ?: 0, s?.second ?: 0)
    }
    DisposableEffect(dir, listState) {
        onDispose { state.scrollMemory[dir] = listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset }
    }
    val selection = state.selection
    val selectionMode = selection.isNotEmpty()
    val reduce = AdtTheme.reduceMotion
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 4.dp, bottom = bottom),
    ) {
        items(list, key = { it.path }) { item ->
            FileRow(
                item = item,
                selected = item.path in selection,
                selectionMode = selectionMode,
                showThumb = showThumbs,
                showCount = showCount,
                showFolderSize = showSize,
                modifier = if (reduce) Modifier else Modifier.animateItem(fadeInSpec = null, placementSpec = tween(220), fadeOutSpec = tween(140)),
                onClick = {
                    if (state.selection.isNotEmpty()) state.toggleSelect(item.path) else state.openItem(item, list)
                },
                onLongClick = {
                    if (state.selection.isNotEmpty()) state.selectRange(list, item.path) else state.toggleSelect(item.path)
                },
                onMore = { state.sheet = AppSheet.Item(item) },
            )
        }
    }
}

@Composable
private fun BrowserGrid(
    state: AppState,
    dir: String,
    list: List<FileItem>,
    showThumbs: Boolean,
    bottom: androidx.compose.ui.unit.Dp,
) {
    val gridState = remember(dir) {
        val s = state.scrollMemory[dir]
        LazyGridState(s?.first ?: 0, s?.second ?: 0)
    }
    DisposableEffect(dir, gridState) {
        onDispose { state.scrollMemory[dir] = gridState.firstVisibleItemIndex to gridState.firstVisibleItemScrollOffset }
    }
    val selection = state.selection
    val selectionMode = selection.isNotEmpty()
    LazyVerticalGrid(
        columns = GridCells.Adaptive(104.dp),
        state = gridState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 10.dp, end = 10.dp, top = 10.dp, bottom = bottom),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        items(count = list.size, key = { list[it].path }) { index ->
            val item = list[index]
            FileGridCell(
                item = item,
                selected = item.path in selection,
                selectionMode = selectionMode,
                showThumb = showThumbs,
                onClick = {
                    if (state.selection.isNotEmpty()) state.toggleSelect(item.path) else state.openItem(item, list)
                },
                onLongClick = {
                    if (state.selection.isNotEmpty()) state.selectRange(list, item.path) else state.toggleSelect(item.path)
                },
            )
        }
    }
}

/** Seçim modunda alttaki eylem çubuğu. */
@Composable
internal fun BrowserSelectionBar(state: AppState) {
    val c = AdtTheme.colors
    val paths = state.selection.toList()
    // Listede zaten bilinen türler kullanılır: 10.000 seçili dosyada diske tek tek sormak arayüzü dondururdu.
    val items = state.currentItems
    val archives = remember(state.selection, items) {
        val sel = state.selection
        items.filter { !it.isDir && it.kind != FileKind.APK && it.path in sel && ArchiveEngine.isArchive(it.path) }.map { it.path }
    }
    Column(Modifier.fillMaxWidth().background(c.paper).navigationBarsPadding()) {
        Line()
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
            BarAction(AdtIcons.Copy, "Kopyala", { state.copyToClipboard(paths, cut = false) }, Modifier.weight(1f))
            BarAction(AdtIcons.Cut, "Kes", { state.copyToClipboard(paths, cut = true) }, Modifier.weight(1f))
            BarAction(AdtIcons.Trash, "Sil", { state.delete(paths) }, Modifier.weight(1f))
            BarAction(AdtIcons.Compress, "Sıkıştır", { state.compress(paths) }, Modifier.weight(1f))
            if (archives.isNotEmpty()) {
                BarAction(AdtIcons.Extract, "Çıkar", { state.sheet = AppSheet.BatchExtract(archives) }, Modifier.weight(1f))
            } else {
                BarAction(AdtIcons.Share, "Paylaş", { state.share(paths) }, Modifier.weight(1f))
            }
            BarAction(AdtIcons.More, "Diğer", { state.sheet = AppSheet.SelectionMore(paths) }, Modifier.weight(1f))
        }
    }
}

/** Pano doluyken alttaki "Buraya yapıştır / Vazgeç" çubuğu. */
@Composable
private fun BrowserPasteBar(state: AppState, dir: String, count: Int, cut: Boolean) {
    val c = AdtTheme.colors
    Column(Modifier.fillMaxWidth().background(c.ink).navigationBarsPadding()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AdtIcon(if (cut) AdtIcons.Cut else AdtIcons.Copy, null, tint = c.paper, size = 20.dp)
            Spacer(Modifier.width(12.dp))
            Txt(
                "$count öğe " + if (cut) "taşınacak" else "kopyalanacak",
                AdtTheme.type.bodyStrong, color = c.paper, maxLines = 1, modifier = Modifier.weight(1f),
            )
            TextBtn("Vazgeç", { state.clipboard = null }, color = c.paper.copy(alpha = 0.7f))
            Btn("Buraya yapıştır", { state.paste(dir) }, style = BtnStyle.ACCENT, height = 40.dp, icon = AdtIcons.Paste)
        }
    }
}

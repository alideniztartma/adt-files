package com.alideniz.adtfiles.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.alideniz.adtfiles.data.FileItem
import com.alideniz.adtfiles.data.FileKind
import com.alideniz.adtfiles.data.FileRepo
import com.alideniz.adtfiles.data.Prefs
import com.alideniz.adtfiles.data.RecentFiles
import com.alideniz.adtfiles.ui.AppSheet
import com.alideniz.adtfiles.ui.AppState
import com.alideniz.adtfiles.ui.components.Chip
import com.alideniz.adtfiles.ui.components.FileRow
import com.alideniz.adtfiles.ui.components.IconBtn
import com.alideniz.adtfiles.ui.components.LoadingBlock
import com.alideniz.adtfiles.ui.components.MessageBlock
import com.alideniz.adtfiles.ui.components.ScreenHeader
import com.alideniz.adtfiles.ui.components.Txt
import com.alideniz.adtfiles.ui.icons.AdtIcons
import com.alideniz.adtfiles.ui.theme.AdtTheme
import kotlinx.coroutines.CancellationException

private enum class RecentFilter(val label: String, val kinds: Set<FileKind>?) {
    ALL("Tümü", null),
    IMAGE("Görsel", setOf(FileKind.IMAGE)),
    VIDEO("Video", setOf(FileKind.VIDEO)),
    AUDIO("Ses", setOf(FileKind.AUDIO)),
    DOC("Belge", setOf(FileKind.TEXT, FileKind.PDF, FileKind.DOC, FileKind.SHEET, FileKind.SLIDE, FileKind.EBOOK, FileKind.CODE)),
    ARCHIVE("Arşiv", setOf(FileKind.ARCHIVE)),
    APK("APK", setOf(FileKind.APK)),
}

/** Son değişen dosyalar, güne göre. "Az önce indirdiğim dosya nerede?" sorusunun cevabı. */
@Composable
fun RecentScreen(state: AppState) {
    val context = LocalContext.current
    val showHidden by Prefs.showHidden.collectAsState()
    var items by remember { mutableStateOf<List<FileItem>?>(null) }
    var failed by remember { mutableStateOf(false) }
    val tick = state.refreshTick
    LaunchedEffect(tick, showHidden) {
        try {
            items = RecentFiles.load(context, showHidden)
            failed = false
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failed = true
        }
    }
    RecentContent(state, items, failed)
}

@Composable
internal fun RecentContent(state: AppState, items: List<FileItem>?, failed: Boolean) {
    val c = AdtTheme.colors
    val showThumbs by Prefs.showThumbnails.collectAsState()
    var filter by remember { mutableStateOf(RecentFilter.ALL) }
    val shown = remember(items, filter) { items?.filter { filter.kinds == null || it.kind in filter.kinds!! } }
    val groups = remember(shown) { shown?.groupBy { RecentFiles.dayLabel(it.modified) } }
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    Column(Modifier.fillMaxSize().background(c.paper)) {
        ScreenHeader("Son dosyalar", { state.pop() }, side = shown?.let { "${it.size} dosya" })
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            RecentFilter.entries.forEach { f -> Chip(f.label, f == filter, { filter = f }) }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                failed -> MessageBlock(
                    "Okunamadı", "Sistemin dosya dizinine ulaşılamadı.", icon = AdtIcons.Warning,
                    action = "Tekrar dene", onAction = { state.refresh() },
                )
                groups == null -> LoadingBlock()
                groups.isEmpty() -> MessageBlock(
                    if (filter == RecentFilter.ALL) "Henüz dosya yok" else "Bu türde dosya yok",
                    "İndirdiğin, çektiğin ya da değiştirdiğin dosyalar burada görünür.", icon = AdtIcons.History,
                )
                else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = navBottom + 24.dp)) {
                    groups.forEach { (day, list) ->
                        item(key = "g:$day") {
                            Txt(
                                day.uppercase(com.alideniz.adtfiles.core.TR_LOCALE), AdtTheme.type.label, color = c.muted, maxLines = 1,
                                modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 4.dp).semantics { heading() },
                            )
                        }
                        items(list, key = { it.path }) { item ->
                            FileRow(
                                item = item, selected = false, selectionMode = false, showThumb = showThumbs, showCount = false,
                                subtitle = "${item.path.substringBeforeLast('/').substringAfterLast('/')} · ${FileRepo.formatSize(item.size)}",
                                onClick = { state.openItem(item, shown.orEmpty()) },
                                onLongClick = { state.sheet = AppSheet.Item(item) },
                                onMore = { state.sheet = AppSheet.Item(item) },
                                trailing = {
                                    IconBtn(
                                        AdtIcons.FolderOpen, "Klasörüne git",
                                        { state.goToDir(item.path.substringBeforeLast('/')) }, tint = c.muted, iconSize = 20.dp,
                                    )
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

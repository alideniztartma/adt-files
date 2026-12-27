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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.alideniz.adtfiles.data.Category
import com.alideniz.adtfiles.data.FileItem
import com.alideniz.adtfiles.data.FileRepo
import com.alideniz.adtfiles.data.MediaIndex
import com.alideniz.adtfiles.data.Prefs
import com.alideniz.adtfiles.data.SortBy
import com.alideniz.adtfiles.data.SortSpec
import com.alideniz.adtfiles.ui.AppSheet
import com.alideniz.adtfiles.ui.AppState
import com.alideniz.adtfiles.ui.components.Chip
import com.alideniz.adtfiles.ui.components.FileGridCell
import com.alideniz.adtfiles.ui.components.FileRow
import com.alideniz.adtfiles.ui.components.MessageBlock
import com.alideniz.adtfiles.ui.components.ScreenHeader
import com.alideniz.adtfiles.ui.components.SkeletonRows
import com.alideniz.adtfiles.ui.icons.AdtIcons
import com.alideniz.adtfiles.ui.theme.AdtTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

fun categoryIcon(c: Category): ImageVector = when (c) {
    Category.IMAGE -> AdtIcons.Image
    Category.VIDEO -> AdtIcons.Video
    Category.AUDIO -> AdtIcons.Audio
    Category.DOC -> AdtIcons.Doc
    Category.ARCHIVE -> AdtIcons.Archive
    Category.APK -> AdtIcons.Apk
}

private enum class CatSort(val label: String, val spec: SortSpec) {
    NEW("En yeni", SortSpec(SortBy.DATE, ascending = false)),
    BIG("En büyük", SortSpec(SortBy.SIZE, ascending = false)),
    NAME("Ada göre", SortSpec(SortBy.NAME)),
}

/** Telefondaki tüm görseller, arşivler… Klasör klasör aramadan. */
@Composable
fun CategoryScreen(state: AppState, category: Category) {
    val context = LocalContext.current
    val showHidden by Prefs.showHidden.collectAsState()
    var items by remember(category) { mutableStateOf<List<FileItem>?>(null) }
    var failed by remember(category) { mutableStateOf(false) }
    LaunchedEffect(category, state.refreshTick, showHidden) {
        try {
            items = MediaIndex.load(context, category, showHidden)
            failed = false
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failed = true
        }
    }
    CategoryContent(state, category, items, failed)
}

@Composable
internal fun CategoryContent(state: AppState, category: Category, items: List<FileItem>?, failed: Boolean) {
    val c = AdtTheme.colors
    val showThumbs by Prefs.showThumbnails.collectAsState()
    var sort by rememberSaveable { mutableStateOf(CatSort.NEW) }
    val shown by produceState<List<FileItem>?>(null, items, sort) {
        value = items?.let { list -> withContext(Dispatchers.Default) { if (sort == CatSort.NEW) list.sortedByDescending { it.modified } else FileRepo.sorted(list, sort.spec) } }
    }
    LaunchedEffect(shown) { shown?.let { state.currentItems = it } }
    val selection = state.selection
    val selecting = selection.isNotEmpty()
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val total = remember(items) { items?.sumOf { it.size } ?: 0L }
    val bottom = if (selecting) 24.dp else navBottom + 24.dp

    fun click(item: FileItem) { if (state.selection.isNotEmpty()) state.toggleSelect(item.path) else state.openItem(item, shown.orEmpty()) }
    fun long(item: FileItem) { if (state.selection.isNotEmpty()) state.selectRange(shown.orEmpty(), item.path) else state.toggleSelect(item.path) }

    Column(Modifier.fillMaxSize().background(c.paper)) {
        if (selecting) BrowserSelectionHeader(state, selection.size)
        else ScreenHeader(category.label, { state.pop() }, side = items?.let { "${it.size} dosya · ${FileRepo.formatSize(total)}" })
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            CatSort.entries.forEach { s -> Chip(s.label, s == sort, { sort = s }) }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            val list = shown
            when {
                failed -> MessageBlock(
                    "Okunamadı", "Sistemin dosya dizinine ulaşılamadı.", icon = AdtIcons.Warning,
                    action = "Tekrar dene", onAction = { state.refresh() },
                )
                list == null -> SkeletonRows()
                list.isEmpty() -> MessageBlock("Hiç yok", "Telefonda bu türde dosya bulunamadı.", icon = categoryIcon(category))
                category == Category.IMAGE || category == Category.VIDEO -> LazyVerticalGrid(
                    columns = GridCells.Adaptive(104.dp),
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 10.dp, end = 10.dp, bottom = bottom),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(count = list.size, key = { list[it].path }) { i ->
                        val item = list[i]
                        FileGridCell(
                            item = item, selected = item.path in selection, selectionMode = selecting, showThumb = showThumbs,
                            onClick = { click(item) }, onLongClick = { long(item) },
                        )
                    }
                }
                else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = bottom)) {
                    items(list, key = { it.path }) { item ->
                        FileRow(
                            item = item, selected = item.path in selection, selectionMode = selecting, showThumb = showThumbs, showCount = false,
                            subtitle = "${FileRepo.formatSize(item.size)} · ${item.path.substringBeforeLast('/').substringAfterLast('/')}",
                            onClick = { click(item) }, onLongClick = { long(item) },
                            onMore = { state.sheet = AppSheet.Item(item) },
                        )
                    }
                }
            }
        }
        if (selecting) BrowserSelectionBar(state)
    }
}

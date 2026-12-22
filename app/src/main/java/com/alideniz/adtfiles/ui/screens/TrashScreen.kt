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
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.alideniz.adtfiles.core.TrashItem
import com.alideniz.adtfiles.data.FileItem
import com.alideniz.adtfiles.data.FileRepo
import com.alideniz.adtfiles.data.Prefs
import com.alideniz.adtfiles.data.TrashStore
import com.alideniz.adtfiles.ui.AppState
import com.alideniz.adtfiles.ui.components.AdtSheet
import com.alideniz.adtfiles.ui.components.BarAction
import com.alideniz.adtfiles.ui.components.FileListRowFrame
import com.alideniz.adtfiles.ui.components.FileThumb
import com.alideniz.adtfiles.ui.components.IconBtn
import com.alideniz.adtfiles.ui.components.Line
import com.alideniz.adtfiles.ui.components.LoadingBlock
import com.alideniz.adtfiles.ui.components.MenuRow
import com.alideniz.adtfiles.ui.components.MessageBlock
import com.alideniz.adtfiles.ui.components.ScreenHeader
import com.alideniz.adtfiles.ui.components.TextBtn
import com.alideniz.adtfiles.ui.icons.AdtIcons
import com.alideniz.adtfiles.ui.theme.AdtTheme
import kotlinx.coroutines.CancellationException

/** Çöp kutusu: silinenler, eski yerleri, kalan süreleri; geri yükle / kalıcı sil / boşalt. */
@Composable
fun TrashScreen(state: AppState) {
    var items by remember { mutableStateOf<List<TrashItem>?>(null) }
    val tick = state.refreshTick
    LaunchedEffect(tick) {
        items = try {
            TrashStore.list(FileRepo.volumes(state.activity).map { it.path })
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            emptyList()
        }
    }
    TrashContent(state, items)
}

@Composable
internal fun TrashContent(state: AppState, items: List<TrashItem>?) {
    val c = AdtTheme.colors
    val showThumbs by Prefs.showThumbnails.collectAsState()
    val days by Prefs.trashDays.collectAsState()
    var selection by remember { mutableStateOf<Set<String>>(emptySet()) }
    var menu by remember { mutableStateOf<TrashItem?>(null) }
    val selecting = selection.isNotEmpty()
    // Başka yerden geri yüklenen/silinen öğe seçili kalmasın.
    LaunchedEffect(items) { if (items != null) selection = selection intersect items.map { it.key }.toSet() }
    BackHandler(enabled = selecting) { selection = emptySet() }
    val total = remember(items) { items?.sumOf { it.size } ?: 0L }
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    fun toggle(k: String) { selection = if (k in selection) selection - k else selection + k }

    Box(Modifier.fillMaxSize().background(c.paper)) {
        Column(Modifier.fillMaxSize()) {
            if (selecting) {
                ScreenHeader(
                    "${selection.size} seçili", { selection = emptySet() },
                    backIcon = AdtIcons.Close, backLabel = "Seçimi kapat", titleColor = c.accentText,
                ) {
                    IconBtn(AdtIcons.SelectAll, "Tümünü seç", { selection = items.orEmpty().map { it.key }.toSet() })
                }
            } else {
                ScreenHeader(
                    "Çöp kutusu", { state.pop() },
                    side = items?.takeIf { it.isNotEmpty() }?.let { "${it.size} öğe · ${FileRepo.formatSize(total)}" },
                    caption = when {
                        items.isNullOrEmpty() -> null
                        days > 0 -> "Silinenler $days gün sonra kendiliğinden gider. Yer açmak için şimdi boşaltabilirsin."
                        else -> "Silinenler sen boşaltana kadar burada kalır ve yer kaplar."
                    },
                ) {
                    if (!items.isNullOrEmpty()) {
                        TextBtn("Boşalt", { state.removeFromTrash(items.map { it.key }, all = true) }, color = c.accentText)
                    }
                }
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                when {
                    items == null -> LoadingBlock()
                    items.isEmpty() -> MessageBlock(
                        "Çöp kutusu boş", "Sildiğin dosyalar önce buraya gelir; pişman olursan geri alırsın.", icon = AdtIcons.Trash,
                    )
                    else -> LazyColumn(
                        Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(top = 4.dp, bottom = if (selecting) 16.dp else navBottom + 24.dp),
                    ) {
                        items(items, key = { it.key }) { t ->
                            FileListRowFrame(
                                title = t.name,
                                subtitle = trashSubtitle(t),
                                selected = t.key in selection,
                                selectionMode = selecting,
                                onClick = { if (selecting) toggle(t.key) else menu = t },
                                onLongClick = { toggle(t.key) },
                                onMore = { menu = t },
                                modifier = if (AdtTheme.reduceMotion) Modifier else Modifier.animateItem(),
                            ) { FileThumb(trashAsItem(t), 44.dp, showThumbs) }
                        }
                    }
                }
            }
            if (selecting) {
                Column(Modifier.fillMaxWidth().background(c.paper).navigationBarsPadding()) {
                    Line()
                    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
                        BarAction(AdtIcons.History, "Geri yükle", { state.restore(selection.toList()); selection = emptySet() }, Modifier.weight(1f))
                        BarAction(AdtIcons.Trash, "Kalıcı sil", { state.removeFromTrash(selection.toList()) }, Modifier.weight(1f))
                    }
                }
            }
        }
        val m = menu
        AdtSheet(visible = m != null, onDismiss = { menu = null }, title = m?.name, subtitle = m?.originalPath?.substringBeforeLast('/')) {
            if (m != null) {
                MenuRow(AdtIcons.History, "Geri yükle", { menu = null; state.restore(listOf(m.key)) }, tint = c.accentText)
                MenuRow(AdtIcons.Trash, "Kalıcı sil", { menu = null; state.removeFromTrash(listOf(m.key)) })
                Spacer(Modifier.height(8.dp))
            }
        }
    }
}

private fun trashAsItem(t: TrashItem) = FileItem(
    path = t.file.path, name = t.name, isDir = t.isDir, size = t.size, modified = t.deletedAt, hidden = false,
    kind = FileRepo.kindOf(t.name, t.isDir), ext = if (t.isDir) "" else FileRepo.extOf(t.name),
)

private fun trashSubtitle(t: TrashItem): String {
    val from = t.originalPath.substringBeforeLast('/').let { p -> if (p == t.root) "Ana klasör" else p.substringAfterLast('/') }
    val left = TrashStore.daysLeft(t)?.let { if (it == 0) "bugün silinecek" else "$it gün kaldı" }
    return listOfNotNull(from, FileRepo.formatSize(t.size), left).joinToString(" · ")
}

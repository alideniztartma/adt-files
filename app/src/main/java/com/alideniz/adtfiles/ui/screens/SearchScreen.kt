package com.alideniz.adtfiles.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.unit.dp
import com.alideniz.adtfiles.data.FileItem
import com.alideniz.adtfiles.data.FileKind
import com.alideniz.adtfiles.data.FileRepo
import com.alideniz.adtfiles.data.Prefs
import com.alideniz.adtfiles.ui.AppSheet
import com.alideniz.adtfiles.ui.AppState
import com.alideniz.adtfiles.ui.components.Chip
import com.alideniz.adtfiles.ui.components.FileRow
import com.alideniz.adtfiles.ui.components.IconBtn
import com.alideniz.adtfiles.ui.components.Line
import com.alideniz.adtfiles.ui.components.MessageBlock
import com.alideniz.adtfiles.ui.components.ProgressBar
import com.alideniz.adtfiles.ui.components.TextInput
import com.alideniz.adtfiles.ui.components.Txt
import com.alideniz.adtfiles.ui.icons.AdtIcon
import com.alideniz.adtfiles.ui.icons.AdtIcons
import com.alideniz.adtfiles.ui.theme.AdtTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean

/** Arama sonucu türü süzgeci. */
private enum class SearchKindFilter(val label: String, val kinds: Set<FileKind>?) {
    ALL("Tümü", null),
    FOLDER("Klasör", setOf(FileKind.FOLDER)),
    ARCHIVE("Arşiv", setOf(FileKind.ARCHIVE)),
    IMAGE("Görsel", setOf(FileKind.IMAGE)),
    VIDEO("Video", setOf(FileKind.VIDEO)),
    AUDIO("Ses", setOf(FileKind.AUDIO)),
    DOCUMENT("Belge", setOf(FileKind.TEXT, FileKind.PDF, FileKind.DOC, FileKind.SHEET, FileKind.SLIDE, FileKind.EBOOK, FileKind.CODE)),
    APK("APK", setOf(FileKind.APK)),
}

private const val SEARCH_MAX_RESULTS = 5000

/** [root] altında ada göre canlı arama. */
@Composable
fun SearchScreen(state: AppState, root: String) {
    val c = AdtTheme.colors
    val showHidden by Prefs.showHidden.collectAsState()
    val showThumbs by Prefs.showThumbnails.collectAsState()
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf(SearchKindFilter.ALL) }
    var searching by remember { mutableStateOf(false) }
    var run by remember { mutableIntStateOf(0) }
    val results = remember(root) { mutableStateListOf<FileItem>() }
    val flagHolder = remember { arrayOfNulls<AtomicBoolean>(1) }
    val focus = remember { FocusRequester() }
    val rootName = remember(root) { File(root).name.ifEmpty { root } }

    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }

    LaunchedEffect(query, root, run, showHidden) {
        flagHolder[0]?.set(true)
        results.clear()
        val q = query.trim()
        if (q.isEmpty()) { searching = false; return@LaunchedEffect }
        delay(350)
        val flag = AtomicBoolean(false)
        flagHolder[0] = flag
        searching = true
        val queue = ConcurrentLinkedQueue<FileItem>()
        val outer = this
        fun drain() {
            if (queue.isEmpty()) return
            val batch = ArrayList<FileItem>()
            while (true) batch.add(queue.poll() ?: break)
            val room = SEARCH_MAX_RESULTS - results.size
            if (room > 0) results.addAll(if (batch.size > room) batch.subList(0, room) else batch)
            if (results.size >= SEARCH_MAX_RESULTS) flag.set(true)
        }
        try {
            coroutineScope {
                val flusher = launch {
                    while (isActive) { delay(150); drain() }
                }
                try {
                    withContext(Dispatchers.IO) {
                        FileRepo.search(
                            root, q, showHidden,
                            onFound = { queue.add(it) },
                            isCancelled = { flag.get() || !outer.isActive },
                        )
                    }
                } finally {
                    flusher.cancel()
                }
            }
            drain()
        } finally {
            searching = false
        }
    }

    val shown by remember(root) {
        derivedStateOf {
            val k = filter.kinds
            if (k == null) results.toList() else results.filter { it.kind in k }
        }
    }
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    Column(Modifier.fillMaxSize().background(c.paper)) {
        Column(Modifier.fillMaxWidth().background(c.paper).statusBarsPadding()) {
            Row(
                Modifier.fillMaxWidth().padding(start = 6.dp, end = 16.dp, top = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconBtn(AdtIcons.Back, "Geri", { state.pop() })
                Spacer(Modifier.width(6.dp))
                TextInput(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = "Ad, *.zip, foto?.jpg…",
                    modifier = Modifier.weight(1f),
                    style = AdtTheme.type.body,
                    onSubmit = { run++ },
                    focusRequester = focus,
                    leading = { AdtIcon(AdtIcons.Search, null, tint = c.muted, size = 20.dp) },
                    trailing = {
                        when {
                            searching -> IconBtn(AdtIcons.Close, "Durdur", { flagHolder[0]?.set(true) }, size = 36.dp, iconSize = 18.dp)
                            query.isNotEmpty() -> IconBtn(AdtIcons.Close, "Temizle", { query = "" }, size = 36.dp, iconSize = 18.dp)
                            else -> {}
                        }
                    },
                )
            }
            Txt(
                buildString {
                    append("“$rootName” içinde")
                    if (query.isNotBlank()) {
                        append(" · ${shown.size} sonuç")
                        if (searching) append(" · aranıyor…")
                        if (results.size >= SEARCH_MAX_RESULTS) append(" · ilk $SEARCH_MAX_RESULTS")
                    }
                },
                AdtTheme.type.caption, color = c.muted, maxLines = 1,
                modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 10.dp),
            )
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SearchKindFilter.entries.forEach { f -> Chip(f.label, f == filter, { filter = f }) }
            }
            if (searching) ProgressBar(null) else Line()
        }

        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                query.isBlank() -> MessageBlock(
                    "Dosya ara", "Ada göre arar; * ve ? joker karakterleri kullanılabilir.", icon = AdtIcons.Search,
                )
                shown.isEmpty() && !searching -> MessageBlock(
                    "Sonuç yok", "“$query” ile eşleşen öğe bulunamadı.", icon = AdtIcons.Search,
                )
                else -> LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(top = 4.dp, bottom = navBottom + 24.dp),
                ) {
                    items(shown, key = { it.path }) { item ->
                        val parent = item.path.substringBeforeLast('/', "")
                        val rel = parent.removePrefix(root).trimStart('/').ifEmpty { rootName }
                        FileRow(
                            item = item,
                            selected = false,
                            selectionMode = false,
                            showThumb = showThumbs,
                            showCount = false,
                            subtitle = if (item.isDir) rel else "$rel · ${FileRepo.formatSize(item.size)}",
                            onClick = { if (item.isDir) state.goToDir(item.path) else state.openItem(item, shown) },
                            onLongClick = { state.sheet = AppSheet.Item(item) },
                            onMore = { state.sheet = AppSheet.Item(item) },
                            trailing = {
                                IconBtn(
                                    AdtIcons.FolderOpen, "Klasörüne git",
                                    { if (parent.isNotEmpty()) state.goToDir(parent) },
                                    tint = c.muted, iconSize = 20.dp,
                                )
                            },
                        )
                    }
                }
            }
        }
    }
}

package com.alideniz.adtfiles.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.alideniz.adtfiles.core.BigFile
import com.alideniz.adtfiles.core.DuplicateGroup
import com.alideniz.adtfiles.core.Duplicates
import com.alideniz.adtfiles.data.FileItem
import com.alideniz.adtfiles.data.FileRepo
import com.alideniz.adtfiles.data.Prefs
import com.alideniz.adtfiles.ui.AppSheet
import com.alideniz.adtfiles.ui.AppState
import com.alideniz.adtfiles.ui.components.Btn
import com.alideniz.adtfiles.ui.components.BtnStyle
import com.alideniz.adtfiles.ui.components.FileRow
import com.alideniz.adtfiles.ui.components.GroupLabel
import com.alideniz.adtfiles.ui.components.MessageBlock
import com.alideniz.adtfiles.ui.components.ProgressBar
import com.alideniz.adtfiles.ui.components.Txt
import com.alideniz.adtfiles.ui.icons.AdtIcons
import com.alideniz.adtfiles.ui.theme.AdtTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.File

/** Birebir aynı dosyalar. Her gruptan en az bir kopya her zaman kalır: hepsi birden seçilemez. */
@Composable
internal fun TwinsContent(state: AppState, root: String, selection: Set<String>, gone: Set<String>, bottom: Dp, onSelection: (Set<String>) -> Unit) {
    val c = AdtTheme.colors
    val cached = state.duplicates?.takeIf { it.first == root }?.second
    var progress by remember { mutableStateOf<Pair<Long, Long>?>(null) }
    var missing by remember { mutableStateOf<Set<String>>(emptySet()) }
    LaunchedEffect(root) {
        if (state.duplicates?.first == root) return@LaunchedEffect
        val found = withContext(Dispatchers.IO) {
            var last = 0L
            Duplicates.find(File(root), isCancelled = { !isActive }) { d, t ->
                val now = System.nanoTime()
                if (now - last > 80_000_000L) { last = now; progress = d to t }
            }
        }
        state.duplicates = root to found
    }
    // Silinenler taramayı tekrarlamadan düşer; tek kalan grup listeden çıkar.
    LaunchedEffect(state.refreshTick, cached) {
        missing = withContext(Dispatchers.IO) { cached?.flatMap { g -> g.files.map { it.path } }?.filterNot { File(it).exists() }?.toSet() ?: emptySet() }
    }
    if (cached == null) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 48.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Txt("Karşılaştırılıyor…", AdtTheme.type.title)
            Spacer(Modifier.height(16.dp))
            val p = progress
            ProgressBar(if (p != null && p.second > 0) p.first.toFloat() / p.second else null)
            Spacer(Modifier.height(10.dp))
            Txt("Yalnızca aynı boydaki dosyalar okunur.", AdtTheme.type.caption, color = c.muted)
        }
        return
    }
    val groups = remember(cached, missing, gone) {
        cached.mapNotNull { g ->
            val left = g.files.filterNot { it.path in missing || it.path in gone }
            if (left.size > 1) DuplicateGroup(g.size, left) else null
        }
    }
    if (groups.isEmpty()) {
        MessageBlock("Aynı dosya yok", "Bu depolamada birebir aynı iki dosya bulunamadı.", icon = AdtIcons.Check)
        return
    }
    fun toggle(g: DuplicateGroup, path: String) {
        if (path in selection) onSelection(selection - path)
        else if (g.files.count { it.path !in selection } <= 1) state.toast("En az bir kopya kalmalı")
        else onSelection(selection + path)
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = bottom)) {
        item(key = "ozet") {
            Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 18.dp)) {
                Txt(FileRepo.formatSize(groups.sumOf { it.wasted }), AdtTheme.type.display, maxLines = 1)
                Txt("fazladan kopyaların kapladığı yer", AdtTheme.type.body, color = c.muted)
                Spacer(Modifier.height(14.dp))
                Row { Btn("En eski kalsın, ötekileri seç", { onSelection(groups.flatMap { g -> g.files.drop(1).map { it.path } }.toSet()) }, style = BtnStyle.INK, height = 44.dp) }
            }
        }
        groups.forEachIndexed { gi, g ->
            item(key = "g:$gi:${g.files[0].path}") { GroupLabel("${g.files.size} kopya · ${FileRepo.formatSize(g.size)}", top = if (gi == 0) 4.dp else 18.dp) }
            items(g.files, key = { "t:" + it.path }) { f -> TwinRow(state, f, f.path in selection, selection.isNotEmpty()) { toggle(g, f.path) } }
        }
    }
}

@Composable
private fun TwinRow(state: AppState, f: BigFile, selected: Boolean, selecting: Boolean, onToggle: () -> Unit) {
    val thumbs by Prefs.showThumbnails.collectAsState()
    val item = remember(f) {
        FileItem(
            path = f.path, name = f.name, isDir = false, size = f.size, modified = f.modified, hidden = false,
            kind = FileRepo.kindOf(f.name, false), ext = FileRepo.extOf(f.name),
        )
    }
    FileRow(
        item = item, selected = selected, selectionMode = selecting, showThumb = thumbs, showCount = false,
        subtitle = "${f.path.substringBeforeLast('/').substringAfterLast('/')} · ${FileRepo.formatDate(f.modified)}",
        onClick = { if (selecting) onToggle() else state.openItem(item, listOf(item)) },
        onLongClick = onToggle,
        onMore = { state.sheet = AppSheet.Item(item) },
    )
}

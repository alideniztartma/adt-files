package com.alideniz.adtfiles.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.alideniz.adtfiles.data.Category
import com.alideniz.adtfiles.data.FileRepo
import com.alideniz.adtfiles.data.MediaIndex
import com.alideniz.adtfiles.data.Prefs
import com.alideniz.adtfiles.data.StorageVolumeInfo
import com.alideniz.adtfiles.ops.TaskManager
import com.alideniz.adtfiles.ops.TaskStatus
import com.alideniz.adtfiles.ui.AppState
import com.alideniz.adtfiles.ui.Screen
import com.alideniz.adtfiles.ui.components.AccentIcon
import com.alideniz.adtfiles.ui.components.CardLine
import com.alideniz.adtfiles.ui.components.CardRow
import com.alideniz.adtfiles.ui.components.CountTile
import com.alideniz.adtfiles.ui.components.GroupCard
import com.alideniz.adtfiles.ui.components.GroupLabel
import com.alideniz.adtfiles.ui.components.IconBtn
import com.alideniz.adtfiles.ui.components.Txt
import com.alideniz.adtfiles.ui.components.pressRow
import com.alideniz.adtfiles.ui.icons.AdtIcons
import com.alideniz.adtfiles.ui.theme.AdtTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Soldan açılan ana panel (☰). Kök Box'ın üst katmanına konur. */
@Composable
fun HomeDrawer(state: AppState) {
    val visible = state.drawerOpen
    val reduce = AdtTheme.reduceMotion
    val ctx = state.activity
    if (visible) BackHandler { state.drawerOpen = false }

    LaunchedEffect(visible) {
        if (visible) state.volumes = runCatching { FileRepo.volumes(ctx) }.getOrDefault(state.volumes)
    }

    Box(Modifier.fillMaxSize()) {
        AnimatedVisibility(
            visible,
            enter = fadeIn(tween(if (reduce) 0 else 180)),
            exit = fadeOut(tween(if (reduce) 0 else 160)),
        ) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.45f))
                    .clickable(remember { MutableInteractionSource() }, indication = null) { state.drawerOpen = false },
            )
        }
        AnimatedVisibility(
            visible,
            enter = if (reduce) fadeIn(tween(0)) else slideInHorizontally(tween(240)) { -it },
            exit = if (reduce) fadeOut(tween(0)) else slideOutHorizontally(tween(200)) { -it },
        ) {
            HomeDrawerPanel(state)
        }
    }
}

/** Panel yeniden açılınca sayılar boş görünüp sonradan dolmasın. */
private var lastCounts: Map<Category, Int> = emptyMap()

@Composable
private fun HomeDrawerPanel(state: AppState) {
    val c = AdtTheme.colors
    val bookmarks by Prefs.bookmarks.collectAsState()
    val recent by Prefs.recentDirs.collectAsState()
    val tasks by TaskManager.tasks.collectAsState()
    val running = tasks.count { it.status == TaskStatus.RUNNING }
    var quick by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    LaunchedEffect(Unit) { quick = withContext(Dispatchers.IO) { runCatching { FileRepo.quickFolders() }.getOrDefault(emptyList()) } }
    val showHidden by Prefs.showHidden.collectAsState()
    var counts by remember { mutableStateOf(lastCounts) }
    LaunchedEffect(state.refreshTick, showHidden) {
        counts = runCatching { MediaIndex.counts(state.activity, showHidden) }.getOrDefault(counts)
        lastCounts = counts
    }
    val current = state.browserDir

    fun go(path: String) { state.drawerOpen = false; state.goToDir(path) }

    Row(Modifier.fillMaxHeight()) {
        Column(
            Modifier
                .fillMaxHeight()
                .fillMaxWidth(0.86f)
                .widthIn(max = 340.dp)
                .background(c.paper)
                .clickable(remember { MutableInteractionSource() }, indication = null) {}
                .statusBarsPadding()
                .navigationBarsPadding(),
        ) {
            Row(
                Modifier.fillMaxWidth().padding(start = 20.dp, end = 6.dp, top = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Txt("ADT", AdtTheme.type.headline, maxLines = 1)
                Spacer(Modifier.width(6.dp))
                Txt("Files", AdtTheme.type.headline, color = c.accentText, maxLines = 1, modifier = Modifier.weight(1f))
                IconBtn(AdtIcons.Settings, "Ayarlar", { state.openSettings() })
            }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                GroupLabel("Depolama", top = 10.dp)
                GroupCard(side = SIDE) {
                    if (state.volumes.isEmpty()) {
                        CardRow("Dahili bellek", { go(Prefs.defaultHome()) }, icon = AdtIcons.Phone, selected = current.startsWith(Prefs.defaultHome()))
                    }
                    state.volumes.forEach { v -> VolumeRow(v, current.startsWith(v.path)) { go(v.path) } }
                }

                GroupLabel("Türlere göre")
                Column(Modifier.padding(horizontal = SIDE), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Category.entries.chunked(2).forEach { pair ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            pair.forEach { k ->
                                CountTile(categoryIcon(k), k.label, counts[k]?.toString().orEmpty(), Modifier.weight(1f)) { state.openTool(Screen.Category(k)) }
                            }
                        }
                    }
                }

                if (quick.isNotEmpty()) {
                    GroupLabel("Hızlı erişim")
                    GroupCard(side = SIDE) {
                        quick.forEach { (label, path) -> CardRow(label, { go(path) }, icon = AdtIcons.Folder, selected = current == path) }
                    }
                }

                if (bookmarks.isNotEmpty()) {
                    GroupLabel("Yer imleri")
                    GroupCard(side = SIDE) {
                        bookmarks.forEach { b ->
                            CardRow(
                                b.label,
                                {
                                    val f = File(b.path)
                                    if (f.isDirectory) go(b.path)
                                    else {
                                        state.drawerOpen = false
                                        f.parent?.let { state.goToDir(it) }
                                    }
                                },
                                icon = AdtIcons.Bookmark,
                                subtitle = b.path,
                                selected = current == b.path,
                                onLongClick = {
                                    Prefs.setBookmarks(Prefs.bookmarks.value.filterNot { it.path == b.path })
                                    state.toast("Yer imi kaldırıldı")
                                },
                            )
                        }
                    }
                }

                GroupLabel("Araçlar")
                GroupCard(side = SIDE) {
                    CardRow("Son dosyalar", { state.openTool(Screen.Recent) }, icon = AdtIcons.History)
                    CardRow("Depolama analizi", {
                        val root = state.volumes.firstOrNull { current == it.path || current.startsWith(it.path.trimEnd('/') + "/") }?.path
                        state.openTool(Screen.Analysis(root ?: Prefs.defaultHome()))
                    }, icon = AdtIcons.Stats)
                    CardRow("Çöp kutusu", { state.openTool(Screen.Trash) }, icon = AdtIcons.Trash)
                    CardRow(
                        "İşler", { state.drawerOpen = false; state.tasksVisible = true }, icon = AdtIcons.Tasks,
                        subtitle = if (running > 0) "$running çalışıyor" else null,
                    )
                }

                if (recent.isNotEmpty()) {
                    GroupLabel("Son klasörler", action = "Temizle", onAction = { Prefs.clearRecent() })
                    GroupCard(side = SIDE) {
                        recent.take(6).forEach { p -> CardRow(File(p).name.ifEmpty { p }, { go(p) }, icon = AdtIcons.Folder, subtitle = p) }
                    }
                }
                Spacer(Modifier.height(20.dp))
            }
        }
        Box(Modifier.fillMaxHeight().width(1.dp).background(c.line))
    }
}

private val SIDE = 12.dp

@Composable
private fun VolumeRow(v: StorageVolumeInfo, selected: Boolean, onClick: () -> Unit) {
    val c = AdtTheme.colors
    val used = if (v.totalBytes > 0) ((v.totalBytes - v.freeBytes).toFloat() / v.totalBytes).coerceIn(0f, 1f) else 0f
    val icon = when {
        v.isPrimary -> AdtIcons.Phone
        v.label.contains("USB", ignoreCase = true) -> AdtIcons.Usb
        v.isRemovable -> AdtIcons.SdCard
        else -> AdtIcons.Storage
    }
    Column {
        Row(
            Modifier
                .fillMaxWidth()
                .background(if (selected) c.accent.copy(alpha = 0.10f) else Color.Transparent)
                .pressRow(label = v.label, onClick = onClick)
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AccentIcon(icon)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Txt(v.label, AdtTheme.type.bodyStrong, maxLines = 1, modifier = Modifier.weight(1f))
                    Txt("%${(used * 100).toInt()}", AdtTheme.type.caption, color = c.muted, maxLines = 1)
                }
                Spacer(Modifier.height(6.dp))
                Box(Modifier.fillMaxWidth().height(6.dp).clip(AdtTheme.pillShape).background(c.line)) {
                    Box(Modifier.fillMaxWidth(used).height(6.dp).clip(AdtTheme.pillShape).background(if (used > 0.9f) c.ink else c.accent))
                }
                Spacer(Modifier.height(5.dp))
                Txt(
                    "${FileRepo.formatSize(v.freeBytes)} boş · ${FileRepo.formatSize(v.totalBytes)}",
                    AdtTheme.type.caption, color = c.muted, maxLines = 1,
                )
            }
        }
        CardLine(66.dp)
    }
}

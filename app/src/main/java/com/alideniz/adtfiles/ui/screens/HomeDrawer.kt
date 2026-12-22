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
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.alideniz.adtfiles.data.FileRepo
import com.alideniz.adtfiles.data.Prefs
import com.alideniz.adtfiles.data.StorageVolumeInfo
import com.alideniz.adtfiles.ops.TaskManager
import com.alideniz.adtfiles.ops.TaskStatus
import com.alideniz.adtfiles.ui.AppDialog
import com.alideniz.adtfiles.ui.AppState
import com.alideniz.adtfiles.ui.Screen
import com.alideniz.adtfiles.ui.components.Line
import com.alideniz.adtfiles.ui.components.Txt
import com.alideniz.adtfiles.ui.components.press
import com.alideniz.adtfiles.ui.icons.AdtIcon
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

@Composable
private fun HomeDrawerPanel(state: AppState) {
    val c = AdtTheme.colors
    val bookmarks by Prefs.bookmarks.collectAsState()
    val recent by Prefs.recentDirs.collectAsState()
    val tasks by TaskManager.tasks.collectAsState()
    val running = tasks.count { it.status == TaskStatus.RUNNING }
    var quick by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    LaunchedEffect(Unit) { quick = withContext(Dispatchers.IO) { runCatching { FileRepo.quickFolders() }.getOrDefault(emptyList()) } }
    val current = state.browserDir

    fun go(path: String) { state.drawerOpen = false; state.goToDir(path) }

    Row(Modifier.fillMaxHeight()) {
        Column(
            Modifier
                .fillMaxHeight()
                .fillMaxWidth(0.86f)
                .widthIn(max = 320.dp)
                .background(c.paper)
                .clickable(remember { MutableInteractionSource() }, indication = null) {}
                .statusBarsPadding()
                .navigationBarsPadding(),
        ) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                Spacer(Modifier.height(12.dp))
                DrawerLabel("Depolama")
                if (state.volumes.isEmpty()) {
                    DrawerRow(AdtIcons.Phone, "Dahili bellek", selected = current.startsWith(Prefs.defaultHome()), onClick = { go(Prefs.defaultHome()) })
                }
                state.volumes.forEach { v -> DrawerVolumeRow(v, current.startsWith(v.path)) { go(v.path) } }

                if (quick.isNotEmpty()) {
                    DrawerLabel("Hızlı erişim")
                    quick.forEach { (label, path) ->
                        DrawerRow(AdtIcons.Folder, label, selected = current == path, onClick = { go(path) })
                    }
                }

                if (bookmarks.isNotEmpty()) {
                    DrawerLabel("Yer imleri")
                    bookmarks.forEach { b ->
                        DrawerRow(
                            AdtIcons.Bookmark, b.label,
                            detail = b.path,
                            selected = current == b.path,
                            onLongClick = {
                                Prefs.setBookmarks(Prefs.bookmarks.value.filterNot { it.path == b.path })
                                state.toast("Yer imi kaldırıldı")
                            },
                            onClick = {
                                val f = File(b.path)
                                if (f.isDirectory) go(b.path)
                                else {
                                    state.drawerOpen = false
                                    f.parent?.let { state.goToDir(it) }
                                }
                            },
                        )
                    }
                }

                DrawerLabel("Araçlar")
                DrawerRow(AdtIcons.History, "Son dosyalar", selected = false, onClick = { state.openTool(Screen.Recent) })
                DrawerRow(AdtIcons.Stats, "Depolama analizi", selected = false, onClick = {
                    val root = state.volumes.firstOrNull { current == it.path || current.startsWith(it.path.trimEnd('/') + "/") }?.path
                    state.openTool(Screen.Analysis(root ?: Prefs.defaultHome()))
                })
                DrawerRow(AdtIcons.Trash, "Çöp kutusu", selected = false, onClick = { state.openTool(Screen.Trash) })

                if (recent.isNotEmpty()) {
                    DrawerLabel("Son klasörler", action = "Temizle", onAction = { Prefs.clearRecent() })
                    recent.take(6).forEach { p ->
                        DrawerRow(AdtIcons.Folder, File(p).name.ifEmpty { p }, detail = p, selected = false, onClick = { go(p) })
                    }
                }

                Spacer(Modifier.height(8.dp))
                Line(Modifier.padding(horizontal = 20.dp))
                Spacer(Modifier.height(8.dp))
                DrawerRow(
                    AdtIcons.Tasks, "İşler",
                    detail = if (running > 0) "$running çalışıyor" else null,
                    selected = false,
                    onClick = { state.drawerOpen = false; state.tasksVisible = true },
                )
                DrawerRow(AdtIcons.Settings, "Ayarlar", selected = false, onClick = { state.openSettings() })
                DrawerRow(AdtIcons.Info, "Hakkında", selected = false, onClick = { state.drawerOpen = false; state.dialog = AppDialog.About })
                Spacer(Modifier.height(12.dp))
            }
            Line()
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 18.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Txt("ADT FILES", AdtTheme.type.headline, maxLines = 1)
                Spacer(Modifier.width(8.dp))
                Box(Modifier.size(10.dp).clip(CircleShape).background(c.accent))
            }
        }
        Box(Modifier.fillMaxHeight().width(1.dp).background(c.line))
    }
}

@Composable
private fun DrawerLabel(text: String, action: String? = null, onAction: (() -> Unit)? = null) {
    val c = AdtTheme.colors
    Row(
        Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 16.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Txt(text.uppercase(), AdtTheme.type.label, color = c.muted, modifier = Modifier.weight(1f))
        if (action != null && onAction != null) {
            Txt(
                action.uppercase(), AdtTheme.type.label, color = c.accentText,
                modifier = Modifier.press(label = action, onClick = onAction).padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }
    }
}

@Composable
private fun DrawerRow(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    detail: String? = null,
    onLongClick: (() -> Unit)? = null,
) {
    val c = AdtTheme.colors
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .press(role = null, label = label, onLongClick = onLongClick, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(4.dp).height(28.dp).background(if (selected) c.accent else Color.Transparent))
        Spacer(Modifier.width(16.dp))
        AdtIcon(icon, null, tint = if (selected) c.accentText else c.ink, size = 22.dp)
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
            Txt(label, AdtTheme.type.bodyStrong, maxLines = 1)
            if (detail != null) Txt(detail, AdtTheme.type.caption, color = c.muted, maxLines = 1)
        }
        Spacer(Modifier.width(16.dp))
    }
}

@Composable
private fun DrawerVolumeRow(v: StorageVolumeInfo, selected: Boolean, onClick: () -> Unit) {
    val c = AdtTheme.colors
    val used = if (v.totalBytes > 0) ((v.totalBytes - v.freeBytes).toFloat() / v.totalBytes).coerceIn(0f, 1f) else 0f
    val icon = when {
        v.isPrimary -> AdtIcons.Phone
        v.label.contains("USB", ignoreCase = true) -> AdtIcons.Usb
        v.isRemovable -> AdtIcons.SdCard
        else -> AdtIcons.Storage
    }
    Row(
        Modifier
            .fillMaxWidth()
            .press(role = null, label = v.label, onClick = onClick)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(4.dp).height(40.dp).background(if (selected) c.accent else Color.Transparent))
        Spacer(Modifier.width(16.dp))
        AdtIcon(icon, null, tint = if (selected) c.accentText else c.ink, size = 22.dp)
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Txt(v.label, AdtTheme.type.bodyStrong, maxLines = 1)
            Spacer(Modifier.height(6.dp))
            Box(Modifier.fillMaxWidth().height(4.dp).background(c.line)) {
                Box(Modifier.fillMaxWidth(used).height(4.dp).background(if (used > 0.9f) c.ink else c.accent))
            }
            Spacer(Modifier.height(4.dp))
            Txt(
                "${FileRepo.formatSize(v.freeBytes)} boş · ${FileRepo.formatSize(v.totalBytes)}",
                AdtTheme.type.caption, color = c.muted, maxLines = 1,
            )
        }
        Spacer(Modifier.width(20.dp))
    }
}

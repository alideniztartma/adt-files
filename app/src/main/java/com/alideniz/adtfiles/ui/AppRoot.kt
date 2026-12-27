package com.alideniz.adtfiles.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.alideniz.adtfiles.data.FileRepo
import com.alideniz.adtfiles.ops.TaskKind
import com.alideniz.adtfiles.ops.TaskManager
import com.alideniz.adtfiles.ops.TaskState
import com.alideniz.adtfiles.ops.TaskStatus
import com.alideniz.adtfiles.ui.components.Txt
import com.alideniz.adtfiles.ui.components.press
import com.alideniz.adtfiles.ui.dialogs.TaskDialogs
import com.alideniz.adtfiles.ui.dialogs.TasksSheet
import com.alideniz.adtfiles.ui.icons.AdtIcon
import com.alideniz.adtfiles.ui.icons.AdtIcons
import com.alideniz.adtfiles.ui.screens.AnalysisScreen
import com.alideniz.adtfiles.ui.screens.AppDialogLayer
import com.alideniz.adtfiles.ui.screens.AppSheetLayer
import com.alideniz.adtfiles.ui.screens.ArchiveScreen
import com.alideniz.adtfiles.ui.screens.BrowserScreen
import com.alideniz.adtfiles.ui.screens.CategoryScreen
import com.alideniz.adtfiles.ui.screens.HomeDrawer
import com.alideniz.adtfiles.ui.screens.ImageViewerScreen
import com.alideniz.adtfiles.ui.screens.RecentScreen
import com.alideniz.adtfiles.ui.screens.SearchScreen
import com.alideniz.adtfiles.ui.screens.SettingsScreen
import com.alideniz.adtfiles.ui.screens.TextEditorScreen
import com.alideniz.adtfiles.ui.screens.TrashScreen
import com.alideniz.adtfiles.ui.theme.AdtTheme
import kotlinx.coroutines.delay

/** Kök: aktif ekran (kaydırmalı geçiş) + çekmece + sheet + diyaloglar + iş bildirimi. */
@Composable
fun AppRoot(state: AppState) {
    val c = AdtTheme.colors
    val reduce = AdtTheme.reduceMotion

    LaunchedEffect(Unit) {
        state.volumes = runCatching { FileRepo.volumes(state.activity) }.getOrDefault(emptyList())
    }
    LaunchedEffect(Unit) {
        TaskManager.finished.collect { state.onTaskFinished(it) }
    }

    BackHandler { state.onBack() }

    Box(Modifier.fillMaxSize().background(c.paper)) {
        AnimatedContent(
            targetState = state.top,
            transitionSpec = {
                val forward = state.navForward
                val transform = if (reduce) {
                    EnterTransition.None togetherWith ExitTransition.None
                } else if (forward) {
                    (slideInHorizontally(tween(240)) { it / 6 } + fadeIn(tween(220))) togetherWith
                        fadeOut(tween(160))
                } else {
                    fadeIn(tween(200)) togetherWith
                        (slideOutHorizontally(tween(220)) { it / 6 } + fadeOut(tween(200)))
                }
                transform.targetContentZIndex = if (forward) 1f else -1f
                transform
            },
            contentKey = { it.id },
            label = "screens",
            modifier = Modifier.fillMaxSize(),
        ) { entry ->
            when (val s = entry.screen) {
                is Screen.Browser -> BrowserScreen(state, s.dir)
                is Screen.Archive -> ArchiveScreen(state, s.path, s.innerDir)
                is Screen.Search -> SearchScreen(state, s.root)
                is Screen.Editor -> TextEditorScreen(s.path, onBack = { state.pop() })
                is Screen.Image -> ImageViewerScreen(state, s.paths, s.index, onBack = { state.pop() })
                Screen.Settings -> SettingsScreen(onBack = { state.pop() })
                Screen.Trash -> TrashScreen(state)
                Screen.Recent -> RecentScreen(state)
                is Screen.Analysis -> AnalysisScreen(state, s.root)
                is Screen.Category -> CategoryScreen(state, s.category)
            }
        }

        FinishedStrip(state, Modifier.align(Alignment.BottomCenter))
        HomeDrawer(state)
        AppSheetLayer(state)
        TasksSheet(
            visible = state.tasksVisible,
            onDismiss = { state.tasksVisible = false },
            onOpenPath = { state.openResultPath(it) },
        )
        AppDialogLayer(state)
        TaskDialogs(onOpenPath = { state.openResultPath(it) })
    }
}

private fun finishedText(t: TaskState): String {
    val base = when (t.status) {
        TaskStatus.FAILED -> return "Başarısız · " + (t.message ?: t.title)
        TaskStatus.CANCELLED -> return if (t.trashKeys.isEmpty()) "İptal edildi · " + t.title
        else "İptal edildi · ${t.trashKeys.size} öğe çöpe taşınmıştı"
        else -> when (t.kind) {
            TaskKind.COPY -> "Kopyalama bitti"
            TaskKind.MOVE -> "Taşıma bitti"
            TaskKind.DELETE -> "Kalıcı silindi"
            TaskKind.TRASH -> if (t.trashKeys.size > 1) "${t.trashKeys.size} öğe çöpe taşındı" else "Çöp kutusuna taşındı"
            TaskKind.RESTORE -> "Geri yüklendi"
            TaskKind.COMPRESS -> "Sıkıştırma bitti"
            TaskKind.EXTRACT -> "Çıkarma bitti"
            TaskKind.ARCHIVE_EDIT -> "Arşiv güncellendi"
            TaskKind.TEST -> "Test bitti"
            TaskKind.CHECKSUM -> "Sağlama toplamı hazır"
            TaskKind.INSTALL -> "Kurulum başlatıldı"
            TaskKind.SEARCH -> "Arama bitti"
            TaskKind.OTHER -> "İş bitti"
        }
    }
    val note = t.message?.lineSequence()?.firstOrNull()?.takeIf { it.isNotBlank() }
    return if (note != null) "$base · $note" else base
}

private val OPENABLE_KINDS = setOf(TaskKind.COPY, TaskKind.MOVE, TaskKind.COMPRESS, TaskKind.EXTRACT, TaskKind.RESTORE)

/** Biten iş için altta kısa süre görünen şerit ("Çıkarma bitti · AÇ"). */
@Composable
private fun FinishedStrip(state: AppState, modifier: Modifier) {
    val c = AdtTheme.colors
    val note = state.finishedNote
    val holder = remember { arrayOfNulls<TaskState>(1) }
    if (note != null) holder[0] = note
    LaunchedEffect(note) {
        if (note != null) {
            // Geri alma düşünmek için zaman ister; sıradan bildirim kısa kalır.
            delay(if (note.trashKeys.isEmpty()) 4500 else 8000)
            if (state.finishedNote === note) state.finishedNote = null
        }
    }
    AnimatedVisibility(
        visible = note != null,
        modifier = modifier,
        enter = slideInVertically(tween(220)) { it } + fadeIn(tween(180)),
        exit = slideOutVertically(tween(180)) { it } + fadeOut(tween(160)),
    ) {
        val t = holder[0] ?: return@AnimatedVisibility
        val failed = t.status == TaskStatus.FAILED
        val path = t.resultPath
        val canOpen = t.status == TaskStatus.DONE && path != null && t.kind in OPENABLE_KINDS
        Row(
            Modifier
                .navigationBarsPadding()
                .padding(start = 12.dp, end = 12.dp, bottom = 88.dp)
                .fillMaxWidth()
                .clip(AdtTheme.shape)
                .background(c.ink)
                .press(role = null, label = "Bildirimi kapat", onClick = { state.finishedNote = null })
                .padding(start = 16.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AdtIcon(
                if (failed) AdtIcons.Warning else AdtIcons.Check, null,
                tint = if (failed) c.paper else c.accentOnInk, size = 20.dp,
            )
            Spacer(Modifier.width(12.dp))
            Txt(
                finishedText(t), AdtTheme.type.bodyStrong, color = c.paper, maxLines = 2,
                modifier = Modifier.weight(1f).padding(vertical = 14.dp),
            )
            if (t.trashKeys.isNotEmpty()) {
                Txt(
                    "GERİ AL", AdtTheme.type.label, color = c.accentOnInk, maxLines = 1,
                    modifier = Modifier
                        .press(label = "Geri al", onClick = { state.finishedNote = null; state.restore(t.trashKeys) })
                        .padding(horizontal = 14.dp, vertical = 16.dp),
                )
            } else if (canOpen && path != null) {
                Txt(
                    "AÇ", AdtTheme.type.label, color = c.accentOnInk, maxLines = 1,
                    modifier = Modifier
                        .press(label = "Aç", onClick = { state.finishedNote = null; state.openResultPath(path) })
                        .padding(horizontal = 14.dp, vertical = 14.dp),
                )
            } else {
                Spacer(Modifier.width(10.dp))
            }
        }
    }
}

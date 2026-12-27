package com.alideniz.adtfiles.ui.dialogs

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.ui.draw.clip
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.alideniz.adtfiles.data.FileRepo
import com.alideniz.adtfiles.ops.ConflictAction
import com.alideniz.adtfiles.ops.ConflictDecision
import com.alideniz.adtfiles.ops.TaskAnswer
import com.alideniz.adtfiles.ops.TaskKind
import com.alideniz.adtfiles.ops.TaskManager
import com.alideniz.adtfiles.ops.TaskQuestion
import com.alideniz.adtfiles.ops.TaskState
import com.alideniz.adtfiles.ops.TaskStatus
import com.alideniz.adtfiles.ui.components.AdtDialog
import com.alideniz.adtfiles.ui.components.AdtSheet
import com.alideniz.adtfiles.ui.components.ConfirmDialog
import com.alideniz.adtfiles.ui.components.DialogButtons
import com.alideniz.adtfiles.ui.components.IconBtn
import com.alideniz.adtfiles.ui.components.IconTile
import com.alideniz.adtfiles.ui.components.Line
import com.alideniz.adtfiles.ui.components.MenuRow
import com.alideniz.adtfiles.ui.components.MessageBlock
import com.alideniz.adtfiles.ui.components.ProgressBar
import com.alideniz.adtfiles.ui.components.TextBtn
import com.alideniz.adtfiles.ui.components.TextInput
import com.alideniz.adtfiles.ui.components.ToggleRow
import com.alideniz.adtfiles.ui.components.Txt
import com.alideniz.adtfiles.ui.components.press
import com.alideniz.adtfiles.ui.icons.AdtIcons
import com.alideniz.adtfiles.ui.theme.AdtTheme
import kotlinx.coroutines.delay

/**
 * Kullanıcının "arka planda" dediği işler: ilerleme penceresi bunlar için yeniden açılmaz
 * (İşler sayfasından çalışan işe dokunulursa listeden çıkar, pencere geri gelir).
 */
private val tdBackgrounded = mutableStateListOf<Long>()

private fun tdKindIcon(kind: TaskKind): ImageVector = when (kind) {
    TaskKind.COPY -> AdtIcons.Copy
    TaskKind.MOVE -> AdtIcons.Cut
    TaskKind.DELETE -> AdtIcons.Trash
    TaskKind.COMPRESS -> AdtIcons.Compress
    TaskKind.EXTRACT -> AdtIcons.Extract
    TaskKind.ARCHIVE_EDIT -> AdtIcons.Archive
    TaskKind.TEST -> AdtIcons.Test
    TaskKind.CHECKSUM -> AdtIcons.Hash
    TaskKind.INSTALL -> AdtIcons.Install
    TaskKind.SEARCH -> AdtIcons.Search
    TaskKind.TRASH -> AdtIcons.Trash
    TaskKind.RESTORE -> AdtIcons.History
    TaskKind.OTHER -> AdtIcons.Tasks
}

private fun tdDuration(sec: Long): String {
    val s = sec.coerceAtLeast(0)
    val h = s / 3600
    val m = (s % 3600) / 60
    val r = s % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, r) else "%d:%02d".format(m, r)
}

/** "x / y · %z · hız · kalan" satırı. */
private fun tdStats(t: TaskState, now: Long): String {
    val parts = mutableListOf<String>()
    val countsOnly = t.kind == TaskKind.DELETE || t.kind == TaskKind.TRASH || t.kind == TaskKind.RESTORE
    fun fmt(n: Long) = if (countsOnly) n.toString() else FileRepo.formatSize(n)
    if (t.total > 0) {
        parts += "${fmt(t.done)} / ${fmt(t.total)}"
        parts += "%${(t.done * 100 / t.total).coerceIn(0, 100)}"
    } else if (t.done > 0) {
        parts += fmt(t.done)
    }
    val elapsedMs = (now - t.startedAt).coerceAtLeast(1)
    if (!countsOnly && t.done > 0 && elapsedMs > 800) {
        val speed = t.done * 1000.0 / elapsedMs
        parts += "${FileRepo.formatSize(speed.toLong())}/sn"
        if (t.total > t.done && speed > 0) {
            parts += "kalan " + tdDuration(((t.total - t.done) / speed).toLong())
        }
    }
    parts += "geçen " + tdDuration(elapsedMs / 1000)
    return parts.joinToString(" · ")
}

private fun tdStatusText(t: TaskState): String = when (t.status) {
    TaskStatus.RUNNING -> when {
        t.question != null -> "Cevap bekliyor"
        t.fraction != null -> "%${((t.fraction ?: 0f) * 100).toInt()}" + if (t.current.isNotEmpty()) " · ${t.current}" else ""
        t.current.isNotEmpty() -> t.current
        else -> "Çalışıyor…"
    }
    TaskStatus.DONE -> t.message ?: "Tamamlandı"
    TaskStatus.FAILED -> t.message ?: "Başarısız"
    TaskStatus.CANCELLED -> "İptal edildi"
}

@Composable
fun TaskDialogs(onOpenPath: (String) -> Unit) {
    val tasks by TaskManager.tasks.collectAsState()
    var failed by remember { mutableStateOf<TaskState?>(null) }

    LaunchedEffect(Unit) {
        TaskManager.finished.collect { t ->
            tdBackgrounded.remove(t.id)
            // "Çıkarınca klasörü aç" AppState'te işleniyor; burada yalnızca hata penceresi.
            if (t.status == TaskStatus.FAILED) failed = t
        }
    }

    val asking = tasks.firstOrNull { it.status == TaskStatus.RUNNING && it.question != null }
    val candidate = tasks.lastOrNull {
        it.status == TaskStatus.RUNNING && it.question == null && it.kind != TaskKind.SEARCH && it.id !in tdBackgrounded
    }
    // Kısa süren işlerde pencere yanıp sönmesin diye biraz bekle.
    var readyId by remember { mutableStateOf<Long?>(null) }
    val candidateId = candidate?.id
    LaunchedEffect(candidateId) {
        if (candidateId == null) {
            readyId = null
        } else if (readyId != candidateId) {
            delay(400)
            readyId = candidateId
        }
    }

    if (asking != null) {
        when (val q = asking.question) {
            is TaskQuestion.Conflict -> key(asking.id, q) { TdConflictDialog(asking, q) }
            is TaskQuestion.Password -> key(asking.id, q) { TdPasswordDialog(asking, q) }
            is TaskQuestion.Confirm -> key(asking.id, q) {
                ConfirmDialog(
                    q.title, q.message, q.confirm,
                    onDismiss = { TaskManager.answer(asking.id, TaskAnswer.Confirm(false)) },
                    onConfirm = { TaskManager.answer(asking.id, TaskAnswer.Confirm(true)) },
                )
            }
            null -> Unit
        }
    } else if (candidate != null && readyId == candidate.id) {
        TdProgressDialog(candidate)
    }

    failed?.let { t ->
        AdtDialog(
            title = "İşlem başarısız",
            onDismiss = { failed = null },
            buttons = { DialogButtons("Tamam", { failed = null }, dismiss = null) },
        ) {
            Txt(t.title, AdtTheme.type.bodyStrong)
            Spacer(Modifier.height(6.dp))
            Txt(t.message ?: "Bilinmeyen bir hata oluştu.", AdtTheme.type.body, color = AdtTheme.colors.muted)
        }
    }
}

@Composable
private fun TdProgressDialog(task: TaskState) {
    val c = AdtTheme.colors
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(task.id) {
        while (true) {
            now = System.currentTimeMillis()
            delay(1000)
        }
    }
    val hide: () -> Unit = { if (task.id !in tdBackgrounded) tdBackgrounded.add(task.id) }
    AdtDialog(
        title = task.title,
        onDismiss = hide,
        dismissOnOutside = false,
        buttons = {
            DialogButtons(
                confirm = "Arka planda",
                onConfirm = hide,
                dismiss = "İptal",
                onDismiss = { TaskManager.cancel(task.id) },
            )
        },
    ) {
        Txt(
            task.current.ifEmpty { "Hazırlanıyor…" },
            AdtTheme.type.body, color = c.muted, maxLines = 2,
        )
        Spacer(Modifier.height(14.dp))
        ProgressBar(task.fraction)
        Spacer(Modifier.height(10.dp))
        Txt(tdStats(task, maxOf(now, System.currentTimeMillis())), AdtTheme.type.caption, color = c.muted, maxLines = 2)
    }
}

@Composable
private fun TdConflictDialog(task: TaskState, q: TaskQuestion.Conflict) {
    val c = AdtTheme.colors
    var applyAll by remember { mutableStateOf(false) }
    fun answer(action: ConflictAction) {
        TaskManager.answer(task.id, TaskAnswer.Conflict(ConflictDecision(action, applyAll)))
    }
    AdtDialog(
        title = "\"${q.name}\" zaten var",
        onDismiss = { answer(ConflictAction.CANCEL) },
        dismissOnOutside = false,
        buttons = {
            Column(Modifier.fillMaxWidth()) {
                MenuRow(AdtIcons.Refresh, "Üzerine yaz", { answer(ConflictAction.OVERWRITE) }, tint = c.accentText)
                if (q.detail != null) MenuRow(AdtIcons.History, "Yeniyse üzerine yaz", { answer(ConflictAction.NEWER) }, detail = "eskiyse atla")
                MenuRow(AdtIcons.ChevronRight, "Atla", { answer(ConflictAction.SKIP) })
                MenuRow(AdtIcons.Rename, "Yeniden adlandır", { answer(ConflictAction.RENAME) }, detail = "ad (1)")
                MenuRow(AdtIcons.Close, "İptal", { answer(ConflictAction.CANCEL) }, tint = c.muted)
            }
        },
    ) {
        Txt(task.title, AdtTheme.type.caption, color = c.muted, maxLines = 1)
        Spacer(Modifier.height(6.dp))
        Txt(
            if (q.isDir) "Hedefte aynı adlı bir klasör var. Ne yapılsın?" else "Hedefte aynı adlı bir dosya var. Ne yapılsın?",
            AdtTheme.type.body,
        )
        q.detail?.let { d ->
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TdSide("Hedefteki", d.oldSize, d.oldModified, d.oldModified > d.newModified + 2000, Modifier.weight(1f))
                TdSide("Gelen", d.newSize, d.newModified, d.newModified > d.oldModified + 2000, Modifier.weight(1f))
            }
        }
        Spacer(Modifier.height(6.dp))
        ToggleRow("Hepsine uygula", applyAll, { applyAll = it }, subtitle = "Bu işteki sonraki çakışmalar için de")
        Line()
    }
}

/** Çakışan dosyalardan birinin boyutu ve tarihi; yeni olan işaretlenir. */
@Composable
private fun TdSide(label: String, size: Long, modified: Long, newer: Boolean, modifier: Modifier) {
    val c = AdtTheme.colors
    Column(modifier.clip(AdtTheme.shape).background(c.surface).padding(horizontal = 12.dp, vertical = 10.dp)) {
        Txt(if (newer) "$label · yeni" else label, AdtTheme.type.caption, color = if (newer) c.accentText else c.muted, maxLines = 1)
        Txt(if (size >= 0) FileRepo.formatSize(size) else "?", AdtTheme.type.bodyStrong, maxLines = 1)
        Txt(if (modified > 0) FileRepo.formatDate(modified) else "tarih yok", AdtTheme.type.caption, color = c.muted, maxLines = 2)
    }
}

@Composable
private fun TdPasswordDialog(task: TaskState, q: TaskQuestion.Password) {
    val c = AdtTheme.colors
    var value by remember { mutableStateOf("") }
    var show by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    val submit: () -> Unit = { if (value.isNotEmpty()) TaskManager.answer(task.id, TaskAnswer.Password(value)) }
    val cancel: () -> Unit = { TaskManager.answer(task.id, TaskAnswer.Password(null)) }
    AdtDialog(
        title = "Şifre gerekli",
        onDismiss = cancel,
        dismissOnOutside = false,
        buttons = { DialogButtons("Tamam", submit, onDismiss = cancel, confirmEnabled = value.isNotEmpty()) },
    ) {
        Txt(q.archiveName, AdtTheme.type.bodyStrong, maxLines = 2)
        Spacer(Modifier.height(4.dp))
        if (q.wrongBefore) {
            Txt("Şifre yanlış, tekrar dene.", AdtTheme.type.bodyStrong, color = c.accentText)
        } else {
            Txt("Bu arşiv şifreli. Devam etmek için şifreyi yazın.", AdtTheme.type.body, color = c.muted)
        }
        Spacer(Modifier.height(12.dp))
        TextInput(
            value = value,
            onValueChange = { value = it },
            placeholder = "Şifre",
            style = AdtTheme.type.body,
            password = !show,
            focusRequester = focus,
            onSubmit = { submit() },
            trailing = {
                IconBtn(
                    if (show) AdtIcons.EyeOff else AdtIcons.Eye,
                    if (show) "Şifreyi gizle" else "Şifreyi göster",
                    { show = !show },
                    size = 36.dp, iconSize = 20.dp,
                )
            },
        )
    }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
}

@Composable
fun TasksSheet(visible: Boolean, onDismiss: () -> Unit, onOpenPath: (String) -> Unit) {
    val c = AdtTheme.colors
    val tasks by TaskManager.tasks.collectAsState()
    val running = tasks.count { it.status == TaskStatus.RUNNING }
    AdtSheet(
        visible = visible,
        onDismiss = onDismiss,
        title = "İşler",
        subtitle = if (tasks.isEmpty()) "Hiç iş yok" else "$running çalışıyor · ${tasks.size} toplam",
    ) {
        if (tasks.isEmpty()) {
            MessageBlock(
                "Hiç iş yok",
                "Kopyalama, sıkıştırma ve çıkarma işleri burada görünür.",
                icon = AdtIcons.Tasks,
            )
        } else {
            tasks.reversed().forEach { t ->
                TdTaskRow(
                    t,
                    onShow = {
                        tdBackgrounded.remove(t.id)
                        onDismiss()
                    },
                    onOpen = { p ->
                        onDismiss()
                        onOpenPath(p)
                    },
                )
                Line(Modifier.padding(horizontal = 20.dp))
            }
            if (tasks.any { it.status != TaskStatus.RUNNING }) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp)) {
                    Spacer(Modifier.weight(1f))
                    TextBtn("Temizle", { TaskManager.clearFinished() }, color = c.muted)
                }
            }
        }
    }
}

@Composable
private fun TdTaskRow(t: TaskState, onShow: () -> Unit, onOpen: (String) -> Unit) {
    val c = AdtTheme.colors
    val runningNow = t.status == TaskStatus.RUNNING
    Row(
        Modifier
            .fillMaxWidth()
            .then(if (runningNow) Modifier.press(label = t.title, onClick = onShow) else Modifier)
            .padding(start = 20.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconTile(
            tdKindIcon(t.kind),
            bg = if (runningNow) c.accent else c.surface,
            tint = if (runningNow) c.onAccent else c.ink,
            size = 40.dp,
        )
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Txt(t.title, AdtTheme.type.bodyStrong, maxLines = 1)
            Txt(
                tdStatusText(t), AdtTheme.type.caption,
                color = if (t.status == TaskStatus.FAILED) c.ink else c.muted, maxLines = 2,
            )
            if (runningNow) {
                Spacer(Modifier.height(6.dp))
                ProgressBar(t.fraction)
            }
        }
        Spacer(Modifier.width(6.dp))
        when {
            runningNow -> TextBtn("İptal", { TaskManager.cancel(t.id) }, color = c.muted)
            else -> {
                val p = t.resultPath
                if (t.status == TaskStatus.DONE && p != null) TextBtn("Aç", { onOpen(p) }, color = c.accentText)
                IconBtn(AdtIcons.Close, "Listeden kaldır", { TaskManager.dismiss(t.id) }, tint = c.muted, size = 40.dp, iconSize = 18.dp)
            }
        }
    }
}

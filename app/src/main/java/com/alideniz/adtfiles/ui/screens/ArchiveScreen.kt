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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.alideniz.adtfiles.archive.ArchiveEngine
import com.alideniz.adtfiles.archive.ArchiveEntry
import com.alideniz.adtfiles.archive.ArchiveInfo
import com.alideniz.adtfiles.archive.PasswordRequiredException
import com.alideniz.adtfiles.archive.WrongPasswordException
import com.alideniz.adtfiles.core.NameKey
import com.alideniz.adtfiles.data.FileKind
import com.alideniz.adtfiles.data.FileRepo
import com.alideniz.adtfiles.data.Prefs
import com.alideniz.adtfiles.ops.TaskKind
import com.alideniz.adtfiles.ops.TaskManager
import com.alideniz.adtfiles.ui.AppDialog
import com.alideniz.adtfiles.ui.AppState
import com.alideniz.adtfiles.ui.components.AdtSheet
import com.alideniz.adtfiles.ui.components.BarAction
import com.alideniz.adtfiles.ui.components.FileKindTile
import com.alideniz.adtfiles.ui.components.FileListRowFrame
import com.alideniz.adtfiles.ui.components.IconBtn
import com.alideniz.adtfiles.ui.components.Line
import com.alideniz.adtfiles.ui.components.SkeletonRows
import com.alideniz.adtfiles.ui.components.MenuRow
import com.alideniz.adtfiles.ui.components.MessageBlock
import com.alideniz.adtfiles.ui.components.PathCrumbs
import com.alideniz.adtfiles.ui.components.ProgressBar
import com.alideniz.adtfiles.ui.components.Txt
import com.alideniz.adtfiles.data.PasswordBook
import com.alideniz.adtfiles.ui.icons.AdtIcon
import com.alideniz.adtfiles.ui.icons.AdtIcons
import com.alideniz.adtfiles.ui.theme.AdtTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private fun archNorm(p: String): String = p.trim('/')

private fun archParent(p: String): String = archNorm(p).substringBeforeLast('/', "")

/** Arşiv girdilerinden sanal klasör ağacı: üst klasör yolu → çocuklar. Eksik ara klasörler sentezlenir. */
private fun buildArchiveTree(entries: List<ArchiveEntry>): Map<String, List<ArchiveEntry>> {
    val byPath = LinkedHashMap<String, ArchiveEntry>(entries.size * 2)
    for (e in entries) {
        val n = archNorm(e.path)
        if (n.isEmpty()) continue
        val prev = byPath[n]
        if (prev == null || (e.isDir && !prev.isDir)) byPath[n] = e
    }
    for (n in byPath.keys.toList()) {
        var p = n.substringBeforeLast('/', "")
        while (p.isNotEmpty() && !byPath.containsKey(p)) {
            byPath[p] = ArchiveEntry(
                path = p, name = p.substringAfterLast('/'), isDir = true,
                size = 0, packedSize = 0, modified = 0, encrypted = false,
            )
            p = p.substringBeforeLast('/', "")
        }
    }
    return byPath.entries.groupBy({ it.key.substringBeforeLast('/', "") }, { it.value })
}

private fun archEntryName(e: ArchiveEntry): String = e.name.ifEmpty { archNorm(e.path).substringAfterLast('/') }

/** Klasörler önce, adlar tarayıcıdaki gibi doğal sırada (2 < 10). */
private fun archSorted(list: List<ArchiveEntry>): List<ArchiveEntry> {
    val collator = NameKey.collator()
    return list.map { it to NameKey.of(archEntryName(it), collator) }
        .sortedWith(compareBy<Pair<ArchiveEntry, NameKey>> { !it.first.isDir }.thenBy { it.second })
        .map { it.first }
}

/** Arşiv içi gezinme ekranı. */
@Composable
fun ArchiveScreen(state: AppState, path: String, innerDir: String) {
    val c = AdtTheme.colors
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val charsetPref by Prefs.archiveCharset.collectAsState()
    val charset = charsetPref.takeIf { it.isNotBlank() && it != "auto" }
    val fileName = remember(path) { File(path).name }

    var password by remember(path) { mutableStateOf(PasswordBook.known(path)) }
    var attempt by remember(path) { mutableIntStateOf(0) }
    var info by remember(path) { mutableStateOf<ArchiveInfo?>(null) }
    var tree by remember(path) { mutableStateOf<Map<String, List<ArchiveEntry>>>(emptyMap()) }
    var error by remember(path) { mutableStateOf<String?>(null) }
    var loading by remember(path) { mutableStateOf(true) }
    var busy by remember(path) { mutableStateOf<String?>(null) }
    var selection by remember(path) { mutableStateOf<Set<String>>(emptySet()) }
    var menuOpen by remember { mutableStateOf(false) }
    var entryMenu by remember { mutableStateOf<ArchiveEntry?>(null) }
    val tick = state.refreshTick

    fun askPassword(wrong: Boolean, after: (() -> Unit)? = null) {
        state.dialog = AppDialog.Input(
            title = "Şifre",
            initial = "",
            placeholder = "Arşiv şifresi",
            confirm = "Aç",
            password = true,
            message = if (wrong) "Şifre yanlış. Tekrar dene." else "“$fileName” şifreli.",
            onCancel = { if (info == null) state.pop() },
        ) { pw ->
            password = pw
            attempt++
            after?.invoke()
        }
    }

    LaunchedEffect(path, password, attempt, tick, charset) {
        loading = true
        try {
            val (opened, used) = ArchiveEngine.openWithKnown(path, password, charset)
            if (used != password) password = used
            // On binlerce girdili arşivde ağacı kurmak ana iş parçacığını dondururdu.
            tree = withContext(Dispatchers.Default) { buildArchiveTree(opened.entries) }
            info = opened
            error = null
        } catch (e: CancellationException) {
            throw e
        } catch (e: PasswordRequiredException) {
            askPassword(false)
        } catch (e: WrongPasswordException) {
            askPassword(true)
        } catch (e: Exception) {
            error = e.message ?: "Arşiv açılamadı."
        }
        loading = false
    }

    LaunchedEffect(innerDir) { selection = emptySet() }
    BackHandler(enabled = selection.isNotEmpty()) { selection = emptySet() }

    val children = remember(tree, innerDir) { archSorted(tree[innerDir].orEmpty()) }
    val editable = info?.editable == true

    /** Şifre sormadan önce bu oturumda ya da ayarlarda kayıtlı olanları dener. */
    suspend fun extractKnown(e: ArchiveEntry): File {
        var first: Exception? = null
        for (p in (listOf(password) + PasswordBook.candidates(path)).distinct()) {
            try {
                return ArchiveEngine.extractEntryToCache(ctx, path, e.path, p, charset).also {
                    if (p != null && e.encrypted) { password = p; PasswordBook.remember(path, p) }
                }
            } catch (x: PasswordRequiredException) {
                if (first == null) first = x
            } catch (x: WrongPasswordException) {
                if (first == null || first is PasswordRequiredException && password != null) first = x
            }
        }
        throw first ?: PasswordRequiredException()
    }

    // Arşivden açıp düzenlediği dosyayla geri döndü (kendi düzenleyicimiz ya da başka uygulama)
    LaunchedEffect(path, tick) { state.checkArchiveEdit(path) }

    fun openEntry(e: ArchiveEntry) {
        if (e.isDir) { state.setArchiveDir(archNorm(e.path)); return }
        scope.launch {
            busy = archEntryName(e)
            try {
                val f = extractKnown(e)
                state.archiveEdit = if (info?.editable == true) AppState.ArchiveEdit(path, archNorm(e.path), f, password) else null
                state.openExtracted(f.absolutePath)
            } catch (x: CancellationException) {
                throw x
            } catch (x: PasswordRequiredException) {
                askPassword(false) { openEntry(e) }
            } catch (x: WrongPasswordException) {
                askPassword(true) { openEntry(e) }
            } catch (x: Exception) {
                state.toast(x.message ?: "Açılamadı")
            } finally {
                busy = null
            }
        }
    }

    fun selectedEntries(): List<ArchiveEntry> = children.filter { it.path in selection }
    fun inArchive(name: String) = if (innerDir.isEmpty()) name else "$innerDir/$name"
    val stripPrefix = if (innerDir.isEmpty()) "" else "$innerDir/"

    fun extractSelected(list: List<ArchiveEntry>) {
        state.dialog = AppDialog.Extract(path, list.map { it.path }, stripPrefix, password)
        selection = emptySet()
    }

    fun deleteEntries(list: List<ArchiveEntry>) {
        if (list.isEmpty()) return
        val label = if (list.size == 1) "“${archEntryName(list[0])}”" else "${list.size} öğe"
        state.dialog = AppDialog.Confirm("Arşivden silinsin mi?", "$label arşivden kalıcı olarak silinecek.", "Sil") {
            val pw = password
            val paths = list.map { it.path }
            selection = emptySet()
            TaskManager.start(TaskKind.ARCHIVE_EDIT, "$label arşivden siliniyor") {
                ArchiveEngine.deleteEntries(path, paths, pw, this)
                path
            }
        }
    }

    fun renameEntry(e: ArchiveEntry) {
        val old = archEntryName(e)
        state.dialog = AppDialog.Input("Yeniden adlandır", old, "Yeni ad", "Kaydet") { newName ->
            if (newName != old) {
                val pw = password
                selection = emptySet()
                TaskManager.start(TaskKind.ARCHIVE_EDIT, "“$old” yeniden adlandırılıyor") {
                    ArchiveEngine.renameEntry(path, e.path, newName, pw, this)
                    path
                }
            }
        }
    }

    fun addFiles(sources: List<String>) {
        if (sources.isEmpty()) return
        val pw = password
        val dest = innerDir
        TaskManager.start(TaskKind.ARCHIVE_EDIT, "${state.countLabel(sources)} arşive ekleniyor") {
            ArchiveEngine.addFiles(path, sources, dest, pw, this)
            path
        }
    }

    fun newFolder() {
        state.dialog = AppDialog.Input("Arşivde yeni klasör", "", "Klasör adı", "Oluştur") { name ->
            val pw = password
            val dirPath = inArchive(name)
            TaskManager.start(TaskKind.ARCHIVE_EDIT, "“$name” klasörü oluşturuluyor") {
                ArchiveEngine.createFolder(path, dirPath, pw, this)
                path
            }
        }
    }

    val selectionMode = selection.isNotEmpty()
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    Box(Modifier.fillMaxSize().background(c.paper)) {
        Column(Modifier.fillMaxSize()) {
            // ------------------------------------------------ üst çubuk
            Column(Modifier.fillMaxWidth().background(c.paper).statusBarsPadding()) {
                Row(
                    Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (selectionMode) {
                        IconBtn(AdtIcons.Close, "Seçimi kapat", { selection = emptySet() })
                        Txt("${selection.size} seçili", AdtTheme.type.title, maxLines = 1, modifier = Modifier.weight(1f).padding(horizontal = 6.dp))
                        IconBtn(AdtIcons.SelectAll, "Tümünü seç", { selection = children.map { it.path }.toSet() })
                        IconBtn(AdtIcons.Swap, "Tersine çevir", {
                            selection = children.map { it.path }.filterNot { it in selection }.toSet()
                        })
                    } else {
                        IconBtn(AdtIcons.Back, "Geri", { state.onBack() })
                        Column(Modifier.weight(1f).padding(horizontal = 6.dp)) {
                            Txt(fileName, AdtTheme.type.title, maxLines = 1)
                            val i = info
                            if (i != null) {
                                val files = remember(i) { i.entries.count { !it.isDir } }
                                val ratio = if (i.totalSize > 0 && i.packedSize > 0) " · %" + (i.packedSize * 100 / i.totalSize) else ""
                                Txt(
                                    "${i.format} · $files dosya · ${FileRepo.formatSize(i.totalSize)}$ratio" +
                                        if (i.encrypted) " · ŞİFRELİ" else "",
                                    AdtTheme.type.caption, color = c.muted, maxLines = 1,
                                )
                            }
                        }
                        IconBtn(AdtIcons.Extract, "Tümünü çıkar", { state.extractDialog(path, password) }, enabled = info != null)
                        IconBtn(AdtIcons.More, "Arşiv menüsü", { menuOpen = true })
                    }
                }
                val crumbLabels = remember(fileName, innerDir) {
                    listOf(fileName) + innerDir.split('/').filter { it.isNotEmpty() }
                }
                PathCrumbs(
                    labels = crumbLabels,
                    onSegment = { idx ->
                        val parts = innerDir.split('/').filter { it.isNotEmpty() }
                        state.setArchiveDir(parts.take(idx).joinToString("/"))
                    },
                    modifier = Modifier.padding(start = 20.dp),
                )
                if (busy != null || (loading && info != null)) ProgressBar(null) else Line()
            }

            // ------------------------------------------------ liste
            Box(Modifier.weight(1f).fillMaxWidth()) {
                val i = info
                when {
                    i == null && error != null -> MessageBlock(
                        "Arşiv açılamadı", error ?: "", icon = AdtIcons.Warning,
                        action = "Tekrar dene", onAction = { attempt++ },
                    )
                    i == null -> SkeletonRows()
                    children.isEmpty() -> MessageBlock("Boş", "Bu klasörde girdi yok.", icon = AdtIcons.FolderOpen)
                    else -> {
                        val listState = rememberLazyListState()
                        LaunchedEffect(innerDir) { listState.scrollToItem(0) }
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(top = 4.dp, bottom = if (selectionMode) 16.dp else navBottom + 24.dp),
                        ) {
                            items(children, key = { it.path }) { e ->
                                ArchiveEntryRow(
                                    entry = e,
                                    childCount = if (e.isDir) tree[archNorm(e.path)]?.size ?: 0 else -1,
                                    selected = e.path in selection,
                                    selectionMode = selectionMode,
                                    onClick = {
                                        if (selection.isNotEmpty()) {
                                            selection = if (e.path in selection) selection - e.path else selection + e.path
                                        } else openEntry(e)
                                    },
                                    onLongClick = {
                                        selection = if (e.path in selection) selection - e.path else selection + e.path
                                    },
                                    onMore = { entryMenu = e },
                                )
                            }
                        }
                    }
                }
            }

            // ------------------------------------------------ seçim çubuğu
            if (selectionMode) {
                val sel = selectedEntries()
                Column(Modifier.fillMaxWidth().background(c.paper).navigationBarsPadding()) {
                    Line()
                    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
                        BarAction(AdtIcons.Extract, "Çıkar", { extractSelected(sel) }, Modifier.weight(1f))
                        BarAction(AdtIcons.Trash, "Sil", { deleteEntries(sel) }, Modifier.weight(1f), enabled = editable)
                        BarAction(
                            AdtIcons.Rename, "Ad değiştir",
                            { sel.singleOrNull()?.let { renameEntry(it) } },
                            Modifier.weight(1f), enabled = editable && sel.size == 1,
                        )
                        BarAction(
                            AdtIcons.Info, "Özellikler",
                            {
                                val inf = info
                                val one = sel.singleOrNull()
                                if (inf != null && one != null) state.dialog = AppDialog.EntryProps(inf, one)
                            },
                            Modifier.weight(1f), enabled = sel.size == 1,
                        )
                    }
                }
            }
        }

        // ------------------------------------------------ arşiv menüsü
        AdtSheet(visible = menuOpen, onDismiss = { menuOpen = false }, title = fileName, subtitle = info?.format) {
            fun act(block: () -> Unit): () -> Unit = { menuOpen = false; block() }
            MenuRow(AdtIcons.Extract, "Tümünü çıkar…", act { state.extractDialog(path, password) })
            MenuRow(AdtIcons.Extract, "Buraya çıkar", act { state.extractHere(path, password) })
            MenuRow(
                AdtIcons.FolderOpen, "./${ArchiveEngine.baseName(fileName)}/ klasörüne çıkar",
                act { state.extractToNamed(path, password) },
            )
            MenuRow(AdtIcons.Test, "Test et", act { state.testArchive(path, password) })
            if (editable) {
                Line()
                val clip = state.clipboard
                if (clip != null) {
                    MenuRow(AdtIcons.Paste, "Panodakileri arşive ekle", act { addFiles(clip.paths) }, detail = "${clip.paths.size} öğe")
                }
                MenuRow(AdtIcons.FolderAdd, "Klasör ekle…", act {
                    state.dialog = AppDialog.FolderPick("Arşive eklenecek klasör", state.browserDir) { dir -> addFiles(listOf(dir)) }
                })
                MenuRow(AdtIcons.Folder, "Yeni klasör", act { newFolder() })
            }
            Line()
            MenuRow(AdtIcons.Info, "Arşiv bilgisi", act { info?.let { state.dialog = AppDialog.ArchiveSummary(it) } })
            MenuRow(AdtIcons.Share, "Arşivi paylaş", act { state.share(listOf(path)) })
            MenuRow(AdtIcons.FolderOpen, "Arşivin klasörüne git", act { File(path).parent?.let { state.goToDir(it) } })
            Spacer(Modifier.height(8.dp))
        }

        // ------------------------------------------------ girdi menüsü
        val em = entryMenu
        AdtSheet(
            visible = em != null,
            onDismiss = { entryMenu = null },
            title = em?.let { archEntryName(it) },
            subtitle = em?.let { if (it.isDir) "Klasör" else FileRepo.formatSize(it.size) },
        ) {
            val e = em
            if (e != null) {
                fun act(block: () -> Unit): () -> Unit = { entryMenu = null; block() }
                MenuRow(AdtIcons.Open, if (e.isDir) "Aç" else "Görüntüle", act { openEntry(e) })
                MenuRow(AdtIcons.Extract, "Çıkar…", act { extractSelected(listOf(e)) })
                if (editable) {
                    MenuRow(AdtIcons.Rename, "Yeniden adlandır", act { renameEntry(e) })
                    MenuRow(AdtIcons.Trash, "Sil", act { deleteEntries(listOf(e)) })
                }
                MenuRow(AdtIcons.Info, "Özellikler", act { info?.let { state.dialog = AppDialog.EntryProps(it, e) } })
                Spacer(Modifier.height(8.dp))
            }
        }
    }
}

@Composable
private fun ArchiveEntryRow(
    entry: ArchiveEntry,
    childCount: Int,
    selected: Boolean,
    selectionMode: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onMore: () -> Unit,
) {
    val c = AdtTheme.colors
    val name = archEntryName(entry)
    val subtitle = if (entry.isDir) {
        "$childCount öğe"
    } else {
        val sizes = if (entry.packedSize > 0) "${FileRepo.formatSize(entry.size)} → ${FileRepo.formatSize(entry.packedSize)}"
        else FileRepo.formatSize(entry.size)
        if (entry.modified > 0) "$sizes · ${FileRepo.formatDate(entry.modified)}" else sizes
    }
    FileListRowFrame(
        title = name,
        subtitle = subtitle,
        selected = selected,
        selectionMode = selectionMode,
        onClick = onClick,
        onLongClick = onLongClick,
        onMore = onMore,
        badge = if (entry.encrypted) AdtIcons.Lock else null,
    ) {
        Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
            if (entry.isDir) {
                AdtIcon(AdtIcons.FolderFilled, null, tint = c.accent, size = 34.dp)
            } else {
                val kind = remember(name) { FileRepo.kindOf(name, false) }
                FileKindTile(kind, if (kind == FileKind.OTHER) FileRepo.extOf(name) else "", Modifier.matchParentSize())
            }
        }
    }
}

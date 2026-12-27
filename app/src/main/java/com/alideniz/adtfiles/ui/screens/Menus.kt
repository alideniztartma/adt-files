package com.alideniz.adtfiles.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.alideniz.adtfiles.core.TR_LOCALE
import com.alideniz.adtfiles.BuildConfig
import com.alideniz.adtfiles.archive.ArchiveEngine
import com.alideniz.adtfiles.archive.ArchiveInfo
import com.alideniz.adtfiles.data.FileItem
import com.alideniz.adtfiles.data.FileKind
import com.alideniz.adtfiles.data.FileRepo
import com.alideniz.adtfiles.data.Prefs
import com.alideniz.adtfiles.data.SortBy
import com.alideniz.adtfiles.ops.Launcher
import com.alideniz.adtfiles.ui.AppDialog
import com.alideniz.adtfiles.ui.AppSheet
import com.alideniz.adtfiles.ui.AppState
import com.alideniz.adtfiles.ui.Screen
import com.alideniz.adtfiles.ui.components.AdtDialog
import com.alideniz.adtfiles.ui.components.AdtSheet
import com.alideniz.adtfiles.ui.components.ChoiceChips
import com.alideniz.adtfiles.ui.components.ConfirmDialog
import com.alideniz.adtfiles.ui.components.DialogButtons
import com.alideniz.adtfiles.ui.components.FieldLabel
import com.alideniz.adtfiles.ui.components.InputDialog
import com.alideniz.adtfiles.ui.components.Line
import com.alideniz.adtfiles.ui.components.MenuRow
import com.alideniz.adtfiles.ui.components.ToggleRow
import com.alideniz.adtfiles.ui.components.Txt
import com.alideniz.adtfiles.ui.components.fileItemSubtitle
import com.alideniz.adtfiles.ui.dialogs.ArchiveEntryPropertiesDialog
import com.alideniz.adtfiles.archive.Volumes
import com.alideniz.adtfiles.data.Saf
import com.alideniz.adtfiles.ui.dialogs.BatchRenameDialog
import com.alideniz.adtfiles.ui.dialogs.SplitFileDialog
import com.alideniz.adtfiles.ui.dialogs.CompressDialog
import com.alideniz.adtfiles.ui.dialogs.ExtractDialog
import com.alideniz.adtfiles.ui.dialogs.FolderPickerDialog
import com.alideniz.adtfiles.ui.dialogs.PropertiesDialog
import com.alideniz.adtfiles.ui.icons.AdtIcons
import com.alideniz.adtfiles.ui.theme.AdtTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/* Bağlam menüleri (alt sayfalar) ve kökteki diyaloglar. */

/** Bundan küçük dosyayı bölmenin anlamı yok; menüyü uzatmasın. */
private const val SPLIT_FROM = 8L * 1024 * 1024

private val MENU_SPLIT_EXTS = setOf("apks", "xapk", "apkm")

private fun menuIsArchive(item: FileItem): Boolean =
    !item.isDir && item.ext.lowercase() != "apk" && (item.kind == FileKind.ARCHIVE || item.ext.lowercase() in MENU_SPLIT_EXTS)

/** Kökteki tek alt sayfa katmanı. Kapanırken son içerik animasyon bitene kadar çizilir. */
@Composable
fun AppSheetLayer(state: AppState) {
    val current = state.sheet
    val holder = remember { arrayOfNulls<AppSheet>(1) }
    if (current != null) holder[0] = current
    val s = holder[0] ?: return
    val close: () -> Unit = { state.sheet = null }
    fun act(block: () -> Unit): () -> Unit = { state.sheet = null; block() }

    val (title, subtitle) = when (s) {
        is AppSheet.Item -> s.item.name to fileItemSubtitle(s.item, true)
        is AppSheet.Apk -> s.item.name to FileRepo.formatSize(s.item.size)
        is AppSheet.SplitApk -> s.item.name to "Bölünmüş APK paketi · " + FileRepo.formatSize(s.item.size)
        is AppSheet.OpenWith -> "Birlikte aç" to File(s.path).name
        AppSheet.Sort -> "Sırala ve göster" to null
        is AppSheet.BrowserMenu -> (File(s.dir).name.ifEmpty { s.dir }) to s.dir
        is AppSheet.Create -> "Oluştur" to s.dir
        is AppSheet.SelectionMore -> "${s.paths.size} öğe seçili" to null
        is AppSheet.BatchExtract -> (if (s.paths.size == 1) File(s.paths[0]).name else "${s.paths.size} arşivi çıkar") to "Hedef seç"
    }

    AdtSheet(visible = current != null, onDismiss = close, title = title, subtitle = subtitle) {
        when (s) {
            is AppSheet.Item -> ItemMenuContent(state, s.item, s.archiveFirst, ::act)
            is AppSheet.Apk -> ApkMenuContent(state, s.item, ::act)
            is AppSheet.SplitApk -> {
                val p = s.item.path
                MenuRow(AdtIcons.Install, "Kur (bölünmüş)", act { state.installSplit(p) }, tint = AdtTheme.colors.accentText)
                MenuRow(AdtIcons.Eye, "İçeriği görüntüle", act { state.openArchive(p) })
                MenuRow(AdtIcons.Extract, "Çıkar…", act { state.extractDialog(p) })
                Line()
                CommonFileRows(state, s.item, ::act)
            }
            is AppSheet.OpenWith -> {
                val p = s.path
                val kind = FileRepo.kindOf(File(p).name, false)
                MenuRow(AdtIcons.Doc, "ADT metin düzenleyici", act { state.push(Screen.Editor(p)) })
                if (kind == FileKind.IMAGE) MenuRow(AdtIcons.Image, "ADT görsel görüntüleyici", act { state.push(Screen.Image(listOf(p), 0)) })
                if (ArchiveEngine.isArchive(p)) MenuRow(AdtIcons.Archive, "Arşiv olarak", act { state.openArchive(p) })
                Line()
                MenuRow(AdtIcons.Doc, "Metin", act { Launcher.openAs(state.activity, p, "text") })
                MenuRow(AdtIcons.Image, "Görsel", act { Launcher.openAs(state.activity, p, "image") })
                MenuRow(AdtIcons.Audio, "Ses", act { Launcher.openAs(state.activity, p, "audio") })
                MenuRow(AdtIcons.Video, "Video", act { Launcher.openAs(state.activity, p, "video") })
                MenuRow(AdtIcons.Apps, "Hepsi", act { Launcher.openAs(state.activity, p, "*") })
            }
            AppSheet.Sort -> SortSheetContent()
            is AppSheet.BrowserMenu -> {
                val d = s.dir
                val showHidden by Prefs.showHidden.collectAsState()
                val viewMode by Prefs.viewMode.collectAsState()
                MenuRow(AdtIcons.Refresh, "Yenile", act { state.refresh() })
                MenuRow(AdtIcons.FolderAdd, "Yeni klasör", act { state.newFolder(d) })
                MenuRow(AdtIcons.FileAdd, "Yeni dosya", act { state.newFile(d) })
                MenuRow(AdtIcons.SelectAll, "Tümünü seç", act { state.selectAll() })
                MenuRow(
                    if (showHidden) AdtIcons.EyeOff else AdtIcons.Eye, "Gizli dosyalar",
                    { Prefs.setShowHidden(!showHidden) }, detail = if (showHidden) "Gösteriliyor" else "Gizli",
                )
                MenuRow(
                    if (viewMode == "grid") AdtIcons.ListView else AdtIcons.Grid, "Görünüm",
                    { Prefs.setViewMode(if (viewMode == "grid") "list" else "grid") },
                    detail = if (viewMode == "grid") "Izgara" else "Liste",
                )
                MenuRow(AdtIcons.Sort, "Sırala…", { state.sheet = AppSheet.Sort })
                Line()
                MenuRow(AdtIcons.Bookmark, if (Prefs.isBookmarked(d)) "Yer iminden kaldır" else "Yer imine ekle", act { state.toggleBookmark(d) })
                MenuRow(AdtIcons.Link, "Yolu kopyala", act { state.copyPath(d) })
                if (!Saf.isRestricted(d)) MenuRow(AdtIcons.Home, "Ana ekrana ekle", act { state.pinToHome(d) }, detail = "Kısayol")
                MenuRow(AdtIcons.Compress, "Bu klasörü sıkıştır", act { state.compress(listOf(d)) })
                MenuRow(AdtIcons.Stats, "Burada ne yer kaplıyor?", act { state.openTool(Screen.Analysis(d)) })
                MenuRow(AdtIcons.Info, "Klasör özellikleri", act { state.properties(listOf(d)) })
                MenuRow(AdtIcons.Home, "Ana klasöre git", act { state.goToDir(Prefs.homeDir.value) })
                Line()
                MenuRow(AdtIcons.Tasks, "İşler", act { state.tasksVisible = true })
                MenuRow(AdtIcons.Settings, "Ayarlar", act { state.openSettings() })
            }
            is AppSheet.Create -> {
                val d = s.dir
                MenuRow(AdtIcons.FolderAdd, "Yeni klasör", act { state.newFolder(d) })
                MenuRow(AdtIcons.FileAdd, "Yeni dosya", act { state.newFile(d) })
                MenuRow(AdtIcons.Compress, "Arşiv oluştur", act {
                    val sel = state.selection.toList()
                    state.compress(if (sel.isEmpty()) listOf(d) else sel)
                }, detail = if (state.selection.isEmpty()) "Bu klasörden" else "Seçilenlerden")
                if (state.clipboard != null) {
                    MenuRow(AdtIcons.Paste, "Buraya yapıştır", act { state.paste(d) })
                }
            }
            is AppSheet.SelectionMore -> {
                val paths = s.paths
                val single = paths.singleOrNull()
                if (single != null) MenuRow(AdtIcons.Rename, "Yeniden adlandır", act { state.rename(single) })
                else if (paths.none { Saf.isRestricted(it) }) MenuRow(AdtIcons.Rename, "Toplu ad değiştir…", act { state.batchRename(paths) })
                MenuRow(AdtIcons.Copy, "Kopyala…", act { state.copyTo(paths, move = false) })
                MenuRow(AdtIcons.Cut, "Taşı…", act { state.copyTo(paths, move = true) })
                MenuRow(AdtIcons.Share, "Paylaş", act { state.share(paths) })
                MenuRow(AdtIcons.Compress, "Sıkıştır", act { state.compress(paths) })
                if (single != null) MenuRow(AdtIcons.Link, "Yolu kopyala", act { state.copyPath(single) })
                MenuRow(AdtIcons.Bookmark, "Yer imine ekle", act { state.bookmarkAll(paths) })
                MenuRow(AdtIcons.Info, "Özellikler", act { state.properties(paths) })
                MenuRow(AdtIcons.Trash, "Sil", act { state.delete(paths) })
            }
            is AppSheet.BatchExtract -> {
                val paths = s.paths
                MenuRow(AdtIcons.Extract, "Buraya çıkar", act {
                    state.startBatchExtract(paths) { File(it).parent ?: Prefs.homeDir.value }
                })
                MenuRow(
                    AdtIcons.FolderOpen,
                    if (paths.size == 1) "./${ArchiveEngine.baseName(File(paths[0]).name)}/ klasörüne çıkar" else "Her birini ./ad/ klasörüne çıkar",
                    act { state.startBatchExtract(paths) { state.namedDest(it) } },
                )
                MenuRow(AdtIcons.Folder, "Klasör seç…", act {
                    state.dialog = AppDialog.FolderPick("Çıkarılacak yer", state.browserDir) { dest ->
                        state.startBatchExtract(paths) { dest }
                    }
                })
                if (paths.size == 1) MenuRow(AdtIcons.Settings, "Çıkar… (seçenekler)", act { state.extractDialog(paths[0]) })
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}

/** Arşiv eylemleri + ortak dosya eylemleri. */
@Composable
private fun ItemMenuContent(state: AppState, item: FileItem, archiveFirst: Boolean, act: (() -> Unit) -> () -> Unit) {
    val p = item.path
    val isArchive = menuIsArchive(item)
    val archiveRows: @Composable () -> Unit = {
        MenuRow(AdtIcons.Eye, "Görüntüle", act { state.openArchive(p) })
        MenuRow(AdtIcons.Extract, "Buraya çıkar", act { state.extractHere(p) })
        MenuRow(AdtIcons.FolderOpen, "./${ArchiveEngine.baseName(item.name)}/ klasörüne çıkar", act { state.extractToNamed(p) })
        MenuRow(AdtIcons.Settings, "Çıkar…", act { state.extractDialog(p) })
        MenuRow(AdtIcons.Test, "Test et", act { state.testArchive(p) })
    }
    if (isArchive && archiveFirst) {
        archiveRows()
        Line()
    } else {
        MenuRow(AdtIcons.Open, "Aç", act { state.openDirect(item) })
        if (!item.isDir) MenuRow(AdtIcons.Apps, "Birlikte aç…", { state.sheet = AppSheet.OpenWith(p) })
        if (isArchive) {
            Line()
            archiveRows()
        }
        Line()
    }
    CommonFileRows(state, item, act)
}

@Composable
private fun CommonFileRows(state: AppState, item: FileItem, act: (() -> Unit) -> () -> Unit) {
    val p = item.path
    val list = listOf(p)
    MenuRow(AdtIcons.Copy, "Kopyala", act { state.copyToClipboard(list, cut = false) })
    MenuRow(AdtIcons.Cut, "Kes", act { state.copyToClipboard(list, cut = true) })
    MenuRow(AdtIcons.Copy, "Kopyala…", act { state.copyTo(list, move = false) }, detail = "Klasör seç")
    MenuRow(AdtIcons.Cut, "Taşı…", act { state.copyTo(list, move = true) }, detail = "Klasör seç")
    MenuRow(AdtIcons.Rename, "Yeniden adlandır", act { state.rename(p) })
    MenuRow(AdtIcons.Trash, "Sil", act { state.delete(list) })
    MenuRow(AdtIcons.Compress, "Sıkıştır…", act { state.compress(list) })
    if (!item.isDir) MenuRow(AdtIcons.Share, "Paylaş", act { state.share(list) })
    if (!item.isDir && !Saf.isRestricted(p)) {
        if (Volumes.isNumberedPart(item.name)) MenuRow(AdtIcons.Compress, "Parçaları birleştir", act { state.startJoin(p) })
        else if (item.size > SPLIT_FROM) MenuRow(AdtIcons.Split, "Parçalara böl…", act { state.dialog = AppDialog.SplitFile(p) })
    }
    MenuRow(AdtIcons.Link, "Yolu kopyala", act { state.copyPath(p) })
    if (item.isDir && !Saf.isRestricted(p)) MenuRow(AdtIcons.Home, "Ana ekrana ekle", act { state.pinToHome(p) })
    MenuRow(AdtIcons.Bookmark, if (Prefs.isBookmarked(p)) "Yer iminden kaldır" else "Yer imine ekle", act { state.toggleBookmark(p) })
    MenuRow(AdtIcons.Info, "Özellikler", act { state.properties(list) })
}

@Composable
private fun ApkMenuContent(state: AppState, item: FileItem, act: (() -> Unit) -> () -> Unit) {
    val c = AdtTheme.colors
    val p = item.path
    var line by remember(p) { mutableStateOf<String?>(null) }
    LaunchedEffect(p) {
        line = withContext(Dispatchers.IO) {
            runCatching {
                Launcher.apkInfo(state.activity, p)?.let { i ->
                    listOfNotNull(i.label, i.versionName?.let { "v$it" }, i.packageName).joinToString(" · ")
                }
            }.getOrNull()
        }
    }
    line?.let {
        Txt(it, AdtTheme.type.caption, color = c.muted, maxLines = 2, modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
    }
    MenuRow(AdtIcons.Install, "Kur", act { Launcher.installApk(state.activity, p) }, tint = c.accentText)
    MenuRow(AdtIcons.Eye, "İçeriği görüntüle", act { state.openArchive(p) })
    MenuRow(AdtIcons.Apps, "Birlikte aç…", { state.sheet = AppSheet.OpenWith(p) })
    Line()
    CommonFileRows(state, item, act)
}

@Composable
private fun SortSheetContent() {
    val sort by Prefs.sort.collectAsState()
    val showHidden by Prefs.showHidden.collectAsState()
    val showThumbs by Prefs.showThumbnails.collectAsState()
    val showSize by Prefs.showFolderSize.collectAsState()
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
        FieldLabel("Ölçüt")
        ChoiceChips(
            listOf(SortBy.NAME to "Ad", SortBy.SIZE to "Boyut", SortBy.DATE to "Tarih", SortBy.TYPE to "Tür"),
            sort.by,
            { Prefs.setSort(sort.copy(by = it)) },
        )
        FieldLabel("Yön")
        ChoiceChips(listOf(true to "Artan", false to "Azalan"), sort.ascending, { Prefs.setSort(sort.copy(ascending = it)) })
        Spacer(Modifier.height(8.dp))
        ToggleRow("Klasörler önce", sort.foldersFirst, { Prefs.setSort(sort.copy(foldersFirst = it)) })
        ToggleRow("Gizli dosyaları göster", showHidden, { Prefs.setShowHidden(it) })
        ToggleRow("Küçük resimler", showThumbs, { Prefs.setShowThumbnails(it) })
        ToggleRow("Klasör boyutları", showSize, { Prefs.setShowFolderSize(it) }, subtitle = "Liste görünümünde, klasör göründükçe hesaplanır")
    }
}

/** Kökteki diyalog katmanı (D'nin diyalogları + basit giriş/onay pencereleri). */
@Composable
fun AppDialogLayer(state: AppState) {
    val d = state.dialog ?: return
    val dismiss: () -> Unit = { state.dialog = null }
    key(d) {
        when (d) {
            is AppDialog.Input -> InputDialog(
                title = d.title,
                initial = d.initial,
                placeholder = d.placeholder,
                confirm = d.confirm,
                onDismiss = { state.dialog = null; d.onCancel?.invoke() },
                onConfirm = { v -> state.dialog = null; d.onConfirm(v) },
                password = d.password,
                message = d.message,
            )
            is AppDialog.Confirm -> ConfirmDialog(
                d.title, d.message, d.confirm, dismiss,
                onConfirm = { state.dialog = null; d.onConfirm() },
                extra = d.extra,
                onExtra = d.onExtra?.let { f -> { state.dialog = null; f() } },
            )
            is AppDialog.FolderPick -> FolderPickerDialog(d.title, d.startDir, dismiss) { dest -> state.dialog = null; d.onPick(dest) }
            is AppDialog.Compress -> CompressDialog(d.sources, dismiss) { out, opts ->
                state.dialog = null
                state.startCompress(d.sources, out, opts)
            }
            is AppDialog.Extract -> ExtractDialog(d.archivePath, d.entries, d.stripPrefix, dismiss) { opts ->
                state.dialog = null
                state.startExtract(d.archivePath, opts.copy(password = opts.password ?: d.password))
            }
            is AppDialog.Properties -> PropertiesDialog(d.paths, dismiss)
            is AppDialog.EntryProps -> ArchiveEntryPropertiesDialog(d.info, d.entry, dismiss)
            is AppDialog.ArchiveSummary -> ArchiveSummaryDialog(d.info, dismiss)
            AppDialog.About -> AboutAppDialog(dismiss)
            is AppDialog.BatchRename -> BatchRenameDialog(d.paths, dismiss) { pairs -> state.dialog = null; state.startBatchRename(pairs) }
            is AppDialog.SplitFile -> SplitFileDialog(File(d.path), dismiss) { part -> state.dialog = null; state.startSplit(d.path, part) }
        }
    }
}

@Composable
private fun InfoLine(label: String, value: String) {
    val c = AdtTheme.colors
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Txt(label.uppercase(TR_LOCALE), AdtTheme.type.label, color = c.muted)
        Spacer(Modifier.height(2.dp))
        Txt(value, AdtTheme.type.body)
    }
}

@Composable
private fun ArchiveSummaryDialog(info: ArchiveInfo, onDismiss: () -> Unit) {
    val files = remember(info) { info.entries.count { !it.isDir } }
    val dirs = remember(info) { info.entries.count { it.isDir } }
    AdtDialog(
        title = File(info.path).name,
        onDismiss = onDismiss,
        buttons = { DialogButtons("Tamam", onDismiss, dismiss = null) },
    ) {
        InfoLine("Biçim", info.format)
        InfoLine("İçerik", "$files dosya · $dirs klasör")
        InfoLine("Boyut", FileRepo.formatSize(info.totalSize))
        InfoLine("Sıkışık boyut", FileRepo.formatSize(info.packedSize))
        if (info.totalSize > 0 && info.packedSize > 0) InfoLine("Oran", "%" + (info.packedSize * 100 / info.totalSize))
        InfoLine(
            "Özellikler",
            listOfNotNull(
                if (info.encrypted) "Şifreli" else "Şifresiz",
                if (info.headerEncrypted) "adlar şifreli" else null,
                if (info.solid) "katı (solid)" else null,
                if (info.multiVolume) "çok parçalı" else null,
                if (info.editable) "düzenlenebilir" else "salt okunur",
            ).joinToString(" · "),
        )
        InfoLine("Konum", info.path)
        if (!info.comment.isNullOrBlank()) InfoLine("Açıklama", info.comment)
    }
}

@Composable
private fun AboutAppDialog(onDismiss: () -> Unit) {
    val c = AdtTheme.colors
    AdtDialog(
        title = "ADT Files",
        onDismiss = onDismiss,
        buttons = { DialogButtons("Tamam", onDismiss, dismiss = null) },
    ) {
        Txt("Dosya yöneticisi ve arşivleyici.", AdtTheme.type.body, color = c.muted)
        InfoLine("Sürüm", "${BuildConfig.VERSION_NAME} (yapı ${BuildConfig.BUILD_NUMBER})")
        InfoLine("Açılabilen biçimler", ArchiveEngine.readFormats.joinToString(", "))
        InfoLine("Oluşturulabilen biçimler", "7z, zip, tar, tar.gz, tar.bz2, tar.xz, tar.lz4, tar.zst, gz, bz2, xz, lz4, zst")
    }
}

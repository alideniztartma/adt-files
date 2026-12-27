package com.alideniz.adtfiles.ui

import android.os.Build
import android.os.SystemClock
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.alideniz.adtfiles.archive.ArchiveEngine
import com.alideniz.adtfiles.archive.ArchiveEntry
import com.alideniz.adtfiles.archive.ArchiveInfo
import com.alideniz.adtfiles.archive.CompressOptions
import com.alideniz.adtfiles.archive.ExtractOptions
import com.alideniz.adtfiles.core.BatchRename
import com.alideniz.adtfiles.core.DuplicateGroup
import com.alideniz.adtfiles.core.StorageReport
import com.alideniz.adtfiles.data.Clipboard
import com.alideniz.adtfiles.data.FileItem
import com.alideniz.adtfiles.data.FileKind
import com.alideniz.adtfiles.data.FileRepo
import com.alideniz.adtfiles.data.FolderInfo
import com.alideniz.adtfiles.data.Prefs
import com.alideniz.adtfiles.data.StorageVolumeInfo
import com.alideniz.adtfiles.data.TrashStore
import com.alideniz.adtfiles.ops.FileOps
import com.alideniz.adtfiles.ops.Launcher
import com.alideniz.adtfiles.ops.SplitJoin
import com.alideniz.adtfiles.ops.TaskKind
import com.alideniz.adtfiles.ops.TaskManager
import com.alideniz.adtfiles.ops.TaskState
import com.alideniz.adtfiles.ops.TaskStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Gezinme yığınındaki ekranlar. */
sealed interface Screen {
    data class Browser(val dir: String) : Screen
    /** [innerDir]: arşiv içindeki klasör ("" = kök, sonda "/" yok). */
    data class Archive(val path: String, val innerDir: String = "") : Screen
    data class Search(val root: String) : Screen
    data class Editor(val path: String) : Screen
    data class Image(val paths: List<String>, val index: Int) : Screen
    data object Settings : Screen
    data object Trash : Screen
    data object Recent : Screen
    /** Telefonun tamamındaki aynı tür dosyalar. */
    data class Category(val category: com.alideniz.adtfiles.data.Category) : Screen
    /** Depolama analizi. */
    data class Analysis(val root: String) : Screen
}

/** Yığın girdisi: [id] ekranın kimliği (geçiş animasyonu bunu anahtar alır). */
data class NavEntry(val id: Long, val screen: Screen)

/** Kökte çizilen diyaloglar. */
sealed interface AppDialog {
    data class Input(
        val title: String,
        val initial: String,
        val placeholder: String,
        val confirm: String,
        val password: Boolean = false,
        val message: String? = null,
        val onCancel: (() -> Unit)? = null,
        val onConfirm: (String) -> Unit,
    ) : AppDialog

    data class Confirm(
        val title: String,
        val message: String,
        val confirm: String,
        /** Soldaki ikinci seçenek (ör. "Kalıcı sil"). */
        val extra: String? = null,
        val onExtra: (() -> Unit)? = null,
        val onConfirm: () -> Unit,
    ) : AppDialog
    data class FolderPick(val title: String, val startDir: String, val onPick: (String) -> Unit) : AppDialog
    data class Compress(val sources: List<String>) : AppDialog
    data class Extract(val archivePath: String, val entries: List<String>?, val stripPrefix: String, val password: String?) : AppDialog
    data class Properties(val paths: List<String>) : AppDialog
    data class EntryProps(val info: ArchiveInfo, val entry: ArchiveEntry) : AppDialog
    data class ArchiveSummary(val info: ArchiveInfo) : AppDialog
    data object About : AppDialog
    data class BatchRename(val paths: List<String>) : AppDialog
    data class SplitFile(val path: String) : AppDialog
}

/** Kökte çizilen alt sayfalar (menüler). */
sealed interface AppSheet {
    /** Tek öğe menüsü. [archiveFirst]: arşive dokunulunca açılan ZArchiver tarzı menü. */
    data class Item(val item: FileItem, val archiveFirst: Boolean = false) : AppSheet
    data class Apk(val item: FileItem) : AppSheet
    data class SplitApk(val item: FileItem) : AppSheet
    data class OpenWith(val path: String) : AppSheet
    data object Sort : AppSheet
    data class BrowserMenu(val dir: String) : AppSheet
    data class Create(val dir: String) : AppSheet
    data class SelectionMore(val paths: List<String>) : AppSheet
    data class BatchExtract(val paths: List<String>) : AppSheet
}

private val SPLIT_APK_EXTS = setOf("apks", "xapk", "apkm")

/**
 * Uygulamanın tüm arayüz durumu: gezinme yığını, seçim, pano, diyalog/sheet,
 * yenileme sayacı. MainActivity bir kez oluşturur; onNewIntent de buraya yazar.
 */
@Stable
class AppState(val activity: ComponentActivity, startDir: String) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var nextId = 1L
    val stack = mutableStateListOf(NavEntry(0L, Screen.Browser(startDir)))
    /** Son gezinme ileri mi (push) geri mi (pop) — geçiş yönü için. */
    var navForward by mutableStateOf(true)
        private set

    val top: NavEntry get() = stack.last()

    /** Tarayıcıdaki seçili yollar. */
    var selection by mutableStateOf<Set<String>>(emptySet())
    private var lastToggled: String? = null

    var clipboard by mutableStateOf<Clipboard?>(null)
    var dialog by mutableStateOf<AppDialog?>(null)
    var sheet by mutableStateOf<AppSheet?>(null)
    var drawerOpen by mutableStateOf(false)
    var tasksVisible by mutableStateOf(false)

    /** Dosya değişince artar; listeler bunu anahtar alıp yeniden yüklenir. */
    var refreshTick by mutableIntStateOf(0)
        private set

    /** Altta kısa süre görünen "iş bitti" şeridi. */
    var finishedNote by mutableStateOf<TaskState?>(null)

    var volumes by mutableStateOf<List<StorageVolumeInfo>>(emptyList())

    /** Tarayıcıda o an listelenen öğeler (tümünü seç / görsel kardeşleri için). */
    var currentItems by mutableStateOf<List<FileItem>>(emptyList())

    /** Son depolama analizi: klasöre girip dönünce yeniden taranmasın. */
    var analysis by mutableStateOf<Pair<String, StorageReport<FileKind>>?>(null)

    /** Son "aynı dosyalar" taraması. */
    var duplicates by mutableStateOf<Pair<String, List<DuplicateGroup>>?>(null)

    /** Arşivin içinden açılmış dosya: değişirse arşive geri kaydetmek önerilir. */
    class ArchiveEdit(val archive: String, val entry: String, val file: File, val password: String?) {
        private val size = file.length()
        private val time = file.lastModified()
        val changed: Boolean get() = file.isFile && (file.length() != size || file.lastModified() != time)
    }
    var archiveEdit: ArchiveEdit? = null

    /** Klasör başına kaydırma konumu: (ilk görünen indeks, kayma). */
    val scrollMemory = HashMap<String, Pair<Int, Int>>()

    private var lastBackAt = 0L

    // ================================================================ gezinme

    /** En üstteki tarayıcının klasörü. */
    val browserDir: String
        get() = (stack.lastOrNull { it.screen is Screen.Browser }?.screen as? Screen.Browser)?.dir ?: Prefs.homeDir.value

    fun push(screen: Screen) {
        navForward = true
        stack.add(NavEntry(nextId++, screen))
    }

    fun pop() {
        if (stack.size > 1) {
            if (stack.last().screen is Screen.Category) selection = emptySet()
            navForward = false
            stack.removeAt(stack.lastIndex)
        }
    }

    private fun replaceTop(screen: Screen) {
        stack[stack.lastIndex] = stack.last().copy(screen = screen)
    }

    /** Son klasör değişimi: 1 içeri, -1 yukarı, 0 ilk açılış (geçiş yönü için). */
    var lastDirMove = 0
        private set

    /** Tarayıcıda [path] klasörüne git (üstteki diğer ekranları kapatır). */
    fun goToDir(path: String) {
        drawerOpen = false
        if (stack.last().screen !is Screen.Browser) navForward = false
        while (stack.size > 1 && stack.last().screen !is Screen.Browser) stack.removeAt(stack.lastIndex)
        setBrowserDir(path)
    }

    private fun setBrowserDir(path: String) {
        val t = stack.last().screen
        if (t is Screen.Browser && t.dir == path) return
        selection = emptySet()
        lastDirMove = if (t is Screen.Browser && t.dir.startsWith(path.trimEnd('/') + "/")) -1 else 1
        replaceTop(Screen.Browser(path))
        Prefs.pushRecent(path)
        Prefs.setLastDir(path)
    }

    /** Üst klasör listelenebiliyorsa onu döndürür. */
    fun upTarget(dir: String): String? {
        val parent = FileRepo.parentOf(dir) ?: return null
        // Yalnızca izin sorulur; içeriği listelemek kalabalık klasörde geri tuşunu takıyordu.
        return if (File(parent).canRead()) parent else null
    }

    fun setArchiveDir(innerDir: String) {
        val t = stack.last().screen
        if (t is Screen.Archive) replaceTop(t.copy(innerDir = innerDir))
    }

    fun openArchive(path: String) {
        drawerOpen = false
        if (com.alideniz.adtfiles.data.Saf.isRestricted(path)) {
            viaCache(path) { push(Screen.Archive(it, "")) }
            return
        }
        push(Screen.Archive(path, ""))
    }

    /** Android/data|obb içindeki dosyayı önbelleğe alıp [then] ile aç. */
    private fun viaCache(path: String, then: (String) -> Unit) {
        scope.launch {
            val p = runCatching { com.alideniz.adtfiles.data.Saf.materialize(path) }.getOrNull()
            if (p == null) toast("Dosya okunamadı") else then(p)
        }
    }

    /** Sistem klasör seçicisini açar ("BU KLASÖRÜ KULLAN"). MainActivity bağlar. */
    var safRequest: ((String) -> Unit)? = null

    fun requestSafAccess(grantPath: String) { safRequest?.invoke(grantPath) }

    fun openSettings() {
        drawerOpen = false
        push(Screen.Settings)
    }

    fun openSearch(root: String) = push(Screen.Search(root))

    /** Çekmeceden açılan ekranlar: üst üste yığılmasın diye aynı tür ekran bir kez durur. */
    fun openTool(screen: Screen) {
        drawerOpen = false
        if (stack.last().screen == screen) return
        selection = emptySet()
        push(screen)
    }

    // ================================================================ süreç ölümü

    /** Uygulama arka planda öldürülürse kaldığı yerden açılsın diye gezinme durumu. */
    fun saveNav(): String = NavCodec.encode(stack.map { it.screen }, selection, clipboard)

    fun restoreNav(saved: String) {
        val n = NavCodec.decode(saved) ?: return
        val screens = n.screens.filter { sc ->
            when (sc) {
                is Screen.Archive -> File(sc.path).exists()
                is Screen.Editor -> File(sc.path).exists()
                is Screen.Image -> File(sc.paths.getOrElse(sc.index) { "" }).exists()
                else -> true
            }
        }
        if (screens.firstOrNull() !is Screen.Browser) return
        stack.clear()
        screens.forEach { stack.add(NavEntry(nextId++, it)) }
        selection = if (stack.last().screen is Screen.Browser) n.selection else emptySet()
        clipboard = n.clipboard
    }

    /** Geri tuşu: çekmece → seçim → üst klasör / arşiv içi üst klasör → yığın → çift basışla çıkış. */
    fun onBack() {
        if (drawerOpen) { drawerOpen = false; return }
        if (sheet != null) { sheet = null; return }
        when (val t = stack.last().screen) {
            is Screen.Browser -> {
                if (selection.isNotEmpty()) { selection = emptySet(); return }
                val up = upTarget(t.dir)
                if (up != null) { setBrowserDir(up); return }
            }
            is Screen.Category -> if (selection.isNotEmpty()) { selection = emptySet(); return }
            is Screen.Archive -> if (t.innerDir.isNotEmpty()) {
                replaceTop(t.copy(innerDir = t.innerDir.substringBeforeLast('/', "")))
                return
            }
            else -> {}
        }
        if (stack.size > 1) { pop(); return }
        val now = SystemClock.uptimeMillis()
        if (now - lastBackAt < 2000) activity.finish()
        else {
            lastBackAt = now
            toast("Çıkmak için tekrar bas")
        }
    }

    // ================================================================ seçim

    fun toggleSelect(path: String) {
        selection = if (path in selection) selection - path else selection + path
        lastToggled = path
    }

    /** Seçim modunda uzun basma: son seçilenden buna kadar aralığı seç. */
    fun selectRange(items: List<FileItem>, path: String) {
        val from = items.indexOfFirst { it.path == lastToggled }
        val to = items.indexOfFirst { it.path == path }
        if (from < 0 || to < 0) { toggleSelect(path); return }
        val range = if (from <= to) from..to else to..from
        selection = selection + range.map { items[it].path }
        lastToggled = path
    }

    fun selectAll() { selection = currentItems.map { it.path }.toSet() }

    fun invertSelection() { selection = currentItems.map { it.path }.filterNot { it in selection }.toSet() }

    fun clearSelection() { selection = emptySet() }

    // ================================================================ açma

    /** Dosyaya dokunma davranışı (ZArchiver UX'i). */
    fun openItem(item: FileItem, siblings: List<FileItem>? = null) {
        if (item.isDir) { goToDir(item.path); return }
        if (com.alideniz.adtfiles.data.Saf.isRestricted(item.path) &&
            item.kind in setOf(FileKind.IMAGE, FileKind.TEXT, FileKind.CODE, FileKind.ARCHIVE, FileKind.APK)
        ) {
            viaCache(item.path) { openExtracted(it) }
            return
        }
        val ext = item.ext.lowercase()
        when {
            ext in SPLIT_APK_EXTS -> sheet = AppSheet.SplitApk(item)
            ext == "apk" || item.kind == FileKind.APK -> sheet = AppSheet.Apk(item)
            item.kind == FileKind.ARCHIVE ->
                if (Prefs.archiveTapAction.value == "open") openArchive(item.path) else sheet = AppSheet.Item(item, archiveFirst = true)
            item.kind == FileKind.IMAGE -> {
                val images = (siblings ?: currentItems).filter { it.kind == FileKind.IMAGE }.map { it.path }
                val list = if (item.path in images) images else listOf(item.path)
                push(Screen.Image(list, list.indexOf(item.path).coerceAtLeast(0)))
            }
            item.kind == FileKind.TEXT || item.kind == FileKind.CODE -> push(Screen.Editor(item.path))
            else -> Launcher.open(activity, item.path)
        }
    }

    /** Menüdeki "Aç": arşivse doğrudan içine gir, değilse normal açma. */
    fun openDirect(item: FileItem) {
        val ext = item.ext.lowercase()
        if (!item.isDir && (item.kind == FileKind.ARCHIVE || ext in SPLIT_APK_EXTS)) openArchive(item.path)
        else openItem(item)
    }

    /** Arşivden önbelleğe çıkarılmış dosyayı türüne göre aç. */
    fun openExtracted(path: String) {
        val item = FileRepo.toItem(File(path))
        val ext = item.ext.lowercase()
        if (item.kind == FileKind.ARCHIVE && ext !in SPLIT_APK_EXTS && ArchiveEngine.isArchive(path)) openArchive(path)
        else openItem(item, listOf(item))
    }

    /** Bitmiş işin sonuç yolunu aç: klasörse gir, dosyaysa bulunduğu klasöre git. */
    fun openResultPath(path: String) {
        tasksVisible = false
        val f = File(path)
        if (f.isDirectory) goToDir(f.absolutePath) else f.parent?.let { goToDir(it) }
    }

    // ================================================================ işler

    fun refresh() { refreshTick++ }

    fun toast(msg: String) {
        Toast.makeText(activity, msg, Toast.LENGTH_SHORT).show()
    }

    fun onTaskFinished(t: TaskState) {
        FolderInfo.invalidateSizes()
        refreshTick++
        finishedNote = t
        if (t.kind == TaskKind.EXTRACT && t.status == TaskStatus.DONE && Prefs.openAfterExtract.value) {
            t.resultPath?.let { openResultPath(it) }
        }
    }

    fun charsetPref(): String? = Prefs.archiveCharset.value.takeIf { it.isNotBlank() && it != "auto" }

    private fun nameOf(path: String) = File(path).name.ifEmpty { path }

    /** "“a.zip”" ya da "3 öğe". */
    fun countLabel(paths: List<String>): String =
        if (paths.size == 1) "“${nameOf(paths[0])}”" else "${paths.size} öğe"

    fun copyToClipboard(paths: List<String>, cut: Boolean) {
        if (paths.isEmpty()) return
        clipboard = Clipboard(paths, cut)
        selection = emptySet()
        toast(if (cut) "${paths.size} öğe kesildi" else "${paths.size} öğe kopyalandı")
    }

    fun paste(destDir: String) {
        val clip = clipboard ?: return
        clipboard = null
        startCopy(clip.paths, destDir, clip.cut)
    }

    fun startCopy(paths: List<String>, destDir: String, move: Boolean) {
        if (paths.isEmpty()) return
        val title = countLabel(paths) + if (move) " taşınıyor" else " kopyalanıyor"
        TaskManager.start(if (move) TaskKind.MOVE else TaskKind.COPY, title) {
            FileOps.copy(paths, destDir, move, this)
            destDir
        }
    }

    fun copyTo(paths: List<String>, move: Boolean) {
        if (paths.isEmpty()) return
        selection = emptySet()
        dialog = AppDialog.FolderPick(if (move) "Taşı…" else "Kopyala…", browserDir) { dest -> startCopy(paths, dest, move) }
    }

    /** Siler: çöp kutusu açıksa oraya taşır, değilse (ya da konumun çöpü yoksa) kalıcı siler. */
    fun delete(paths: List<String>) {
        if (paths.isEmpty()) return
        scope.launch {
            val toTrash = withContext(Dispatchers.IO) { TrashStore.covers(paths) }
            if (!toTrash) {
                if (Prefs.confirmDelete.value || Prefs.useTrash.value) deleteForever(paths) else startDelete(paths)
                return@launch
            }
            if (!Prefs.confirmDelete.value) {
                startTrash(paths)
                return@launch
            }
            val days = Prefs.trashDays.value
            dialog = AppDialog.Confirm(
                "Silinsin mi?",
                countLabel(paths) + " çöp kutusuna taşınacak." +
                    if (days > 0) " $days gün içinde geri alabilirsin." else " İstediğin zaman geri alabilirsin.",
                "Sil",
                extra = "Kalıcı sil",
                onExtra = { deleteForever(paths) },
            ) { startTrash(paths) }
        }
    }

    private fun startTrash(paths: List<String>) {
        selection = emptySet()
        TaskManager.start(TaskKind.TRASH, countLabel(paths) + " siliniyor") {
            FileOps.trash(paths, this)
            null
        }
    }

    private fun startDelete(paths: List<String>) {
        selection = emptySet()
        TaskManager.start(TaskKind.DELETE, countLabel(paths) + " siliniyor") {
            FileOps.delete(paths, this)
            null
        }
    }

    /** Çöpe uğramadan siler; geri dönüşü yoktur, her zaman sorar. */
    fun deleteForever(paths: List<String>) {
        if (paths.isEmpty()) return
        dialog = AppDialog.Confirm(
            "Kalıcı silinsin mi?",
            countLabel(paths) + " kalıcı olarak silinecek. Bu işlem geri alınamaz.",
            "Kalıcı sil",
        ) { startDelete(paths) }
    }

    /** Çöpe taşınanları eski yerlerine koyar ("Geri al" ve çöp ekranı). */
    fun restore(keys: List<String>) {
        if (keys.isEmpty()) return
        TaskManager.start(TaskKind.RESTORE, "${keys.size} öğe geri yükleniyor") {
            val where = FileOps.restore(keys, this)
            if (keys.size > 1) note("${keys.size} öğe geri yüklendi")
            where
        }
    }

    fun removeFromTrash(keys: List<String>, all: Boolean = false) {
        if (keys.isEmpty()) return
        dialog = AppDialog.Confirm(
            if (all) "Çöp kutusu boşaltılsın mı?" else "Kalıcı silinsin mi?",
            "${keys.size} öğe kalıcı olarak silinecek. Bu işlem geri alınamaz.",
            if (all) "Boşalt" else "Kalıcı sil",
        ) {
            TaskManager.start(TaskKind.DELETE, if (all) "Çöp kutusu boşaltılıyor" else "${keys.size} öğe siliniyor") {
                FileOps.emptyTrash(keys, this)
                null
            }
        }
    }

    fun rename(path: String) {
        val name = nameOf(path)
        dialog = AppDialog.Input("Yeniden adlandır", name, "Yeni ad", "Kaydet") { newName ->
            if (newName != name) {
                scope.launch {
                    val r = withContext(Dispatchers.IO) { FileOps.rename(path, newName) }
                    r.onSuccess { selection = emptySet(); refresh() }
                        .onFailure { toast(it.message ?: "Yeniden adlandırılamadı") }
                }
            }
        }
    }

    fun batchRename(paths: List<String>) {
        // Ekrandaki sırayla numaralansın
        val order = currentItems.withIndex().associate { it.value.path to it.index }
        dialog = AppDialog.BatchRename(paths.sortedBy { order[it] ?: Int.MAX_VALUE })
    }

    fun startBatchRename(pairs: List<Pair<File, String>>) {
        selection = emptySet()
        scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { BatchRename.apply(pairs) } }
            r.onSuccess { toast("$it ad değişti") }.onFailure { toast(it.message ?: "Adlar değiştirilemedi") }
            refresh()
        }
    }

    fun startSplit(path: String, partSize: Long) {
        TaskManager.start(TaskKind.OTHER, "“${nameOf(path)}” bölünüyor") {
            val first = SplitJoin.split(File(path), partSize, this)
            note("Parçalar hazır")
            first.path
        }
    }

    fun startJoin(path: String) {
        TaskManager.start(TaskKind.OTHER, "Parçalar birleştiriliyor") {
            val out = SplitJoin.join(File(path), this)
            note(out.name)
            out.path
        }
    }

    /** Klasörü telefonun ana ekranına koyar; onay penceresini ana ekran uygulaması gösterir. */
    fun pinToHome(path: String) {
        if (!Launcher.pinFolder(activity, path)) toast("Bu ana ekran kısayol eklemeyi desteklemiyor")
    }

    /** Arşivden açılan dosya düzenlendiyse geri kaydetmeyi önerir. */
    fun checkArchiveEdit(archive: String) {
        val e = archiveEdit?.takeIf { it.archive == archive && it.changed } ?: return
        archiveEdit = null
        val name = nameOf(e.entry)
        dialog = AppDialog.Confirm(
            "Arşive kaydedilsin mi?",
            "“$name” dosyasını değiştirdin. Kaydedersen arşivdeki eskisinin yerine geçer; vazgeçersen değişiklik kaybolur.",
            "Kaydet",
        ) {
            TaskManager.start(TaskKind.ARCHIVE_EDIT, "“$name” arşive kaydediliyor") {
                ArchiveEngine.replaceEntry(e.archive, e.entry, e.file, e.password, this)
                e.archive
            }
        }
    }

    fun newFolder(dir: String) {
        dialog = AppDialog.Input("Yeni klasör", "", "Klasör adı", "Oluştur") { name ->
            scope.launch {
                val r = withContext(Dispatchers.IO) { FileOps.mkdir(dir, name) }
                r.onSuccess { refresh() }.onFailure { toast(it.message ?: "Klasör oluşturulamadı") }
            }
        }
    }

    fun newFile(dir: String) {
        dialog = AppDialog.Input("Yeni dosya", "", "dosya.txt", "Oluştur") { name ->
            scope.launch {
                val r = withContext(Dispatchers.IO) { FileOps.createFile(dir, name) }
                r.onSuccess { refresh() }.onFailure { toast(it.message ?: "Dosya oluşturulamadı") }
            }
        }
    }

    fun compress(paths: List<String>) {
        if (paths.isEmpty()) return
        selection = emptySet()
        dialog = AppDialog.Compress(paths)
    }

    fun startCompress(sources: List<String>, outPath: String, opts: CompressOptions) {
        TaskManager.start(TaskKind.COMPRESS, "“${nameOf(outPath)}” oluşturuluyor") {
            ArchiveEngine.create(sources, outPath, opts, this)
        }
    }

    fun extractDialog(archivePath: String, password: String? = null) {
        dialog = AppDialog.Extract(archivePath, null, "", password)
    }

    fun startExtract(archivePath: String, opts: ExtractOptions) {
        val full = opts.copy(charset = opts.charset ?: charsetPref())
        TaskManager.start(TaskKind.EXTRACT, "“${nameOf(archivePath)}” çıkarılıyor") {
            val n = ArchiveEngine.extract(archivePath, full, this)
            note("$n dosya çıkarıldı")
            full.destDir
        }
    }

    /** Arşivin bulunduğu klasöre çıkar. */
    fun extractHere(archivePath: String, password: String? = null) {
        val parent = File(archivePath).parent ?: return
        startExtract(archivePath, ExtractOptions(destDir = parent, password = password))
    }

    /** "./ad/" klasörüne çıkar. */
    fun extractToNamed(archivePath: String, password: String? = null) {
        startExtract(archivePath, ExtractOptions(destDir = namedDest(archivePath), password = password))
    }

    fun namedDest(archivePath: String): String {
        val f = File(archivePath)
        return File(f.parentFile ?: File("/"), ArchiveEngine.baseName(f.name).ifEmpty { f.name + "_" }).absolutePath
    }

    /** Birden çok arşivi tek işte çıkar. [destFor] her arşiv için hedef klasörü verir. */
    fun startBatchExtract(paths: List<String>, destFor: (String) -> String) {
        if (paths.isEmpty()) return
        selection = emptySet()
        val charset = charsetPref()
        val title = if (paths.size == 1) "“${nameOf(paths[0])}” çıkarılıyor" else "${paths.size} arşiv çıkarılıyor"
        TaskManager.start(TaskKind.EXTRACT, title) {
            var total = 0
            var last: String? = null
            for (p in paths) {
                ensureActive()
                val dest = destFor(p)
                total += ArchiveEngine.extract(p, ExtractOptions(destDir = dest, charset = charset), this)
                last = dest
            }
            note("$total dosya çıkarıldı")
            if (paths.size == 1) last else File(paths[0]).parent
        }
    }

    fun testArchive(archivePath: String, password: String? = null) {
        TaskManager.start(TaskKind.TEST, "“${nameOf(archivePath)}” test ediliyor") {
            val r = ArchiveEngine.test(archivePath, password, this)
            if (!r.ok) {
                throw java.io.IOException(
                    "${r.errors.size} hata: " + r.errors.take(3).joinToString("; ") +
                        if (r.errors.size > 3) "…" else ""
                )
            }
            note("${r.checked} dosya sağlam")
            null
        }
    }

    fun installSplit(path: String) {
        val ctx = activity
        TaskManager.start(TaskKind.INSTALL, "“${nameOf(path)}” kuruluyor") {
            Launcher.installSplitApks(ctx, path, this)
            null
        }
    }

    fun share(paths: List<String>) {
        val files = paths.filter { File(it).isFile }
        if (files.isEmpty()) { toast("Klasörler paylaşılamaz; önce sıkıştır"); return }
        Launcher.share(activity, files)
    }

    fun copyPath(path: String) {
        Launcher.copyPathToClipboard(activity, path)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) toast("Yol kopyalandı")
    }

    fun toggleBookmark(path: String) {
        val was = Prefs.isBookmarked(path)
        Prefs.toggleBookmark(path)
        toast(if (was) "Yer iminden kaldırıldı" else "Yer imlerine eklendi")
    }

    fun bookmarkAll(paths: List<String>) {
        paths.forEach { if (!Prefs.isBookmarked(it)) Prefs.toggleBookmark(it) }
        selection = emptySet()
        toast("Yer imlerine eklendi")
    }

    fun properties(paths: List<String>) {
        if (paths.isEmpty()) return
        dialog = AppDialog.Properties(paths)
    }

    /** Kırıntı yolu: (etiket, tam yol) listesi; birim kökü birimin adıyla gösterilir. */
    fun crumbsFor(dir: String): List<Pair<String, String>> {
        val vol = volumes
            .filter { dir == it.path || dir.startsWith(it.path.trimEnd('/') + "/") }
            .maxByOrNull { it.path.length }
        val rootPath: String
        val rootLabel: String
        when {
            vol != null -> { rootPath = vol.path.trimEnd('/'); rootLabel = vol.label }
            dir == Prefs.defaultHome() || dir.startsWith(Prefs.defaultHome() + "/") -> {
                rootPath = Prefs.defaultHome(); rootLabel = "Dahili bellek"
            }
            else -> { rootPath = ""; rootLabel = "/" }
        }
        val out = ArrayList<Pair<String, String>>()
        out += rootLabel to rootPath.ifEmpty { "/" }
        var acc = rootPath
        dir.removePrefix(rootPath).split('/').filter { it.isNotEmpty() }.forEach { part ->
            acc = "$acc/$part"
            out += part to acc
        }
        return out
    }

    fun dispose() { scope.cancel() }
}

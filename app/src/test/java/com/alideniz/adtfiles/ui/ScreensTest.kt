package com.alideniz.adtfiles.ui

import androidx.compose.ui.unit.dp
import com.alideniz.adtfiles.data.Category
import com.alideniz.adtfiles.ui.screens.CategoryContent

import android.os.Environment
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import com.alideniz.adtfiles.archive.ArchiveEngine
import com.alideniz.adtfiles.archive.ArchiveType
import com.alideniz.adtfiles.archive.CompressOptions
import com.alideniz.adtfiles.FakeCtx
import com.alideniz.adtfiles.core.StorageScan
import com.alideniz.adtfiles.core.TrashBin
import com.alideniz.adtfiles.data.FileRepo
import com.alideniz.adtfiles.data.Prefs
import com.alideniz.adtfiles.data.StorageVolumeInfo
import com.alideniz.adtfiles.data.TrashStore
import com.alideniz.adtfiles.ops.TaskKind
import com.alideniz.adtfiles.ops.TaskState
import com.alideniz.adtfiles.ops.TaskStatus
import com.alideniz.adtfiles.putRandom
import com.alideniz.adtfiles.ui.screens.AccessPermissionScreen
import com.alideniz.adtfiles.ui.screens.AnalysisContent
import com.alideniz.adtfiles.ui.screens.RecentContent
import com.alideniz.adtfiles.ui.screens.SettingsScreen
import com.alideniz.adtfiles.ui.dialogs.BatchRenameDialog
import com.alideniz.adtfiles.ui.dialogs.SplitFileDialog
import com.alideniz.adtfiles.ops.ConflictDetail
import com.alideniz.adtfiles.ops.TaskManager
import com.alideniz.adtfiles.ui.screens.TrashContent
import com.alideniz.adtfiles.ui.screens.TwinsContent
import com.alideniz.adtfiles.ui.theme.AdtGreen
import com.alideniz.adtfiles.ui.theme.AdtTheme
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureScreenRoboImage
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Ekranları gerçekten çizer: çökme olmadığını denetler ve PNG'lerini build/shots altına bırakır
 * (CI bunları "ci-shots" dalına koyar).
 */
@OptIn(ExperimentalRoborazziApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScreensTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private data class Look(val dark: Boolean, val fontScale: Float)

    private val light = Look(false, 1f)
    private val dark = Look(true, 1f)
    private val big = Look(false, 1.7f)

    private lateinit var root: File
    private lateinit var state: AppState
    private var content by mutableStateOf<(@Composable () -> Unit)?>(null)
    private var look by mutableStateOf(light)

    @Before fun setUp() {
        root = Environment.getExternalStorageDirectory()
        val day = 24L * 3600 * 1000
        fun f(rel: String, size: Int, ago: Long) = root.putRandom(rel, size).setLastModified(NOW - ago * day)
        f("Download/Fizik notları (10).pdf", 2_400_000, 0)
        f("Download/Fizik notları (2).pdf", 1_100_000, 1)
        f("Download/yedek-2026-12.7z", 5_300_000, 2)
        f("Download/ADT-Music-build-41.apk", 8_600_000, 3)
        f("Download/çok uzun adı olan bir ders videosu kaydı final sürüm düzeltilmiş.mp4", 9_000_000, 4)
        f("Download/liste.txt", 420, 5)
        f("Download/tablo.xlsx", 33_000, 9)
        f("Download/veri.bin", 77_000, 40)
        f("Download/Alt klasör/a.txt", 10, 1)
        f("Download/Alt klasör/b.txt", 10, 1)
        f("DCIM/Camera/IMG_1.jpg", 3_000_000, 1)
        f("Music/parça.mp3", 4_000_000, 60)
        File(root, "Boş").mkdirs()
        TrashStore.rootOverride = root
        state = AppState(rule.activity, File(root, "Download").path)
        rule.setContent {
            val l = look
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, l.fontScale)) {
                AdtTheme(themeMode = if (l.dark) "dark" else "light", accent = AdtGreen, corner = 12.dp) {
                    Box(Modifier.fillMaxSize().background(AdtTheme.colors.paper)) { key(content, l) { content?.invoke() } }
                }
            }
        }
    }

    private fun waitFor(what: () -> Boolean) = rule.waitUntil(20_000) { rule.waitForIdle(); what() }

    private fun shot(name: String, vararg looks: Look = arrayOf(light, dark, big), ready: () -> Boolean = { true }, body: @Composable () -> Unit) {
        for (l in looks) {
            rule.runOnUiThread { look = l; content = body }
            waitFor(ready)
            Thread.sleep(250) // sayımlar ve küçük resimler arka planda gelir
            rule.waitForIdle()
            captureScreenRoboImage("build/shots/$name-${if (l.dark) "koyu" else if (l.fontScale > 1f) "buyukyazi" else "acik"}.png")
        }
    }

    private fun listed() = state.currentItems.isNotEmpty()

    @Test fun gezgin() {
        shot("01-gezgin-liste", ready = ::listed) { AppRoot(state) }
        rule.runOnUiThread { state.selection = state.currentItems.take(3).map { it.path }.toSet() }
        shot("03-gezgin-secim", light, big, ready = ::listed) { AppRoot(state) }
        rule.runOnUiThread { state.copyToClipboard(state.selection.toList(), cut = true) }
        shot("04-gezgin-yapistir", light, dark, big, ready = ::listed) { AppRoot(state) }
        rule.runOnUiThread { state.clipboard = null; Prefs.setViewMode("grid") }
        shot("02-gezgin-izgara", ready = ::listed) { AppRoot(state) }
        rule.runOnUiThread { Prefs.setViewMode("list"); Prefs.setShowFolderSize(true); state.drawerOpen = true }
        shot("05-cekmece", ready = ::listed) { AppRoot(state) }
        rule.runOnUiThread { state.drawerOpen = false; state.sheet = AppSheet.Sort }
        shot("06-sirala", light, big, ready = ::listed) { AppRoot(state) }
        rule.runOnUiThread { state.sheet = AppSheet.Item(state.currentItems.first { it.name.endsWith(".7z") }, archiveFirst = true) }
        shot("07-arsiv-menusu", light, dark, ready = ::listed) { AppRoot(state) }
        rule.runOnUiThread {
            state.sheet = null
            state.finishedNote = TaskState(1, TaskKind.TRASH, "", TaskStatus.DONE, trashKeys = listOf("a", "b", "c"))
        }
        shot("08-geri-al", light, dark, big, ready = ::listed) { AppRoot(state) }
        rule.runOnUiThread { state.finishedNote = null; state.goToDir(File(root, "Boş").path) }
        shot("09-bos-klasor", light, dark) { AppRoot(state) }
    }

    @Test fun pencereler() {
        val paths = listOf(File(root, "Download/liste.txt").path, File(root, "Download/tablo.xlsx").path)
        rule.runOnUiThread { state.compress(paths) }
        shot("10-sikistir", ready = ::listed) { AppRoot(state) }
        rule.runOnUiThread { state.extractDialog(File(root, "Download/yedek-2026-12.7z").path) }
        shot("11-cikar", light, big, ready = ::listed) { AppRoot(state) }
        rule.runOnUiThread { state.dialog = null; state.delete(paths) }
        waitFor { state.dialog is AppDialog.Confirm }
        shot("12-sil-onayi", ready = ::listed) { AppRoot(state) }
        rule.runOnUiThread { state.dialog = AppDialog.FolderPick("Taşı…", root.path) {} }
        shot("13-klasor-sec", light, dark, ready = ::listed) { AppRoot(state) }
        rule.runOnUiThread { state.properties(listOf(File(root, "Download/liste.txt").path)) }
        shot("14-ozellikler", light, big, ready = ::listed) { AppRoot(state) }
        val photos = (1..9).map { File(root, "Download/Alt klasör/IMG_2026120$it.jpg").apply { writeText("x") } }
        rule.runOnUiThread { state.dialog = null }
        shot("15-toplu-ad") { Box(Modifier.fillMaxSize()) { BatchRenameDialog(photos.map { it.path }, {}) {} } }
        shot("16-bol", light, dark) { Box(Modifier.fillMaxSize()) { SplitFileDialog(File(root, "Download/yedek-2026-12.7z"), {}) {} } }
        val id = TaskManager.start(TaskKind.COPY, "Kopyalanıyor") {
            askConflict("Fizik notları (2).pdf", false, ConflictDetail(1_100_000, NOW - 86_400_000L * 9, 1_340_000, NOW)); null
        }
        waitFor { TaskManager.tasks.value.any { it.id == id && it.question != null } }
        shot("17-ayni-ad", ready = ::listed) { AppRoot(state) }
        TaskManager.cancel(id)
        rule.runOnUiThread { state.dialog = null }
    }

    @Test fun arsiv() {
        val zip = runBlocking {
            ArchiveEngine.create(listOf(File(root, "Download").path), File(root, "ders.tar.gz").path, CompressOptions(ArchiveType.TAR_GZ), FakeCtx())
        }
        rule.runOnUiThread { state.openArchive(zip); state.setArchiveDir("Download") }
        shot("20-arsiv", ready = ::settled) { AppRoot(state) }
    }

    /** Arşiv ve düzenleyici kendi durumunu tutar; kısa bir süre tanı. */
    private var spins = 0
    private fun settled(): Boolean { Thread.sleep(150); return ++spins % 6 == 0 }

    @Test fun metinDuzenleyici() {
        val f = File(root, "Download/liste.txt").also { it.writeText((1..60).joinToString("\n") { n -> "Satır $n: şu an yazılan metin" }) }
        rule.runOnUiThread { state.push(Screen.Editor(f.path)) }
        shot("21-metin", light, dark, ready = ::settled) { AppRoot(state) }
    }

    @Test fun araclar() {
        val bin = TrashBin(root)
        val real = System.currentTimeMillis()
        bin.put(root.putRandom("Download/eski sunum.pptx", 7_000_000), 7_000_000, real - 2 * TrashStore.DAY)
        bin.put(root.putRandom("DCIM/Camera/bulanık.jpg", 2_000_000), 2_000_000, real - 29 * TrashStore.DAY)
        bin.put(root.putRandom("Tatil 2024/a.jpg", 1_000_000).parentFile!!, 1_000_000, real)
        val trash = bin.list()
        shot("30-cop") { TrashContent(state, trash) }
        shot("31-cop-bos", light) { TrashContent(state, emptyList()) }

        val report = StorageScan.scan(root, { FileRepo.kindOf(it, false) })
        val vol = StorageVolumeInfo(root.path, "Dahili bellek", 128_000_000_000, 21_500_000_000, isPrimary = true, isRemovable = false)
        shot("32-analiz") { AnalysisContent(state, root.path, report, 0 to 0L, vol) {} }
        shot("33-analiz-tariyor", light) { AnalysisContent(state, root.path, null, 18_234 to 42_000_000_000, vol) {} }

        File(root, "Download/Fizik notları (2).pdf").copyTo(File(root, "Music/Fizik notları (2) kopya.pdf"))
        File(root, "Download/tablo.xlsx").copyTo(File(root, "Download/Alt klasör/tablo.xlsx"))
        waitForTwins()
        shot("37-ayni-dosyalar") { TwinsContent(state, root.path, state.duplicates!!.second.first().files.drop(1).map { it.path }.toSet(), emptySet(), 32.dp) {} }

        val recent = root.walkTopDown().filter { it.isFile && !it.path.contains("/.") }.map { FileRepo.toItem(it) }.sortedByDescending { it.modified }.toList()
        shot("34-son-dosyalar") { RecentContent(state, recent, false) }
        shot("35-belgeler") { CategoryContent(state, Category.DOC, recent.filter { it.kind in Category.DOC.kinds }, false) }
        shot("36-gorseller", light, dark) { CategoryContent(state, Category.IMAGE, recent.filter { it.kind in Category.IMAGE.kinds }, false) }
    }

    private fun waitForTwins() {
        state.duplicates = root.path to com.alideniz.adtfiles.core.Duplicates.find(root)
        assertEquals("iki çift aynı dosya", 2, state.duplicates!!.second.size)
    }

    @Test fun ayarlarVeIzin() {
        com.alideniz.adtfiles.data.PasswordBook.saved.value = listOf("tatil2026", "okul")
        shot("40-ayarlar") { SettingsScreen {} }
        shot("42-ayarlar-gorunum") { SettingsScreen("LOOK") {} }
        shot("43-ayarlar-dosyalar", light, dark) { SettingsScreen("FILES") {} }
        shot("44-ayarlar-arsiv", light, dark) { SettingsScreen("ARCHIVES") {} }
        shot("45-hakkinda", light, dark) { SettingsScreen("ABOUT") {} }
        shot("41-izin", light, dark, big) { AccessPermissionScreen {} }
    }

    @Test fun gezinmeSurecOlumundenSonraGeriGelir() {
        rule.runOnUiThread {
            state.goToDir(root.path)
            state.push(Screen.Archive(File(root, "Download/yedek-2026-12.7z").path, "a/b"))
            state.push(Screen.Image(List(5000) { File(root, "Download/liste.txt").path + if (it == 3000) "" else it }, 3000))
            state.clipboard = com.alideniz.adtfiles.data.Clipboard(listOf("/x"), true)
            val saved = state.saveNav()
            assertTrue("kayıtlı durum Bundle'a sığmalı", saved.length < 200_000)
            val again = AppState(rule.activity, "/")
            again.restoreNav(saved)
            assertEquals(state.stack.take(2).map { it.screen }, again.stack.take(2).map { it.screen })
            val img = again.stack.last().screen as Screen.Image
            assertEquals(File(root, "Download/liste.txt").path, img.paths[img.index])
            assertEquals(state.clipboard, again.clipboard)
            again.restoreNav("bozuk")
            assertEquals(3, again.stack.size)
        }
    }

    private companion object { val NOW = System.currentTimeMillis() }
}

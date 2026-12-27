package com.alideniz.adtfiles.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.alideniz.adtfiles.BuildConfig
import com.alideniz.adtfiles.archive.ArchiveEngine
import com.alideniz.adtfiles.archive.ArchiveType
import com.alideniz.adtfiles.data.FileRepo
import com.alideniz.adtfiles.data.Prefs
import com.alideniz.adtfiles.ui.components.CardChoice
import com.alideniz.adtfiles.ui.components.CardLine
import com.alideniz.adtfiles.ui.components.CardRow
import com.alideniz.adtfiles.ui.components.CardSwitch
import com.alideniz.adtfiles.ui.components.GroupCard
import com.alideniz.adtfiles.ui.components.GroupLabel
import com.alideniz.adtfiles.ui.components.IconBtn
import com.alideniz.adtfiles.ui.components.Line
import com.alideniz.adtfiles.ui.components.Txt
import com.alideniz.adtfiles.ui.components.press
import com.alideniz.adtfiles.ui.dialogs.FolderPickerDialog
import com.alideniz.adtfiles.ui.icons.AdtIcon
import com.alideniz.adtfiles.ui.icons.AdtIcons
import com.alideniz.adtfiles.ui.theme.AdtTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private val stAccents: List<Pair<Int, String>> = listOf(
    0xFF18B36B.toInt() to "Yeşil",
    0xFFFF5A1F.toInt() to "Turuncu",
    0xFF2F6BFF.toInt() to "Mavi",
    0xFF7A4DFF.toInt() to "Mor",
    0xFFFF3D7F.toInt() to "Pembe",
    0xFFE5322D.toInt() to "Kırmızı",
    0xFF12A4A0.toInt() to "Turkuaz",
    0xFFF2B705.toInt() to "Sarı",
)

private val stLevels = listOf(0 to "Kaydet", 1 to "En hızlı", 3 to "Hızlı", 5 to "Normal", 7 to "Yüksek", 9 to "Ultra")

private val stCharsets = listOf(
    "auto" to "Otomatik", "UTF-8" to "UTF-8", "CP437" to "CP437", "CP866" to "CP866", "CP1251" to "CP1251",
    "CP1254" to "CP1254 (Türkçe)", "Shift_JIS" to "Shift_JIS", "GBK" to "GBK", "Big5" to "Big5",
    "EUC-KR" to "EUC-KR", "ISO-8859-1" to "ISO-8859-1",
)

private val stLicenses = listOf(
    "7-Zip / p7zip" to "GNU LGPL",
    "7-Zip-JBinding" to "GNU LGPL",
    "zip4j" to "Apache-2.0",
    "Apache Commons Compress" to "Apache-2.0",
    "XZ for Java" to "0BSD",
    "zstd-jni" to "BSD",
    "Coil" to "Apache-2.0",
    "Archivo yazı tipi" to "SIL OFL 1.1",
)

private const val ST_GITHUB = "https://github.com/alideniztartma/adt-files"

private fun stDirSize(f: File): Long =
    if (!f.exists()) 0L else f.walkTopDown().filter { it.isFile }.sumOf { it.length() }

/** Ayar sayfaları: ana sayfada simgeli kartlar, dokununca o konunun ayarları. */
private enum class StPage(val title: String, val hint: String, val icon: ImageVector) {
    LOOK("Görünüm", "Tema, renk, köşeler, yazı boyutu", AdtIcons.Palette),
    FILES("Dosyalar", "Liste, açılış klasörü, gizli dosyalar", AdtIcons.Folder),
    TRASH("Silme ve çöp kutusu", "Onay, geri alma süresi", AdtIcons.Trash),
    ARCHIVES("Arşivler", "Biçim, düzey, kodlama, şifreler", AdtIcons.Archive),
    ABOUT("Hakkında", "Sürüm, biçimler, lisanslar", AdtIcons.Info),
}

@Composable
fun SettingsScreen(startPage: String? = null, onBack: () -> Unit) {
    val c = AdtTheme.colors
    val reduce = AdtTheme.reduceMotion
    var page by rememberSaveable { mutableStateOf(startPage) }
    val back = { if (page != null) page = null else onBack() }
    BackHandler(onBack = back)

    AnimatedContent(
        page,
        transitionSpec = {
            if (reduce) EnterTransition.None togetherWith ExitTransition.None
            else if (targetState != null) (slideInHorizontally(tween(240)) { it / 6 } + fadeIn(tween(220))) togetherWith fadeOut(tween(140))
            else fadeIn(tween(200)) togetherWith (slideOutHorizontally(tween(220)) { it / 6 } + fadeOut(tween(160)))
        },
        modifier = Modifier.fillMaxSize().background(c.paper),
        label = "settings",
    ) { key ->
        val current = StPage.entries.firstOrNull { it.name == key }
        Column(Modifier.fillMaxSize().background(c.paper)) {
            Row(
                Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 6.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconBtn(AdtIcons.Back, "Geri", back)
            }
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding()) {
                Txt(current?.title ?: "Ayarlar", AdtTheme.type.display, modifier = Modifier.padding(horizontal = 20.dp))
                when (current) {
                    null -> StMain { page = it.name }
                    StPage.LOOK -> StLook()
                    StPage.FILES -> StFiles()
                    StPage.TRASH -> StTrash()
                    StPage.ARCHIVES -> StArchives()
                    StPage.ABOUT -> StAbout()
                }
                Spacer(Modifier.height(40.dp))
            }
        }
    }
}

@Composable
private fun StMain(open: (StPage) -> Unit) {
    val c = AdtTheme.colors
    GroupLabel("Uygulama")
    GroupCard { listOf(StPage.LOOK, StPage.FILES, StPage.TRASH).forEach { p -> CardRow(p.title, { open(p) }, icon = p.icon, subtitle = p.hint) } }
    GroupLabel("Arşivleyici")
    GroupCard { StPage.ARCHIVES.let { p -> CardRow(p.title, { open(p) }, icon = p.icon, subtitle = p.hint) } }
    GroupLabel("Bilgi")
    GroupCard { StPage.ABOUT.let { p -> CardRow(p.title, { open(p) }, icon = p.icon, subtitle = p.hint) } }
    Txt(
        "Sürüm ${BuildConfig.VERSION_NAME}. İnternete bağlanmaz, dosyaların telefonda kalır.",
        AdtTheme.type.caption, color = c.muted, modifier = Modifier.padding(horizontal = 28.dp, vertical = 18.dp),
    )
}

@Composable
private fun StLook() {
    val themeMode by Prefs.themeMode.collectAsState()
    val accent by Prefs.accent.collectAsState()
    val pureBlack by Prefs.pureBlack.collectAsState()
    val corner by Prefs.corner.collectAsState()
    val fontScale by Prefs.fontScale.collectAsState()
    val reduceMotion by Prefs.reduceMotion.collectAsState()
    val haptics by Prefs.haptics.collectAsState()
    GroupLabel("Tema")
    GroupCard {
        CardChoice("Zemin", listOf("system" to "Sistem", "light" to "Açık", "dark" to "Koyu"), themeMode, { Prefs.setThemeMode(it) })
        CardSwitch("Saf siyah", pureBlack, { Prefs.setPureBlack(it) }, subtitle = "Koyu temada OLED için tam siyah zemin")
        Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
            Txt("Vurgu rengi", AdtTheme.type.bodyStrong)
            Spacer(Modifier.height(10.dp))
            StAccentPalette(accent) { Prefs.setAccent(it) }
        }
        CardLine()
    }
    GroupLabel("Biçim")
    GroupCard {
        CardChoice("Köşeler", listOf(0 to "Keskin", 12 to "Yumuşak", 22 to "Yuvarlak"), corner, { Prefs.setCorner(it) })
        CardChoice(
            "Yazı boyutu", listOf(0.9f to "Küçük", 1f to "Normal", 1.1f to "Büyük", 1.2f to "Çok büyük"),
            fontScale, { Prefs.setFontScale(it) },
        )
    }
    GroupLabel("Hareket")
    GroupCard {
        CardSwitch("Animasyonları azalt", reduceMotion, { Prefs.setReduceMotion(it) })
        CardSwitch("Titreşim", haptics, { Prefs.setHaptics(it) }, subtitle = "Dokunuşlarda hafif titreşim")
    }
}

@Composable
private fun StFiles() {
    val showHidden by Prefs.showHidden.collectAsState()
    val thumbs by Prefs.showThumbnails.collectAsState()
    val folderCount by Prefs.showFolderCount.collectAsState()
    val folderSize by Prefs.showFolderSize.collectAsState()
    val binaryUnits by Prefs.binaryUnits.collectAsState()
    val homeDir by Prefs.homeDir.collectAsState()
    val rememberLast by Prefs.rememberLastDir.collectAsState()
    val recent by Prefs.recentDirs.collectAsState()
    var showHomePicker by remember { mutableStateOf(false) }
    GroupLabel("Liste")
    GroupCard {
        CardSwitch("Gizli dosyaları göster", showHidden, { Prefs.setShowHidden(it) }, subtitle = "Nokta ile başlayan dosya ve klasörler")
        CardSwitch("Küçük resimler", thumbs, { Prefs.setShowThumbnails(it) }, subtitle = "Görsel, video ve APK önizlemeleri")
        CardSwitch("Klasör öğe sayısı", folderCount, { Prefs.setShowFolderCount(it) })
        CardSwitch("Klasör boyutları", folderSize, { Prefs.setShowFolderSize(it) }, subtitle = "Liste görünümünde klasörlerin toplam boyutu")
        CardSwitch("1024 tabanlı birimler", binaryUnits, { Prefs.setBinaryUnits(it) }, subtitle = "Kapalıysa 1000 tabanlı (kB, MB)")
    }
    GroupLabel("Açılış")
    GroupCard {
        CardRow("Açılış klasörü", { showHomePicker = true }, subtitle = homeDir)
        CardSwitch("Son klasörü hatırla", rememberLast, { Prefs.setRememberLastDir(it) }, subtitle = "Uygulama son açık klasörden başlar")
        CardRow(
            "Son klasörleri temizle", { Prefs.clearRecent() }, enabled = recent.isNotEmpty(),
            subtitle = if (recent.isEmpty()) "Liste boş" else "${recent.size} klasör",
        )
    }
    if (showHomePicker) {
        FolderPickerDialog(
            title = "Açılış klasörü",
            startDir = homeDir,
            onDismiss = { showHomePicker = false },
            onPick = {
                Prefs.setHomeDir(it)
                showHomePicker = false
            },
        )
    }
}

@Composable
private fun StTrash() {
    val confirmDelete by Prefs.confirmDelete.collectAsState()
    val useTrash by Prefs.useTrash.collectAsState()
    val trashDays by Prefs.trashDays.collectAsState()
    GroupLabel("Silerken")
    GroupCard {
        CardSwitch("Silmeden önce sor", confirmDelete, { Prefs.setConfirmDelete(it) })
        CardSwitch("Çöp kutusu", useTrash, { Prefs.setUseTrash(it) }, subtitle = "Silinenler geri alınabilsin; kapalıysa hemen kalıcı silinir")
        if (useTrash) {
            CardChoice(
                "Çöp ne zaman boşalsın", listOf(7 to "7 gün", 30 to "30 gün", 90 to "90 gün", 0 to "Elle"),
                trashDays, { Prefs.setTrashDays(it) },
            )
        }
    }
}

@Composable
private fun StArchives() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val tapAction by Prefs.archiveTapAction.collectAsState()
    val archType by Prefs.defaultArchiveType.collectAsState()
    val level by Prefs.defaultLevel.collectAsState()
    val charset by Prefs.archiveCharset.collectAsState()
    val threads by Prefs.threads.collectAsState()
    val openAfter by Prefs.openAfterExtract.collectAsState()
    var cacheSize by remember { mutableLongStateOf(-1L) }
    var cacheVersion by remember { mutableIntStateOf(0) }
    val cacheDir = remember { File(context.cacheDir, "archive_view") }
    LaunchedEffect(cacheVersion) {
        cacheSize = withContext(Dispatchers.IO) { runCatching { stDirSize(cacheDir) }.getOrDefault(0L) }
    }
    val charsetOptions = if (stCharsets.any { it.first == charset }) stCharsets else stCharsets + (charset to charset)
    GroupLabel("Açarken")
    GroupCard {
        CardChoice("Arşive dokununca", listOf("menu" to "Menü göster", "open" to "Doğrudan aç"), tapAction, { Prefs.setArchiveTapAction(it) })
        CardSwitch("Çıkarınca klasörü aç", openAfter, { Prefs.setOpenAfterExtract(it) })
        CardChoice("Dosya adı kodlaması", charsetOptions, charset, { Prefs.setArchiveCharset(it) }, subtitle = "Eski zip'lerde adlar bozuk çıkarsa değiştir")
    }
    GroupLabel("Oluştururken")
    GroupCard {
        CardChoice("Varsayılan biçim", ArchiveType.entries.map { it to it.label }, archType, { Prefs.setDefaultArchiveType(it) })
        CardChoice("Varsayılan düzey", stLevels, level, { Prefs.setDefaultLevel(it) })
        CardChoice("İş parçacığı", listOf(0 to "Otomatik", 1 to "1", 2 to "2", 4 to "4", 8 to "8"), threads, { Prefs.setThreads(it) })
    }
    PasswordsCard()
    GroupLabel("Önbellek")
    GroupCard {
        CardRow(
            "Önbelleği temizle",
            {
                scope.launch {
                    withContext(Dispatchers.IO) { runCatching { cacheDir.deleteRecursively() } }
                    cacheVersion++
                }
            },
            enabled = cacheSize > 0,
            subtitle = when {
                cacheSize < 0 -> "hesaplanıyor…"
                cacheSize == 0L -> "Boş"
                else -> FileRepo.formatSize(cacheSize) + " · arşivden açılan dosyalar"
            },
        )
    }
}

@Composable
private fun StAbout() {
    val context = LocalContext.current
    val c = AdtTheme.colors
    val readFormats = remember { runCatching { ArchiveEngine.readFormats.joinToString(", ") }.getOrDefault("—") }
    Row(Modifier.padding(start = 20.dp, top = 20.dp), verticalAlignment = Alignment.Bottom) {
        Txt("ADT", AdtTheme.type.hero)
        Spacer(Modifier.width(10.dp))
        Txt("Files", AdtTheme.type.hero, color = c.accent)
    }
    Txt(
        "Sürüm ${BuildConfig.VERSION_NAME} · build ${BuildConfig.BUILD_NUMBER}",
        AdtTheme.type.caption, color = c.muted, modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
    )
    GroupLabel("Biçimler")
    GroupCard {
        StText("Açabildikleri", readFormats)
        StText("Oluşturabildikleri", ArchiveType.entries.joinToString(", ") { it.label })
    }
    GroupLabel("Açık kaynak lisansları")
    GroupCard {
        stLicenses.forEach { (name, license) ->
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Txt(name, AdtTheme.type.body, modifier = Modifier.weight(1f), maxLines = 1)
                Txt(license, AdtTheme.type.caption, color = c.muted, maxLines = 1)
            }
            CardLine()
        }
    }
    GroupLabel("Kaynak kod")
    GroupCard {
        CardRow(
            "GitHub",
            {
                runCatching {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(ST_GITHUB)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            },
            subtitle = "github.com/alideniztartma/adt-files",
        )
    }
}

@Composable
private fun StText(title: String, text: String) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
        Txt(title, AdtTheme.type.bodyStrong)
        Spacer(Modifier.height(2.dp))
        Txt(text, AdtTheme.type.caption, color = AdtTheme.colors.muted)
    }
    CardLine()
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StAccentPalette(selected: Int, onSelect: (Int) -> Unit) {
    val c = AdtTheme.colors
    FlowRow(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        stAccents.forEach { (argb, name) ->
            val color = Color(argb)
            val isSel = argb == selected
            Box(
                Modifier
                    .size(44.dp)
                    .clip(AdtTheme.pillShape)
                    .background(color)
                    .then(if (isSel) Modifier.border(2.5.dp, c.ink, AdtTheme.pillShape) else Modifier)
                    .semantics { contentDescription = name }
                    .press(role = Role.RadioButton, selected = isSel, onClick = { onSelect(argb) }),
                contentAlignment = Alignment.Center,
            ) {
                if (isSel) {
                    AdtIcon(
                        AdtIcons.Check, null,
                        tint = if (color.luminance() > 0.42f) Color(0xFF111111) else Color(0xFFF4F2EE),
                        size = 22.dp,
                    )
                }
            }
        }
    }
}

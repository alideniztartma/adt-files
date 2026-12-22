package com.alideniz.adtfiles.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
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
import com.alideniz.adtfiles.ui.components.ChoiceChips
import com.alideniz.adtfiles.ui.components.FieldLabel
import com.alideniz.adtfiles.ui.components.IconBtn
import com.alideniz.adtfiles.ui.components.Line
import com.alideniz.adtfiles.ui.components.ToggleRow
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

@Composable
fun SettingsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val c = AdtTheme.colors

    val themeMode by Prefs.themeMode.collectAsState()
    val accent by Prefs.accent.collectAsState()
    val pureBlack by Prefs.pureBlack.collectAsState()
    val corner by Prefs.corner.collectAsState()
    val fontScale by Prefs.fontScale.collectAsState()
    val reduceMotion by Prefs.reduceMotion.collectAsState()
    val haptics by Prefs.haptics.collectAsState()
    val showHidden by Prefs.showHidden.collectAsState()
    val thumbs by Prefs.showThumbnails.collectAsState()
    val folderCount by Prefs.showFolderCount.collectAsState()
    val binaryUnits by Prefs.binaryUnits.collectAsState()
    val confirmDelete by Prefs.confirmDelete.collectAsState()
    val folderSize by Prefs.showFolderSize.collectAsState()
    val useTrash by Prefs.useTrash.collectAsState()
    val trashDays by Prefs.trashDays.collectAsState()
    val homeDir by Prefs.homeDir.collectAsState()
    val rememberLast by Prefs.rememberLastDir.collectAsState()
    val recent by Prefs.recentDirs.collectAsState()
    val tapAction by Prefs.archiveTapAction.collectAsState()
    val archType by Prefs.defaultArchiveType.collectAsState()
    val level by Prefs.defaultLevel.collectAsState()
    val charset by Prefs.archiveCharset.collectAsState()
    val threads by Prefs.threads.collectAsState()
    val openAfter by Prefs.openAfterExtract.collectAsState()

    var showHomePicker by remember { mutableStateOf(false) }
    var cacheSize by remember { mutableLongStateOf(-1L) }
    var cacheVersion by remember { mutableIntStateOf(0) }
    val cacheDir = remember { File(context.cacheDir, "archive_view") }
    LaunchedEffect(cacheVersion) {
        cacheSize = withContext(Dispatchers.IO) { runCatching { stDirSize(cacheDir) }.getOrDefault(0L) }
    }
    val readFormats = remember { runCatching { ArchiveEngine.readFormats.joinToString(", ") }.getOrDefault("—") }
    val charsetOptions = if (stCharsets.any { it.first == charset }) stCharsets else stCharsets + (charset to charset)

    BackHandler(onBack = onBack)

    Column(Modifier.fillMaxSize().background(c.paper)) {
        Row(
            Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 6.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconBtn(AdtIcons.Back, "Geri", onBack)
        }
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 20.dp),
        ) {
            Txt("Ayarlar", AdtTheme.type.display)
            Spacer(Modifier.height(8.dp))

            // ------------------------------------------------------------- Görünüm
            StSection("Görünüm")
            FieldLabel("Tema")
            ChoiceChips(listOf("system" to "Sistem", "light" to "Açık", "dark" to "Koyu"), themeMode, { Prefs.setThemeMode(it) })
            ToggleRow("Saf siyah", pureBlack, { Prefs.setPureBlack(it) }, subtitle = "Koyu temada OLED için tam siyah zemin")
            FieldLabel("Vurgu rengi")
            StAccentPalette(accent) { Prefs.setAccent(it) }
            FieldLabel("Köşeler")
            ChoiceChips(listOf(0 to "Keskin", 8 to "Yumuşak", 16 to "Yuvarlak"), corner, { Prefs.setCorner(it) })
            FieldLabel("Yazı boyutu")
            ChoiceChips(
                listOf(0.9f to "Küçük", 1f to "Normal", 1.1f to "Büyük", 1.2f to "Çok büyük"),
                fontScale,
                { Prefs.setFontScale(it) },
            )
            Spacer(Modifier.height(6.dp))
            ToggleRow("Animasyonları azalt", reduceMotion, { Prefs.setReduceMotion(it) })
            ToggleRow("Titreşim", haptics, { Prefs.setHaptics(it) }, subtitle = "Dokunuşlarda hafif titreşim")

            // ------------------------------------------------------------- Dosyalar
            StSection("Dosyalar")
            ToggleRow("Gizli dosyaları göster", showHidden, { Prefs.setShowHidden(it) }, subtitle = "Nokta ile başlayan dosya ve klasörler")
            ToggleRow("Küçük resimler", thumbs, { Prefs.setShowThumbnails(it) }, subtitle = "Görsel, video ve APK önizlemeleri")
            ToggleRow("Klasör öğe sayısı", folderCount, { Prefs.setShowFolderCount(it) })
            ToggleRow("1024 tabanlı birimler", binaryUnits, { Prefs.setBinaryUnits(it) }, subtitle = "Kapalıysa 1000 tabanlı (kB, MB)")
            ToggleRow("Silmeden önce sor", confirmDelete, { Prefs.setConfirmDelete(it) })
            ToggleRow("Klasör boyutları", folderSize, { Prefs.setShowFolderSize(it) }, subtitle = "Liste görünümünde klasörlerin toplam boyutu")
            ToggleRow("Çöp kutusu", useTrash, { Prefs.setUseTrash(it) }, subtitle = "Silinenler geri alınabilsin; kapalıysa hemen kalıcı silinir")
            if (useTrash) {
                FieldLabel("Çöp ne zaman boşalsın")
                ChoiceChips(listOf(7 to "7 gün", 30 to "30 gün", 90 to "90 gün", 0 to "Elle"), trashDays, { Prefs.setTrashDays(it) })
                Spacer(Modifier.height(6.dp))
            }
            StNavRow("Açılış klasörü", homeDir) { showHomePicker = true }
            ToggleRow("Son klasörü hatırla", rememberLast, { Prefs.setRememberLastDir(it) }, subtitle = "Uygulama son açık klasörden başlar")
            StNavRow(
                "Son klasörleri temizle",
                if (recent.isEmpty()) "Liste boş" else "${recent.size} klasör",
                enabled = recent.isNotEmpty(),
            ) { Prefs.clearRecent() }

            // ------------------------------------------------------------- Arşivler
            StSection("Arşivler")
            FieldLabel("Arşive dokununca")
            ChoiceChips(listOf("menu" to "Menü göster", "open" to "Doğrudan aç"), tapAction, { Prefs.setArchiveTapAction(it) })
            FieldLabel("Varsayılan biçim")
            ChoiceChips(ArchiveType.values().map { it to it.label }, archType, { Prefs.setDefaultArchiveType(it) })
            FieldLabel("Varsayılan düzey")
            ChoiceChips(stLevels, level, { Prefs.setDefaultLevel(it) })
            FieldLabel("Dosya adı kodlaması")
            ChoiceChips(charsetOptions, charset, { Prefs.setArchiveCharset(it) })
            FieldLabel("İş parçacığı")
            ChoiceChips(listOf(0 to "Otomatik", 1 to "1", 2 to "2", 4 to "4", 8 to "8"), threads, { Prefs.setThreads(it) })
            Spacer(Modifier.height(6.dp))
            ToggleRow("Çıkarınca klasörü aç", openAfter, { Prefs.setOpenAfterExtract(it) })
            StNavRow(
                "Önbelleği temizle",
                when {
                    cacheSize < 0 -> "hesaplanıyor…"
                    cacheSize == 0L -> "Boş"
                    else -> FileRepo.formatSize(cacheSize)
                },
                enabled = cacheSize > 0,
            ) {
                scope.launch {
                    withContext(Dispatchers.IO) { runCatching { cacheDir.deleteRecursively() } }
                    cacheVersion++
                }
            }

            // ------------------------------------------------------------- Hakkında
            StSection("Hakkında")
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.Bottom) {
                Txt("ADT", AdtTheme.type.hero)
                Spacer(Modifier.width(10.dp))
                Txt("Files", AdtTheme.type.hero, color = c.accent)
                Spacer(Modifier.width(6.dp))
                Box(Modifier.padding(bottom = 10.dp).size(10.dp).background(c.accent))
            }
            Spacer(Modifier.height(6.dp))
            Txt(
                "Sürüm ${BuildConfig.VERSION_NAME} · build ${BuildConfig.BUILD_NUMBER}",
                AdtTheme.type.caption, color = c.muted,
            )
            FieldLabel("Açabildiği biçimler")
            Txt(readFormats, AdtTheme.type.body)
            FieldLabel("Oluşturabildiği biçimler")
            Txt(ArchiveType.values().joinToString(", ") { it.label }, AdtTheme.type.body)
            FieldLabel("Açık kaynak lisansları")
            stLicenses.forEach { (name, license) ->
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Txt(name, AdtTheme.type.body, modifier = Modifier.weight(1f), maxLines = 1)
                    Txt(license, AdtTheme.type.caption, color = c.muted, maxLines = 1)
                }
                Line()
            }
            Spacer(Modifier.height(8.dp))
            StNavRow("GitHub", "github.com/alideniztartma/adt-files") {
                runCatching {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(ST_GITHUB)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            }
            Spacer(Modifier.height(40.dp))
        }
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
private fun StSection(title: String) {
    Spacer(Modifier.height(28.dp))
    Txt(title, AdtTheme.type.headline)
    Spacer(Modifier.height(8.dp))
    Box(Modifier.fillMaxWidth().height(2.dp).background(AdtTheme.colors.ink))
    Spacer(Modifier.height(4.dp))
}

@Composable
private fun StNavRow(title: String, value: String, enabled: Boolean = true, onClick: () -> Unit) {
    val c = AdtTheme.colors
    Row(
        Modifier
            .fillMaxWidth()
            .press(enabled = enabled, label = title, onClick = onClick)
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Txt(title, AdtTheme.type.bodyStrong, color = if (enabled) c.ink else c.faint)
            Txt(value, AdtTheme.type.caption, color = c.muted, maxLines = 2)
        }
        AdtIcon(AdtIcons.ChevronRight, null, tint = if (enabled) c.muted else c.faint, size = 18.dp)
    }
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
                    .size(48.dp)
                    .clip(AdtTheme.shape)
                    .background(color)
                    .then(if (isSel) Modifier.border(2.dp, c.ink, AdtTheme.shape) else Modifier)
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

package com.alideniz.adtfiles.ui.dialogs

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.alideniz.adtfiles.archive.ArchiveEngine
import com.alideniz.adtfiles.archive.ExtractOptions
import com.alideniz.adtfiles.archive.PasswordRequiredException
import com.alideniz.adtfiles.archive.WrongPasswordException
import com.alideniz.adtfiles.data.FileRepo
import com.alideniz.adtfiles.data.Prefs
import com.alideniz.adtfiles.ops.OverwriteMode
import com.alideniz.adtfiles.ui.components.AdtDialog
import com.alideniz.adtfiles.ui.components.ChoiceChips
import com.alideniz.adtfiles.ui.components.DialogButtons
import com.alideniz.adtfiles.ui.components.FieldLabel
import com.alideniz.adtfiles.ui.components.IconBtn
import com.alideniz.adtfiles.ui.components.TextInput
import com.alideniz.adtfiles.ui.components.ToggleRow
import com.alideniz.adtfiles.ui.components.Txt
import com.alideniz.adtfiles.ui.components.press
import com.alideniz.adtfiles.ui.icons.AdtIcon
import com.alideniz.adtfiles.ui.icons.AdtIcons
import com.alideniz.adtfiles.ui.theme.AdtTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

private enum class ExtractDestKind { HERE, SUB, OTHER }

/** Arşiv durumu: 0 bakılıyor, 1 şifresiz, 2 şifreli içerik, 3 şifreli başlık, 4 açılamadı. */
private const val EX_PROBE_CHECKING = 0
private const val EX_PROBE_PLAIN = 1
private const val EX_PROBE_ENCRYPTED = 2
private const val EX_PROBE_HEADER = 3
private const val EX_PROBE_ERROR = 4

private val exCharsets: List<Pair<String, String>> = listOf(
    "auto" to "Otomatik",
    "UTF-8" to "UTF-8",
    "CP437" to "CP437",
    "CP866" to "CP866",
    "CP1251" to "CP1251",
    "CP1254" to "CP1254 (Türkçe)",
    "Shift_JIS" to "Shift_JIS",
    "GBK" to "GBK",
    "Big5" to "Big5",
    "EUC-KR" to "EUC-KR",
    "ISO-8859-1" to "ISO-8859-1",
)

private val exOverwrite: List<Pair<OverwriteMode, String>> = listOf(
    OverwriteMode.ASK to "Sor",
    OverwriteMode.OVERWRITE to "Üzerine yaz",
    OverwriteMode.SKIP to "Atla",
    OverwriteMode.RENAME to "Yeniden adlandır",
)

@Composable
fun ExtractDialog(
    archivePath: String,
    entries: List<String>?,
    stripPrefix: String,
    onDismiss: () -> Unit,
    onConfirm: (ExtractOptions) -> Unit,
) {
    val c = AdtTheme.colors
    val archiveFile = remember(archivePath) { File(archivePath) }
    val parentDir = remember(archivePath) { FileRepo.parentOf(archivePath) ?: Prefs.homeDir.value }
    val baseName = remember(archivePath) { ArchiveEngine.baseName(archiveFile.name).ifBlank { "arsiv" } }
    val subDir = remember(parentDir, baseName) { File(parentDir, baseName).absolutePath }

    var dest by remember { mutableStateOf(if (entries == null) ExtractDestKind.SUB else ExtractDestKind.HERE) }
    var otherDir by remember { mutableStateOf(parentDir) }
    var password by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    var overwrite by remember { mutableStateOf(OverwriteMode.ASK) }
    val initialCharset = remember { Prefs.archiveCharset.value.ifBlank { "auto" } }
    var charset by remember { mutableStateOf(initialCharset) }
    var deleteArchive by remember { mutableStateOf(false) }
    var showPicker by remember { mutableStateOf(false) }
    var probe by remember { mutableIntStateOf(EX_PROBE_CHECKING) }

    LaunchedEffect(archivePath) {
        probe = try {
            val info = withContext(Dispatchers.IO) {
                ArchiveEngine.open(archivePath, null, initialCharset.takeIf { it != "auto" })
            }
            when {
                info.headerEncrypted -> EX_PROBE_HEADER
                info.encrypted -> EX_PROBE_ENCRYPTED
                else -> EX_PROBE_PLAIN
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: PasswordRequiredException) {
            EX_PROBE_HEADER
        } catch (e: WrongPasswordException) {
            EX_PROBE_HEADER
        } catch (e: Throwable) {
            EX_PROBE_ERROR
        }
    }

    val needsPassword = probe == EX_PROBE_ENCRYPTED || probe == EX_PROBE_HEADER
    val destDir = when (dest) {
        ExtractDestKind.HERE -> parentDir
        ExtractDestKind.SUB -> subDir
        ExtractDestKind.OTHER -> otherDir
    }
    val charsetOptions = remember(initialCharset) {
        if (exCharsets.any { it.first == initialCharset }) exCharsets else exCharsets + (initialCharset to initialCharset)
    }

    AdtDialog(
        title = if (entries == null) "Arşivi çıkar" else "${entries.size} öğe çıkarılacak",
        onDismiss = onDismiss,
        dismissOnOutside = false,
        buttons = {
            DialogButtons(
                confirm = "Çıkar",
                onConfirm = {
                    onConfirm(
                        ExtractOptions(
                            destDir = destDir,
                            password = password.ifEmpty { null },
                            overwrite = overwrite,
                            entries = entries,
                            stripPrefix = stripPrefix,
                            charset = charset.takeIf { it != "auto" },
                            deleteArchive = entries == null && deleteArchive,
                        ),
                    )
                },
                onDismiss = onDismiss,
            )
        },
    ) {
        Txt(archiveFile.name, AdtTheme.type.caption, color = c.muted, maxLines = 2)

        FieldLabel("Hedef")
        ExDestRow("Buraya", parentDir, dest == ExtractDestKind.HERE) { dest = ExtractDestKind.HERE }
        ExDestRow("./$baseName/", subDir, dest == ExtractDestKind.SUB) { dest = ExtractDestKind.SUB }
        ExDestRow(
            "Başka klasör…",
            if (dest == ExtractDestKind.OTHER) otherDir else "Klasör seç",
            dest == ExtractDestKind.OTHER,
        ) {
            dest = ExtractDestKind.OTHER
            showPicker = true
        }

        FieldLabel(if (needsPassword) "Şifre (gerekli)" else "Şifre")
        Box(
            Modifier
                .fillMaxWidth()
                .then(if (needsPassword) Modifier.border(2.dp, c.accent, AdtTheme.shape).padding(2.dp) else Modifier),
        ) {
            TextInput(
                value = password,
                onValueChange = { password = it },
                placeholder = if (needsPassword) "Arşiv şifresi" else "Şifreliyse yazın",
                style = AdtTheme.type.body,
                password = !showPassword,
                trailing = {
                    IconBtn(
                        if (showPassword) AdtIcons.EyeOff else AdtIcons.Eye,
                        if (showPassword) "Şifreyi gizle" else "Şifreyi göster",
                        { showPassword = !showPassword },
                        size = 36.dp, iconSize = 20.dp,
                    )
                },
            )
        }
        val probeText = when (probe) {
            EX_PROBE_CHECKING -> "Arşiv denetleniyor…"
            EX_PROBE_ENCRYPTED -> "Bu arşivdeki dosyalar şifreli."
            EX_PROBE_HEADER -> "Bu arşivin başlığı şifreli; şifre olmadan açılamaz."
            EX_PROBE_ERROR -> "Arşiv önceden okunamadı; çıkarırken yeniden denenecek."
            else -> null
        }
        if (probeText != null) {
            Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                if (needsPassword) {
                    AdtIcon(AdtIcons.Lock, null, tint = c.accentText, size = 16.dp)
                    Spacer(Modifier.width(6.dp))
                }
                Txt(probeText, AdtTheme.type.caption, color = if (needsPassword) c.ink else c.muted)
            }
        }

        FieldLabel("Aynı adlı dosya varsa")
        ChoiceChips(exOverwrite, overwrite, { overwrite = it })

        FieldLabel("Dosya adı kodlaması")
        ChoiceChips(charsetOptions, charset, { charset = it })

        if (entries == null) {
            Spacer(Modifier.size(6.dp))
            ToggleRow("Sonra arşivi sil", deleteArchive, { deleteArchive = it }, subtitle = "Çıkarma başarıyla bitince")
        }
    }

    if (showPicker) {
        FolderPickerDialog(
            title = "Çıkarılacak klasör",
            startDir = otherDir,
            onDismiss = { showPicker = false },
            onPick = { otherDir = it; dest = ExtractDestKind.OTHER; showPicker = false },
        )
    }
}

@Composable
private fun ExDestRow(title: String, detail: String, selected: Boolean, onClick: () -> Unit) {
    val c = AdtTheme.colors
    Row(
        Modifier
            .fillMaxWidth()
            .press(role = Role.RadioButton, label = title, onClick = onClick)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(20.dp).border(1.5.dp, if (selected) c.ink else c.faint),
            contentAlignment = Alignment.Center,
        ) {
            if (selected) Box(Modifier.size(10.dp).background(c.accent))
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Txt(title, AdtTheme.type.bodyStrong, maxLines = 1)
            Txt(detail, AdtTheme.type.caption, color = c.muted, maxLines = 2)
        }
    }
}

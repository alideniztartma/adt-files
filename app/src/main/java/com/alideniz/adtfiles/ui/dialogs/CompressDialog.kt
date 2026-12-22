package com.alideniz.adtfiles.ui.dialogs

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.background
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.alideniz.adtfiles.archive.ArchiveType
import com.alideniz.adtfiles.archive.CompressMethod
import com.alideniz.adtfiles.archive.CompressOptions
import com.alideniz.adtfiles.archive.ZipEncryption
import com.alideniz.adtfiles.data.FileRepo
import com.alideniz.adtfiles.data.Prefs
import com.alideniz.adtfiles.ui.components.AdtDialog
import com.alideniz.adtfiles.ui.components.ChoiceChips
import com.alideniz.adtfiles.ui.components.DialogButtons
import com.alideniz.adtfiles.ui.components.FieldLabel
import com.alideniz.adtfiles.ui.components.IconBtn
import com.alideniz.adtfiles.ui.components.TextBtn
import com.alideniz.adtfiles.ui.components.TextInput
import com.alideniz.adtfiles.ui.components.ToggleRow
import com.alideniz.adtfiles.ui.components.Txt
import com.alideniz.adtfiles.ui.components.press
import com.alideniz.adtfiles.ui.icons.AdtIcon
import com.alideniz.adtfiles.ui.icons.AdtIcons
import com.alideniz.adtfiles.ui.theme.AdtTheme
import java.io.File

/*
 * Sıkıştır diyaloğu (ZArchiver'daki "Arşiv oluştur" penceresi).
 */

private const val CD_MIB = 1024L * 1024L
private const val CD_SPLIT_CUSTOM = -1L

private val cdLevels: List<Pair<Int, String>> = listOf(
    0 to "Kaydet",
    1 to "En hızlı",
    3 to "Hızlı",
    5 to "Normal",
    7 to "Yüksek",
    9 to "Ultra",
)

private val cdSplits: List<Pair<Long, String>> = listOf(
    0L to "Yok",
    10L * CD_MIB to "10 MB",
    100L * CD_MIB to "100 MB",
    700L * CD_MIB to "700 MB (CD)",
    4095L * CD_MIB to "4 GB (FAT32)",
    4_700_000_000L to "4,7 GB (DVD)",
    CD_SPLIT_CUSTOM to "Özel",
)

private val cdThreads: List<Pair<Int, String>> = listOf(0 to "Otomatik", 1 to "1", 2 to "2", 4 to "4", 8 to "8")

/** Türün yazabildiği yöntemler (zip4j Deflate64 yazamaz, o yüzden yok). */
private fun cdMethodsFor(type: ArchiveType): List<CompressMethod> = when (type) {
    ArchiveType.SEVEN_Z -> listOf(CompressMethod.LZMA2)
    ArchiveType.ZIP -> listOf(CompressMethod.DEFLATE, CompressMethod.STORE)
    else -> emptyList()
}

private fun cdStripExt(name: String): String {
    val ext = FileRepo.extOf(name)
    return if (ext.isNotEmpty() && name.length > ext.length + 1) name.dropLast(ext.length + 1) else name
}

private fun cdDefaultName(sources: List<String>): String {
    if (sources.isEmpty()) return "arsiv"
    if (sources.size == 1) {
        val f = File(sources[0])
        val n = if (f.isDirectory) f.name else cdStripExt(f.name)
        return n.ifBlank { "arsiv" }
    }
    val parent = File(sources[0]).parentFile?.name
    return if (parent.isNullOrBlank()) "arsiv" else parent
}

private fun cdDefaultDir(sources: List<String>): String =
    sources.firstOrNull()?.let { FileRepo.parentOf(it) } ?: Prefs.homeDir.value

@Composable
fun CompressDialog(
    sources: List<String>,
    onDismiss: () -> Unit,
    onConfirm: (outPath: String, opts: CompressOptions) -> Unit,
) {
    val c = AdtTheme.colors
    val anyDir = remember(sources) { sources.any { File(it).isDirectory } }

    var name by remember { mutableStateOf(cdDefaultName(sources)) }
    var destDir by remember { mutableStateOf(cdDefaultDir(sources)) }
    var type by remember { mutableStateOf(Prefs.defaultArchiveType.value) }
    var level by remember { mutableIntStateOf(Prefs.defaultLevel.value.coerceIn(0, 9)) }
    var method by remember { mutableStateOf<CompressMethod?>(null) }
    var password by remember { mutableStateOf("") }
    var password2 by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    var encryptNames by remember { mutableStateOf(true) }
    var zipEncryption by remember { mutableStateOf(ZipEncryption.AES256) }
    var split by remember { mutableLongStateOf(0L) }
    var customMb by remember { mutableStateOf("") }
    var solid by remember { mutableStateOf(true) }
    var threads by remember { mutableIntStateOf(Prefs.threads.value) }
    var deleteSource by remember { mutableStateOf(false) }
    var separate by remember { mutableStateOf(false) }
    var showPicker by remember { mutableStateOf(false) }

    val methods = cdMethodsFor(type)
    val effectiveMethod: CompressMethod? = method?.takeIf { it in methods } ?: methods.firstOrNull()

    val trimmedName = name.trim()
    val nameOk = trimmedName.isNotEmpty() && !trimmedName.contains('/') && trimmedName != "." && trimmedName != ".."
    val passwordOk = !type.canEncrypt || password == password2
    val customBytes = customMb.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it > 0 }?.let { (it * CD_MIB).toLong() }
    val splitBytes: Long = when {
        !type.canSplit -> 0L
        split == CD_SPLIT_CUSTOM -> customBytes ?: 0L
        else -> split
    }
    val splitOk = !type.canSplit || split != CD_SPLIT_CUSTOM || customBytes != null
    val dirOk = type.multiFile || !anyDir
    val valid = nameOk && passwordOk && splitOk && dirOk && sources.isNotEmpty()
    val outFile = File(destDir, "$trimmedName.${type.ext}")
    val exists = remember(destDir, trimmedName, type) { nameOk && outFile.exists() }

    AdtDialog(
        title = "Sıkıştır",
        onDismiss = onDismiss,
        dismissOnOutside = false,
        buttons = {
            DialogButtons(
                confirm = "Sıkıştır",
                onConfirm = {
                    if (!valid) return@DialogButtons
                    val encrypted = type.canEncrypt && password.isNotEmpty()
                    val m = if (type == ArchiveType.ZIP && level == 0) CompressMethod.STORE else effectiveMethod
                    val opts = CompressOptions(
                        type = type,
                        level = level,
                        method = m,
                        password = if (encrypted) password else null,
                        encryptNames = encrypted && type == ArchiveType.SEVEN_Z && encryptNames,
                        zipEncryption = zipEncryption,
                        solid = type == ArchiveType.SEVEN_Z && solid,
                        volumeSize = splitBytes,
                        threads = threads,
                        deleteSource = deleteSource,
                        separateArchives = sources.size > 1 && separate,
                    )
                    onConfirm(outFile.absolutePath, opts)
                },
                onDismiss = onDismiss,
                confirmEnabled = valid,
            )
        },
    ) {
        Txt(
            if (sources.size == 1) File(sources[0]).name else "${sources.size} öğe",
            AdtTheme.type.caption, color = c.muted, maxLines = 1,
        )

        FieldLabel("Arşiv adı")
        TextInput(
            value = name,
            onValueChange = { name = it },
            placeholder = "Arşiv adı",
            style = AdtTheme.type.body,
            trailing = { Txt(".${type.ext}", AdtTheme.type.bodyStrong, color = c.muted, maxLines = 1) },
        )
        if (exists) {
            Txt("Bu adda bir dosya zaten var.", AdtTheme.type.caption, color = c.muted, modifier = Modifier.padding(top = 6.dp))
        }

        FieldLabel("Hedef klasör")
        Row(
            Modifier
                .fillMaxWidth()
                .press(label = "Hedef klasörü değiştir", onClick = { showPicker = true })
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AdtIcon(AdtIcons.Folder, null, tint = c.accent, size = 20.dp)
            Spacer(Modifier.width(10.dp))
            Txt(destDir, AdtTheme.type.body, modifier = Modifier.weight(1f), maxLines = 2)
            TextBtn("Değiştir", { showPicker = true }, color = c.accentText)
        }

        FieldLabel("Biçim")
        ChoiceChips(ArchiveType.values().map { it to it.label }, type, { type = it })
        if (!type.multiFile) {
            val msg = when {
                anyDir -> "${type.label} yalnızca tek dosya sıkıştırır; klasörler için tar.${type.ext} ya da 7z seçin."
                sources.size > 1 -> "${type.label} tek dosya sıkıştırır: her dosya ayrı .${type.ext} arşivi olur."
                else -> null
            }
            if (msg != null) CdWarning(msg)
        }

        if (type.hasLevel) {
            FieldLabel("Sıkıştırma düzeyi")
            ChoiceChips(cdLevels, level, { level = it })
        }

        if (methods.isNotEmpty() && effectiveMethod != null) {
            FieldLabel("Yöntem")
            ChoiceChips(methods.map { it to it.label }, effectiveMethod, { method = it })
        }

        if (type.canEncrypt) {
            FieldLabel("Şifre")
            TextInput(
                value = password,
                onValueChange = { password = it },
                placeholder = "Şifre (isteğe bağlı)",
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
            if (password.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                TextInput(
                    value = password2,
                    onValueChange = { password2 = it },
                    placeholder = "Şifre (tekrar)",
                    style = AdtTheme.type.body,
                    password = !showPassword,
                )
                if (password2.isNotEmpty() && password != password2) {
                    CdWarning("Şifreler eşleşmiyor.")
                } else if (password2.isEmpty()) {
                    Txt("Onaylamak için şifreyi tekrar yazın.", AdtTheme.type.caption, color = c.muted, modifier = Modifier.padding(top = 6.dp))
                }
                if (type == ArchiveType.SEVEN_Z) {
                    ToggleRow("Dosya adlarını şifrele", encryptNames, { encryptNames = it }, subtitle = "Şifresiz kimse içindekileri göremez")
                }
                if (type == ArchiveType.ZIP) {
                    FieldLabel("Şifreleme türü")
                    ChoiceChips(ZipEncryption.values().map { it to it.label }, zipEncryption, { zipEncryption = it })
                }
            }
        }

        if (type.canSplit) {
            FieldLabel("Parçalara böl")
            ChoiceChips(cdSplits, split, { split = it })
            if (split == CD_SPLIT_CUSTOM) {
                Spacer(Modifier.height(8.dp))
                TextInput(
                    value = customMb,
                    onValueChange = { v -> customMb = v.filter { it.isDigit() || it == ',' || it == '.' } },
                    placeholder = "Parça boyutu",
                    style = AdtTheme.type.body,
                    keyboardType = KeyboardType.Number,
                    trailing = { Txt("MB", AdtTheme.type.bodyStrong, color = c.muted) },
                )
            }
        }

        if (type == ArchiveType.SEVEN_Z) {
            Spacer(Modifier.height(6.dp))
            ToggleRow("Katı arşiv", solid, { solid = it }, subtitle = "Daha iyi sıkıştırır; tek dosya çıkarmak yavaşlar")
        }

        if (type.hasLevel) {
            FieldLabel("İş parçacığı")
            ChoiceChips(cdThreads, threads, { threads = it })
        }

        Spacer(Modifier.height(6.dp))
        ToggleRow("Kaynakları sonra sil", deleteSource, { deleteSource = it }, subtitle = "Arşiv başarıyla oluşunca")
        if (sources.size > 1) {
            ToggleRow("Her öğeyi ayrı arşive koy", separate, { separate = it })
        }
        if (!nameOk) CdWarning("Geçerli bir arşiv adı yazın.")
    }

    if (showPicker) {
        FolderPickerDialog(
            title = "Hedef klasör",
            startDir = destDir,
            onDismiss = { showPicker = false },
            onPick = { destDir = it; showPicker = false },
        )
    }
}

@Composable
private fun CdWarning(text: String) {
    val c = AdtTheme.colors
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(width = 3.dp, height = 18.dp).background(c.accent))
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Txt(text, AdtTheme.type.caption, color = c.ink)
        }
    }
}

package com.alideniz.adtfiles.ui.dialogs

import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyColumn
import android.widget.Toast
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.alideniz.adtfiles.data.FileItem
import com.alideniz.adtfiles.data.FileRepo
import com.alideniz.adtfiles.data.Prefs
import com.alideniz.adtfiles.data.StorageVolumeInfo
import com.alideniz.adtfiles.ops.FileOps
import com.alideniz.adtfiles.ui.components.AdtDialog
import com.alideniz.adtfiles.ui.components.Chip
import com.alideniz.adtfiles.ui.components.DialogButtons
import com.alideniz.adtfiles.ui.components.IconBtn
import com.alideniz.adtfiles.ui.components.InputDialog
import com.alideniz.adtfiles.ui.components.Line
import com.alideniz.adtfiles.ui.components.LoadingBlock
import com.alideniz.adtfiles.ui.components.Txt
import com.alideniz.adtfiles.ui.components.press
import com.alideniz.adtfiles.ui.icons.AdtIcon
import com.alideniz.adtfiles.ui.icons.AdtIcons
import com.alideniz.adtfiles.ui.theme.AdtTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File

private fun fpInitialDir(start: String): String {
    var f: File? = File(start)
    while (f != null && !f.isDirectory) f = f.parentFile
    return f?.absolutePath ?: Prefs.homeDir.value
}

/** Yol çubuğu parçaları: (tam yol, görünen ad). Birim kökü birim adıyla gösterilir. */
private fun fpCrumbs(dir: String, volumes: List<StorageVolumeInfo>): List<Pair<String, String>> {
    val vol = volumes
        .filter { dir == it.path.trimEnd('/') || dir.startsWith(it.path.trimEnd('/') + "/") }
        .maxByOrNull { it.path.length }
    val out = mutableListOf<Pair<String, String>>()
    var base: String
    val rest: String
    if (vol != null) {
        base = vol.path.trimEnd('/')
        out += base to vol.label
        rest = dir.removePrefix(base)
    } else {
        base = ""
        out += "/" to "/"
        rest = dir
    }
    rest.split('/').filter { it.isNotEmpty() }.forEach { seg ->
        base = "$base/$seg"
        out += base to seg
    }
    return out
}

@Composable
fun FolderPickerDialog(title: String, startDir: String, onDismiss: () -> Unit, onPick: (String) -> Unit) {
    val context = LocalContext.current
    val c = AdtTheme.colors
    val showHidden by Prefs.showHidden.collectAsState()
    var dir by remember { mutableStateOf(fpInitialDir(startDir)) }
    var folders by remember { mutableStateOf<List<FileItem>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var volumes by remember { mutableStateOf<List<StorageVolumeInfo>>(emptyList()) }
    var showNew by remember { mutableStateOf(false) }
    val crumbScroll = rememberScrollState()
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        volumes = try {
            FileRepo.volumes(context)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            emptyList()
        }
    }
    LaunchedEffect(dir, showHidden, reload) {
        folders = null
        error = null
        try {
            val list = withContext(Dispatchers.IO) {
                FileRepo.list(dir, showHidden = showHidden, sort = Prefs.sort.value, countChildren = false)
            }
            folders = list.filter { it.isDir }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            folders = emptyList()
            error = "Bu klasör okunamıyor"
        }
    }
    val crumbs = remember(dir, volumes) { fpCrumbs(dir, volumes) }
    LaunchedEffect(crumbs) {
        delay(60)
        crumbScroll.scrollTo(crumbScroll.maxValue)
    }
    val parent = remember(dir) { FileRepo.parentOf(dir) }

    AdtDialog(
        title = title,
        onDismiss = onDismiss,
        scroll = false,
        buttons = {
            DialogButtons(
                confirm = "Burayı seç",
                onConfirm = { onPick(dir) },
                onDismiss = onDismiss,
                extra = "Yeni klasör",
                onExtra = { showNew = true },
            )
        },
    ) {
        if (volumes.isNotEmpty()) {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                volumes.forEach { v ->
                    val root = v.path.trimEnd('/')
                    Chip(v.label, dir == root || dir.startsWith("$root/"), { dir = root })
                }
            }
            Spacer(Modifier.padding(top = 10.dp))
        }

        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconBtn(AdtIcons.Up, "Üst klasör", { parent?.let { dir = it } }, enabled = parent != null, size = 40.dp, iconSize = 20.dp)
            Row(
                Modifier.weight(1f).horizontalScroll(crumbScroll),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                crumbs.forEachIndexed { i, (p, label) ->
                    if (i > 0) AdtIcon(AdtIcons.ChevronRight, null, tint = c.faint, size = 14.dp)
                    val last = i == crumbs.lastIndex
                    Txt(
                        label,
                        if (last) AdtTheme.type.bodyStrong else AdtTheme.type.caption,
                        color = if (last) c.ink else c.muted,
                        maxLines = 1,
                        modifier = Modifier.press(label = label, onClick = { dir = p }).padding(horizontal = 4.dp, vertical = 8.dp),
                    )
                }
            }
        }
        Line()

        // Binlerce alt klasörlü yerlerde de akıcı: yalnızca görünen satırlar çizilir.
        LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(min = 280.dp, max = 420.dp)) {
            if (parent != null) {
                item(key = "..") { FpFolderRow("Üst klasör", AdtIcons.Up) { dir = parent } }
            }
            val list = folders
            when {
                list == null -> item(key = "yukleniyor") { LoadingBlock() }
                error != null -> item(key = "hata") {
                    Txt(error ?: "", AdtTheme.type.body, color = c.muted, modifier = Modifier.padding(vertical = 24.dp))
                }
                list.isEmpty() -> item(key = "bos") {
                    Txt("Alt klasör yok", AdtTheme.type.body, color = c.muted, modifier = Modifier.padding(vertical = 24.dp))
                }
                else -> items(list, key = { it.path }) { item -> FpFolderRow(item.name, AdtIcons.Folder) { dir = item.path } }
            }
        }
    }

    if (showNew) {
        InputDialog(
            title = "Yeni klasör",
            initial = "",
            placeholder = "Klasör adı",
            confirm = "Oluştur",
            onDismiss = { showNew = false },
            onConfirm = { name ->
                showNew = false
                val where = dir
                scope.launch {
                    withContext(Dispatchers.IO) { FileOps.mkdir(where, name) }
                        .onSuccess { dir = it; reload++ }
                        .onFailure { Toast.makeText(context, it.message ?: "Klasör oluşturulamadı", Toast.LENGTH_LONG).show() }
                }
            },
        )
    }
}

@Composable
private fun FpFolderRow(name: String, icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) {
    val c = AdtTheme.colors
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .press(label = name, onClick = onClick)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AdtIcon(icon, null, tint = if (icon == AdtIcons.Folder) c.accent else c.muted, size = 22.dp)
        Spacer(Modifier.width(14.dp))
        Txt(name, AdtTheme.type.body, modifier = Modifier.weight(1f), maxLines = 1)
    }
}

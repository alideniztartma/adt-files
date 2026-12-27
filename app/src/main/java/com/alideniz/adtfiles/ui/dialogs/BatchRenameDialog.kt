package com.alideniz.adtfiles.ui.dialogs

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.alideniz.adtfiles.core.BatchRename
import com.alideniz.adtfiles.core.RenameRule
import com.alideniz.adtfiles.core.Trees
import com.alideniz.adtfiles.ui.components.AdtDialog
import com.alideniz.adtfiles.ui.components.ChoiceChips
import com.alideniz.adtfiles.ui.components.DialogButtons
import com.alideniz.adtfiles.ui.components.FieldLabel
import com.alideniz.adtfiles.ui.components.TextInput
import com.alideniz.adtfiles.ui.components.ToggleRow
import com.alideniz.adtfiles.ui.components.Txt
import com.alideniz.adtfiles.ui.theme.AdtTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

private const val PREVIEW = 6

/** Seçilen öğelere toplu ad: ne olacağı yazarken aşağıda görünür. */
@Composable
fun BatchRenameDialog(paths: List<String>, onDismiss: () -> Unit, onConfirm: (List<Pair<File, String>>) -> Unit) {
    val c = AdtTheme.colors
    var mode by remember { mutableStateOf("number") }
    var base by remember { mutableStateOf("") }
    var start by remember { mutableStateOf("1") }
    var find by remember { mutableStateOf("") }
    var replace by remember { mutableStateOf("") }
    var prefix by remember { mutableStateOf("") }
    var suffix by remember { mutableStateOf("") }
    var case by remember { mutableStateOf(RenameRule.Case.KEEP) }
    var keepName by remember { mutableStateOf(false) }

    val files = remember(paths) { paths.map { File(it) } }
    var kinds by remember { mutableStateOf<List<Pair<String, Boolean>>?>(null) }
    /** Klasör → orada adı değişmeyecek öğeler. */
    var others by remember { mutableStateOf<Map<String?, List<String>>>(emptyMap()) }
    LaunchedEffect(paths) {
        withContext(Dispatchers.IO) {
            val k = files.map { it.name to Trees.isRealDir(it) }
            val o = files.groupBy { it.parent }.mapValues { (dir, inDir) ->
                val mine = inDir.mapTo(HashSet()) { it.name }
                dir?.let { File(it).list() }.orEmpty().filterNot { it in mine }
            }
            others = o
            kinds = k
        }
    }

    val rule = when (mode) {
        "number" -> RenameRule(base = if (keepName) "" else base.trim(), number = true, start = start.toIntOrNull() ?: 1)
        "replace" -> RenameRule(find = find, replace = replace)
        "add" -> RenameRule(prefix = prefix, suffix = suffix)
        else -> RenameRule(case = case)
    }
    val names = remember(kinds, rule) { kinds?.let { BatchRename.plan(it, rule) } }
    val problem = remember(names, others) {
        names?.let { n ->
            files.indices.groupBy { files[it].parent }.entries.firstNotNullOfOrNull { (dir, idx) -> BatchRename.problem(idx.map { n[it] }, others[dir].orEmpty()) }
        }
    }
    val changed = names?.indices?.count { names[it] != files[it].name } ?: 0
    val ready = problem == null && changed > 0 && !(mode == "number" && !keepName && base.isBlank())

    AdtDialog(
        title = "Toplu ad değiştir",
        onDismiss = onDismiss,
        buttons = {
            DialogButtons(
                if (changed > 0) "$changed adı değiştir" else "Değiştir",
                { names?.let { n -> onConfirm(files.indices.map { files[it] to n[it] }) } },
                onDismiss = onDismiss, confirmEnabled = ready,
            )
        },
    ) {
        ChoiceChips(
            listOf("number" to "Numarala", "replace" to "Bul, değiştir", "add" to "Başına, sonuna ekle", "case" to "Büyük, küçük harf"),
            mode, { mode = it },
        )
        when (mode) {
            "number" -> {
                ToggleRow("Eski ad kalsın", keepName, { keepName = it }, subtitle = "Sonuna yalnızca numara eklenir")
                if (!keepName) {
                    FieldLabel("Yeni ad")
                    TextInput(base, { base = it }, "Tatil", style = AdtTheme.type.body)
                }
                FieldLabel("İlk numara")
                TextInput(start, { v -> start = v.filter { it.isDigit() }.take(6) }, "1", style = AdtTheme.type.body, keyboardType = KeyboardType.Number)
            }
            "replace" -> {
                FieldLabel("Bul")
                TextInput(find, { find = it }, "eski", style = AdtTheme.type.body)
                FieldLabel("Yerine yaz")
                TextInput(replace, { replace = it }, "boş bırakırsan silinir", style = AdtTheme.type.body)
            }
            "add" -> {
                FieldLabel("Başına ekle")
                TextInput(prefix, { prefix = it }, "2026 ", style = AdtTheme.type.body)
                FieldLabel("Sonuna ekle")
                TextInput(suffix, { suffix = it }, " - son", style = AdtTheme.type.body)
            }
            else -> {
                Spacer(Modifier.height(12.dp))
                ChoiceChips(listOf(RenameRule.Case.LOWER to "küçük harf", RenameRule.Case.UPPER to "BÜYÜK HARF"), case, { case = it })
            }
        }
        FieldLabel("Sonuç")
        Column(
            Modifier.fillMaxWidth().clip(AdtTheme.shape).background(c.surface).padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            val n = names
            if (n == null) Txt("Hazırlanıyor…", AdtTheme.type.caption, color = c.muted)
            else {
                n.indices.take(PREVIEW).forEach { i ->
                    Column {
                        Txt(files[i].name, AdtTheme.type.caption, color = c.muted, maxLines = 1)
                        Txt(n[i], AdtTheme.type.bodyStrong, color = if (n[i] == files[i].name) c.ink else c.accentText, maxLines = 1)
                    }
                }
                if (n.size > PREVIEW) Txt("ve ${n.size - PREVIEW} öğe daha", AdtTheme.type.caption, color = c.muted)
            }
        }
        if (problem != null) {
            Row(Modifier.padding(top = 10.dp)) { Txt(problem, AdtTheme.type.bodyStrong) }
        }
        Spacer(Modifier.height(4.dp))
    }
}

/** Dosyayı parçalama: hazır boylar ya da elle MB. */
@Composable
fun SplitFileDialog(file: File, onDismiss: () -> Unit, onConfirm: (Long) -> Unit) {
    val c = AdtTheme.colors
    val mb = 1024L * 1024
    var choice by remember { mutableStateOf(100L) }
    var custom by remember { mutableStateOf("") }
    val size = remember(file) { file.length() }
    val part = (if (choice == 0L) custom.toLongOrNull() ?: 0L else choice) * mb
    val count = if (part > 0) (size + part - 1) / part else 0L
    val ok = part in 1 until size && count <= com.alideniz.adtfiles.ops.SplitJoin.MAX_PARTS
    AdtDialog(
        title = "Dosyayı böl",
        onDismiss = onDismiss,
        buttons = { DialogButtons("Böl", { onConfirm(part) }, onDismiss = onDismiss, confirmEnabled = ok) },
    ) {
        Txt("${file.name} · ${com.alideniz.adtfiles.data.FileRepo.formatSize(size)}", AdtTheme.type.body, color = c.muted, maxLines = 2)
        FieldLabel("Parça boyutu")
        ChoiceChips(listOf(8L to "8 MB", 25L to "25 MB", 100L to "100 MB", 700L to "700 MB", 2000L to "2 GB", 0L to "Elle"), choice, { choice = it })
        if (choice == 0L) {
            Spacer(Modifier.height(10.dp))
            TextInput(custom, { v -> custom = v.filter { it.isDigit() }.take(6) }, "MB", style = AdtTheme.type.body, keyboardType = KeyboardType.Number)
        }
        Spacer(Modifier.height(12.dp))
        Txt(
            when {
                part <= 0 -> "Boyutu yaz."
                part >= size -> "Dosya zaten bundan küçük."
                !ok -> "$count parça olurdu, bu çok fazla. Daha büyük bir boyut seç."
                else -> "$count parça olacak: ${file.name}.001, .002… Asıl dosya yerinde kalır. Birleştirmek için parçalardan birinin menüsünden “Parçaları birleştir”i seç."
            },
            AdtTheme.type.caption, color = c.muted,
        )
    }
}

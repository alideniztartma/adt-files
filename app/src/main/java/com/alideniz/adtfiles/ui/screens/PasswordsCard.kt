package com.alideniz.adtfiles.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import com.alideniz.adtfiles.data.PasswordBook
import com.alideniz.adtfiles.ui.components.CardRow
import com.alideniz.adtfiles.ui.components.ConfirmDialog
import com.alideniz.adtfiles.ui.components.GroupCard
import com.alideniz.adtfiles.ui.components.GroupLabel
import com.alideniz.adtfiles.ui.components.IconBtn
import com.alideniz.adtfiles.ui.components.InputDialog
import com.alideniz.adtfiles.ui.icons.AdtIcons
import com.alideniz.adtfiles.ui.theme.AdtTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Ayarlar → Arşivler: kayıtlı şifreler. Yalnızca kullanıcının eklediği durur; gösterilirken baştan ikisi görünür. */
@Composable
fun PasswordsCard() {
    val c = AdtTheme.colors
    val scope = rememberCoroutineScope()
    val saved by PasswordBook.saved.collectAsState()
    var adding by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf<String?>(null) }
    GroupLabel("Kayıtlı şifreler")
    GroupCard {
        CardRow(
            "Şifre ekle", { adding = true }, icon = AdtIcons.Key,
            subtitle = "Şifreli arşiv açılırken sormadan önce bunlar denenir. Telefonda şifrelenmiş saklanır.",
        )
        saved.forEach { p ->
            CardRow(masked(p), { removing = p }, icon = AdtIcons.Lock) {
                IconBtn(AdtIcons.Close, "Sil", { removing = p }, tint = c.muted, iconSize = 18.dp)
            }
        }
    }
    if (adding) {
        InputDialog(
            title = "Şifre ekle", initial = "", placeholder = "Şifre", confirm = "Ekle", password = true,
            onDismiss = { adding = false },
            onConfirm = { v -> adding = false; scope.launch(Dispatchers.IO) { PasswordBook.add(v) } },
        )
    }
    removing?.let { p ->
        ConfirmDialog(
            "Şifre silinsin mi?", "${masked(p)} listeden silinecek. Arşivlerine bir şey olmaz.", "Sil",
            onDismiss = { removing = null },
            onConfirm = { removing = null; scope.launch(Dispatchers.IO) { PasswordBook.remove(p) } },
        )
    }
}

private fun masked(p: String): String = p.take(if (p.length > 4) 2 else 1) + "•".repeat((p.length - 1).coerceIn(3, 8))

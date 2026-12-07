package com.alideniz.adtfiles.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.alideniz.adtfiles.ui.components.Btn
import com.alideniz.adtfiles.ui.components.BtnStyle
import com.alideniz.adtfiles.ui.components.Line
import com.alideniz.adtfiles.ui.components.Txt
import com.alideniz.adtfiles.ui.icons.AdtIcon
import com.alideniz.adtfiles.ui.icons.AdtIcons
import com.alideniz.adtfiles.ui.theme.AdtTheme

/** Tüm dosyalara erişim izni yokken gösterilen karşılama ekranı. */
@Composable
fun AccessPermissionScreen(onGrant: () -> Unit) {
    val c = AdtTheme.colors
    Column(
        Modifier
            .fillMaxSize()
            .background(c.paper)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 24.dp),
    ) {
        Spacer(Modifier.height(28.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Txt("ADT FILES", AdtTheme.type.title, maxLines = 1)
            Spacer(Modifier.width(8.dp))
            Box(Modifier.size(9.dp).clip(CircleShape).background(c.accent))
        }
        Spacer(Modifier.weight(1f))
        Txt("Tüm\ndosyalarına\nerişim.", AdtTheme.type.hero)
        Spacer(Modifier.height(18.dp))
        Txt(
            "ADT Files bir dosya yöneticisi ve arşivleyici. Klasörlerini gezmek, arşivleri açmak ve " +
                "oluşturmak için tüm dosyalara erişim izni gerekiyor. Hiçbir dosya cihazından dışarı gönderilmez.",
            AdtTheme.type.body, color = c.muted,
        )
        Spacer(Modifier.height(24.dp))
        PermissionPoint(AdtIcons.Folder, "Tüm klasörleri gez, kopyala, taşı")
        PermissionPoint(AdtIcons.Archive, "7z, zip, rar ve daha fazlasını aç")
        PermissionPoint(AdtIcons.Compress, "Arşiv oluştur, şifrele, parçalara böl")
        Spacer(Modifier.height(28.dp))
        Btn("İzin ver", onGrant, Modifier.fillMaxWidth(), icon = AdtIcons.Key, style = BtnStyle.ACCENT, height = 56.dp)
        Spacer(Modifier.height(12.dp))
        Txt(
            "Açılan ayar ekranında “ADT Files” için izni aç, sonra geri dön.",
            AdtTheme.type.caption, color = c.faint,
        )
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun PermissionPoint(icon: ImageVector, text: String) {
    val c = AdtTheme.colors
    Column {
        Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            AdtIcon(icon, null, tint = c.accent, size = 22.dp)
            Spacer(Modifier.width(14.dp))
            Txt(text, AdtTheme.type.bodyStrong, maxLines = 1)
        }
        Line()
    }
}

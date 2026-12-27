package com.alideniz.adtfiles.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.alideniz.adtfiles.core.TR_LOCALE
import com.alideniz.adtfiles.ui.icons.AdtIcon
import com.alideniz.adtfiles.ui.icons.AdtIcons
import com.alideniz.adtfiles.ui.theme.AdtTheme

/*
 * ADT Music'in kart dili: vurgu renginde küçük başlık, altında yumuşak köşeli yüzey kart,
 * içinde vurgu tonlu simge kutularıyla satırlar.
 */

/** Kartın üstündeki küçük, vurgu renkli başlık. [action] sağda duran küçük yazı düğmesi. */
@Composable
fun GroupLabel(text: String, modifier: Modifier = Modifier, action: String? = null, onAction: (() -> Unit)? = null, top: Dp = 22.dp) {
    val c = AdtTheme.colors
    Row(
        modifier.fillMaxWidth().padding(start = 28.dp, end = 20.dp, top = top, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Txt(text.uppercase(TR_LOCALE), AdtTheme.type.label, color = c.accentText, modifier = Modifier.weight(1f).semantics { heading() }, maxLines = 1)
        if (action != null && onAction != null) {
            Txt(
                action.uppercase(TR_LOCALE), AdtTheme.type.label, color = c.muted, maxLines = 1,
                modifier = Modifier.press(label = action, onClick = onAction).padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }
    }
}

/** Yuvarlak köşeli yüzey kart. Satırlar altlarına çizgi çizer; en alttaki çizgi kartın kenarında gizlenir. */
@Composable
fun GroupCard(modifier: Modifier = Modifier, side: Dp = 16.dp, content: @Composable ColumnScope.() -> Unit) {
    Box(modifier.padding(horizontal = side).fillMaxWidth().clip(AdtTheme.cardShape).background(AdtTheme.colors.surface)) {
        Column(
            Modifier.fillMaxWidth().layout { m, k ->
                val b = m.measure(k)
                layout(b.width, (b.height - 1.dp.roundToPx()).coerceAtLeast(0)) { b.place(0, 0) }
            },
            content = content,
        )
    }
}

/** Kart içi ayraç: yazının hizasından başlar. */
@Composable
fun CardLine(start: Dp = 16.dp) = Line(Modifier.padding(start = start))

/** Vurgu tonlu kutu içinde simge. */
@Composable
fun AccentIcon(icon: ImageVector, size: Dp = 38.dp, tint: Color = AdtTheme.colors.accentText) {
    Box(
        Modifier.size(size).clip(AdtTheme.smallShape).background(AdtTheme.colors.accentSoft),
        contentAlignment = Alignment.Center,
    ) { AdtIcon(icon, null, tint = tint, size = size * 0.52f) }
}

/** Karttaki gezinme satırı: simge, başlık, açıklama, sağda [trailing] ya da ok. */
@Composable
fun CardRow(
    title: String,
    onClick: () -> Unit,
    icon: ImageVector? = null,
    subtitle: String? = null,
    selected: Boolean = false,
    enabled: Boolean = true,
    onLongClick: (() -> Unit)? = null,
    line: Boolean = true,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    val c = AdtTheme.colors
    Column {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .background(if (selected) c.accent.copy(alpha = 0.10f) else Color.Transparent)
                .pressRow(enabled = enabled, label = title, onLongClick = onLongClick, onClick = onClick)
                .padding(horizontal = 14.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (icon != null) {
                AccentIcon(icon)
                Spacer(Modifier.width(14.dp))
            } else Spacer(Modifier.width(2.dp))
            Column(Modifier.weight(1f)) {
                Txt(title, AdtTheme.type.bodyStrong, color = if (enabled) c.ink else c.faint, maxLines = 1)
                if (!subtitle.isNullOrEmpty()) Txt(subtitle, AdtTheme.type.caption, color = c.muted, maxLines = 2)
            }
            Spacer(Modifier.width(8.dp))
            if (trailing != null) trailing() else AdtIcon(AdtIcons.ChevronRight, null, tint = c.faint, size = 18.dp)
        }
        if (line) CardLine(if (icon != null) 66.dp else 16.dp)
    }
}

/** Karttaki açma/kapama satırı. */
@Composable
fun CardSwitch(title: String, checked: Boolean, onChange: (Boolean) -> Unit, subtitle: String? = null) {
    val c = AdtTheme.colors
    Column {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .pressRow(role = Role.Switch, toggled = checked, onClick = { onChange(!checked) })
                .padding(horizontal = 16.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Txt(title, AdtTheme.type.bodyStrong)
                if (subtitle != null) Txt(subtitle, AdtTheme.type.caption, color = c.muted)
            }
            Toggle(checked, onChange, Modifier.clearAndSetSemantics {}) // satırın kendisi zaten anahtar
        }
        CardLine()
    }
}

/** Kartta başlık + çipler. */
@Composable
fun <T> CardChoice(title: String, options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit, subtitle: String? = null) {
    Column {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
            Txt(title, AdtTheme.type.bodyStrong)
            if (subtitle != null) Txt(subtitle, AdtTheme.type.caption, color = AdtTheme.colors.muted)
            Spacer(Modifier.height(10.dp))
            ChoiceChips(options, selected, onSelect)
        }
        CardLine()
    }
}

/** Sık açılan yer: üstte simge ve [count], altta ad. */
@Composable
fun CountTile(icon: ImageVector, label: String, count: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val c = AdtTheme.colors
    Column(
        modifier
            .clip(AdtTheme.cardShape)
            .background(c.surface)
            .press(label = label, onClick = onClick)
            .padding(12.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            AccentIcon(icon, 32.dp)
            Spacer(Modifier.weight(1f))
            Txt(count, AdtTheme.type.title, maxLines = 1)
        }
        Spacer(Modifier.height(10.dp))
        Txt(label, AdtTheme.type.caption, maxLines = 1)
    }
}

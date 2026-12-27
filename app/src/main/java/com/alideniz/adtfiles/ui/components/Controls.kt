package com.alideniz.adtfiles.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.alideniz.adtfiles.ui.icons.AdtIcon
import com.alideniz.adtfiles.ui.icons.AdtIcons
import com.alideniz.adtfiles.ui.theme.AdtTheme
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation

@Composable
fun AdtSlider(
    value: Float,
    onChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    range: ClosedFloatingPointRange<Float> = 0f..1f,
    centered: Boolean = false,
    enabled: Boolean = true,
) {
    val c = AdtTheme.colors
    val f = ((value - range.start) / (range.endInclusive - range.start)).coerceIn(0f, 1f)
    val change by rememberUpdatedState(onChange)
    fun toValue(fr: Float) = range.start + fr.coerceIn(0f, 1f) * (range.endInclusive - range.start)
    BoxWithConstraints(
        modifier
            .fillMaxWidth()
            .height(32.dp)
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                detectTapGestures { o -> change(toValue(o.x / size.width)) }
            }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                detectHorizontalDragGestures { ch, _ -> change(toValue(ch.position.x / size.width)) }
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        val w = maxWidth
        val color = if (enabled) c.ink else c.faint
        Box(Modifier.fillMaxWidth().height(2.dp).background(c.line))
        if (centered) {
            val start = minOf(f, 0.5f)
            val len = kotlin.math.abs(f - 0.5f)
            Box(Modifier.offset(x = w * start).width(w * len).height(4.dp).background(if (enabled) c.accent else c.faint))
            Box(Modifier.offset(x = w * 0.5f - 0.5.dp).width(1.dp).height(12.dp).background(c.faint))
        } else {
            Box(Modifier.fillMaxWidth(f).height(4.dp).background(if (enabled) c.accent else c.faint))
        }
        Box(Modifier.offset(x = w * f - 8.dp).size(16.dp).background(color))
    }
}

@Composable
fun Toggle(checked: Boolean, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    val c = AdtTheme.colors
    val shape = AdtTheme.pillShape
    val on by animateFloatAsState(if (checked) 1f else 0f, spring(dampingRatio = 0.75f, stiffness = 700f), label = "toggle")
    val bg by androidx.compose.animation.animateColorAsState(if (checked) c.accent else c.line, tween(180), label = "toggleBg")
    val knob by androidx.compose.animation.animateColorAsState(
        if (checked) c.onAccent else if (c.isDark) c.muted else c.paper, tween(180), label = "toggleKnob",
    )
    Box(
        modifier
            .size(width = 48.dp, height = 28.dp)
            .clip(shape)
            .background(bg)
            // Kapalı anahtar kart zemininde de seçilebilsin
            .border(1.dp, if (checked) Color.Transparent else c.faint.copy(alpha = 0.5f), shape)
            .press(role = androidx.compose.ui.semantics.Role.Switch, toggled = checked, onClick = { onChange(!checked) })
            .padding(4.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(Modifier.graphicsLayer { translationX = on.coerceIn(-0.1f, 1.1f) * 20.dp.toPx() }.size(20.dp).clip(shape).background(knob))
    }
}

@Composable
fun TextInput(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    style: TextStyle = AdtTheme.type.title,
    onSubmit: (() -> Unit)? = null,
    focusRequester: FocusRequester? = null,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    password: Boolean = false,
    keyboardType: KeyboardType = KeyboardType.Text,
) {
    val c = AdtTheme.colors
    var focused by remember { mutableStateOf(false) }
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 54.dp)
            .clip(AdtTheme.shape)
            .background(c.surface)
            .border(1.5.dp, if (focused) c.accent else Color.Transparent, AdtTheme.shape)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leading != null) {
            leading()
            Spacer(Modifier.width(12.dp))
        }
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (value.isEmpty()) Txt(placeholder, style, color = c.faint, maxLines = 1)
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                textStyle = style.copy(color = c.ink),
                cursorBrush = SolidColor(c.accent),
                keyboardOptions = KeyboardOptions(
                    imeAction = if (onSubmit != null) ImeAction.Search else ImeAction.Done,
                    keyboardType = if (password) KeyboardType.Password else keyboardType,
                    autoCorrectEnabled = false,
                ),
                visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
                keyboardActions = KeyboardActions(onSearch = { onSubmit?.invoke() }, onDone = { onSubmit?.invoke() }),
                modifier = Modifier
                    .fillMaxWidth()
                    .onFocusChanged { focused = it.isFocused }
                    .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier),
            )
        }
        if (trailing != null) trailing()
    }
}

// ============================================================ liste içi arama

private val COMBINING_MARKS = Regex("\\p{Mn}+")
private val TR_LOWER = java.util.Locale.forLanguageTag("tr")

/** Türkçe harfleri ve aksanları sadeleştirir: "Aşk Şarkısı" → "ask sarkisi". */
fun foldForSearch(s: String): String {
    // Çoğu dosya adı düz ASCII'dir: aramada on binlerce ad için pahalı yola girme.
    if (s.all { it.code < 0x80 }) return s.lowercase(java.util.Locale.ROOT)
    val lower = s.lowercase(TR_LOWER)
        .replace('ı', 'i').replace('ş', 's').replace('ğ', 'g')
        .replace('ü', 'u').replace('ö', 'o').replace('ç', 'c')
    return java.text.Normalizer.normalize(lower, java.text.Normalizer.Form.NFD)
        .replace(COMBINING_MARKS, "")
}

fun queryWords(query: String): List<String> =
    foldForSearch(query).split(' ').map { it.trim() }.filter { it.isNotEmpty() }

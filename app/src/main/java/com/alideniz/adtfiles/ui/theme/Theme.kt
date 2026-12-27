package com.alideniz.adtfiles.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.alideniz.adtfiles.R

/**
 * ADT tasarım dili — Minimal.
 * Kırık beyaz kâğıt, mürekkep siyahı, tek bir vurgu rengi; yumuşak köşeli kartlar
 * (Ayarlar'dan keskin yapılabilir), büyük ve sıkışık başlıklar. ADT Files: vurgu rengi yeşil (Ayarlar'dan değiştirilebilir).
 */

val AdtGreen = Color(0xFF18B36B)
val AdtOrange = Color(0xFFFF5A1F)

@Immutable
data class AdtColors(
    val paper: Color,
    val surface: Color,
    val ink: Color,
    val muted: Color,
    val faint: Color,
    val line: Color,
    val accent: Color,
    val onAccent: Color,
    val isDark: Boolean,
) {
    /** Kartlardaki vurgu tonlu simge kutusunun zemini. */
    val accentSoft: Color = accent.copy(alpha = 0.14f).compositeOver(surface)
    /** Kâğıt, kart ve [accentSoft] üzerinde yazı olarak vurgu rengi: ton korunur, okunacak kadar koyulaşır/açılır. */
    val accentText: Color = readable(accent, accentSoft)
    /** Mürekkep zeminli şeritlerde (yapıştır, "bitti") vurgu yazısı. */
    val accentOnInk: Color = readable(accent, ink)
}

/** WCAG karşıtlık oranı. */
fun contrast(a: Color, b: Color): Float {
    val la = a.luminance() + 0.05f
    val lb = b.luminance() + 0.05f
    return if (la > lb) la / lb else lb / la
}

/** [c]'yi [bg] üzerinde en az 4,5:1 olana dek siyaha ya da beyaza yaklaştırır. */
private fun readable(c: Color, bg: Color): Color {
    val toward = if (bg.luminance() > 0.18f) Color.Black else Color.White
    var i = 0
    while (i < 20) {
        val x = lerp(c, toward, i / 20f)
        if (contrast(x, bg) >= 4.5f) return x
        i++
    }
    return toward
}

/** Vurgu zemini üzerindeki yazı: kırık beyaz yeterince okunmuyorsa mürekkep. */
private fun onAccentOf(accent: Color): Color {
    val paper = Color(0xFFF4F2EE)
    return if (contrast(paper, accent) >= 3f) paper else Color(0xFF111111)
}

fun lightAdtColors(accent: Color = AdtGreen) = AdtColors(
    paper = Color(0xFFF4F2EE),
    surface = Color(0xFFEAE7E1),
    ink = Color(0xFF111111),
    muted = Color(0xFF555555),
    faint = Color(0xFF706D66),
    line = Color(0xFFD6D2CA),
    accent = accent,
    onAccent = onAccentOf(accent),
    isDark = false,
)

fun darkAdtColors(accent: Color = AdtGreen, pureBlack: Boolean = false) = AdtColors(
    paper = if (pureBlack) Color.Black else Color(0xFF0F0F0F),
    surface = if (pureBlack) Color(0xFF121212) else Color(0xFF1B1B1B),
    ink = Color(0xFFF4F2EE),
    muted = Color(0xFFA6A39C),
    faint = Color(0xFF8B8881),
    line = Color(0xFF2C2C2C),
    accent = accent,
    onAccent = onAccentOf(accent),
    isDark = true,
)

val Archivo = FontFamily(
    Font(R.font.archivo_regular, FontWeight.Normal),
    Font(R.font.archivo_medium, FontWeight.Medium),
    Font(R.font.archivo_bold, FontWeight.Bold),
    Font(R.font.archivo_extrabold, FontWeight.ExtraBold),
)

@Immutable
data class AdtType(
    val hero: TextStyle,
    val display: TextStyle,
    val headline: TextStyle,
    val title: TextStyle,
    val body: TextStyle,
    val bodyStrong: TextStyle,
    val caption: TextStyle,
    val label: TextStyle,
)

fun adtType(scale: Float = 1f): AdtType = AdtType(
    hero = TextStyle(fontFamily = Archivo, fontWeight = FontWeight.ExtraBold, fontSize = 52.sp * scale, lineHeight = 48.sp * scale, letterSpacing = (-0.035).em),
    display = TextStyle(fontFamily = Archivo, fontWeight = FontWeight.ExtraBold, fontSize = 38.sp * scale, lineHeight = 38.sp * scale, letterSpacing = (-0.03).em),
    headline = TextStyle(fontFamily = Archivo, fontWeight = FontWeight.ExtraBold, fontSize = 26.sp * scale, lineHeight = 28.sp * scale, letterSpacing = (-0.02).em),
    title = TextStyle(fontFamily = Archivo, fontWeight = FontWeight.Bold, fontSize = 17.sp * scale, lineHeight = 21.sp * scale, letterSpacing = (-0.01).em),
    body = TextStyle(fontFamily = Archivo, fontWeight = FontWeight.Normal, fontSize = 15.sp * scale, lineHeight = 20.sp * scale),
    bodyStrong = TextStyle(fontFamily = Archivo, fontWeight = FontWeight.Bold, fontSize = 15.sp * scale, lineHeight = 20.sp * scale),
    caption = TextStyle(fontFamily = Archivo, fontWeight = FontWeight.Medium, fontSize = 13.sp * scale, lineHeight = 17.sp * scale),
    label = TextStyle(fontFamily = Archivo, fontWeight = FontWeight.Bold, fontSize = 12.sp * scale, lineHeight = 15.sp * scale, letterSpacing = 0.1.em),
)

val LocalAdtColors = staticCompositionLocalOf { lightAdtColors() }
val LocalAdtType = staticCompositionLocalOf { adtType() }
val LocalAdtShape = staticCompositionLocalOf<Shape> { RectangleShape }
val LocalAdtCorner = staticCompositionLocalOf { 0.dp }
/** Animasyonlar azaltıldıysa true. */
val LocalReduceMotion = staticCompositionLocalOf { false }

object AdtTheme {
    val colors: AdtColors @Composable get() = LocalAdtColors.current
    val type: AdtType @Composable get() = LocalAdtType.current
    /** Kapak, düğme ve kutuların köşe şekli (Keskin / Yumuşak / Yuvarlak). */
    val shape: Shape @Composable get() = LocalAdtShape.current
    val corner: Dp @Composable get() = LocalAdtCorner.current
    /** Küçük kutular, rozetler: aynı oranda daha dar köşe. */
    val smallShape: Shape @Composable get() = LocalAdtCorner.current.let { if (it <= 0.dp) RectangleShape else RoundedCornerShape(it * 0.6f) }
    /** Kartlar, paneller, öne çıkan düğmeler: daha geniş köşe. */
    val cardShape: Shape @Composable get() = LocalAdtCorner.current.let { if (it <= 0.dp) RectangleShape else RoundedCornerShape(it * 1.5f) }
    /** Hap biçimi (ilerleme çubuğu, küçük noktalar); köşeler keskinse köşeli. */
    val pillShape: Shape @Composable get() = if (LocalAdtCorner.current <= 0.dp) RectangleShape else CircleShape
    val reduceMotion: Boolean @Composable get() = LocalReduceMotion.current
}

@Composable
fun AdtTheme(
    themeMode: String,
    accent: Color,
    pureBlack: Boolean = false,
    corner: Dp = 0.dp,
    fontScale: Float = 1f,
    reduceMotion: Boolean = false,
    content: @Composable () -> Unit,
) {
    val dark = when (themeMode) {
        "dark" -> true
        "light" -> false
        else -> isSystemInDarkTheme()
    }
    // Not: vurgu rengi bilerek animasyonsuz değişir; tüm arayüzün her karede
    // yeniden çizilmesini önler (akıcılık için).
    val colors = remember(dark, accent, pureBlack) {
        if (dark) darkAdtColors(accent, pureBlack) else lightAdtColors(accent)
    }
    val type = remember(fontScale) { adtType(fontScale) }
    val shape = remember(corner) { if (corner <= 0.dp) RectangleShape else RoundedCornerShape(corner) }
    val selection = remember(colors) {
        TextSelectionColors(handleColor = colors.accent, backgroundColor = colors.accent.copy(alpha = 0.3f))
    }
    CompositionLocalProvider(
        LocalAdtColors provides colors,
        LocalAdtType provides type,
        LocalAdtShape provides shape,
        LocalAdtCorner provides corner,
        LocalReduceMotion provides reduceMotion,
        LocalTextSelectionColors provides selection,
        content = content,
    )
}

/** Vurgu rengini kâğıt rengiyle karıştırarak hafif bir zemin tonu üretir. */
fun AdtColors.tint(amount: Float): Color = accent.copy(alpha = amount).compositeOver(paper)

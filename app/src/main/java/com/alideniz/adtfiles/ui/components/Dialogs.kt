package com.alideniz.adtfiles.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import kotlinx.coroutines.launch
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.alideniz.adtfiles.core.TR_LOCALE
import com.alideniz.adtfiles.ui.icons.AdtIcon
import com.alideniz.adtfiles.ui.theme.AdtTheme

/*
 * ADT diyalog ve alt sayfa (sheet) temelleri. Material yok; hepsi elle çizilir.
 * Tüm ekranlar ve diyaloglar bu parçaları kullanır ki görünüm tutarlı kalsın.
 */

/**
 * Ortada açılan kutu. [title] büyük başlık, [content] gövde (kaydırılabilir),
 * [buttons] alttaki düğme satırı (genelde [DialogButtons]).
 */
@Composable
fun AdtDialog(
    title: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    dismissOnOutside: Boolean = true,
    buttons: (@Composable () -> Unit)? = null,
    /** false: içerik kendi kaydırmasını yapar (uzun listeler için LazyColumn). */
    scroll: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    val c = AdtTheme.colors
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnClickOutside = dismissOnOutside,
            decorFitsSystemWindows = false,
        ),
    ) {
        Box(Modifier.fillMaxSize().imePadding().padding(20.dp), contentAlignment = Alignment.Center) {
            Column(
                modifier
                    .widthIn(max = 520.dp)
                    .fillMaxWidth()
                    .clip(AdtTheme.cardShape)
                    .background(c.paper)
                    .border(1.dp, c.line, AdtTheme.cardShape)
                    .padding(top = 22.dp, bottom = 14.dp),
            ) {
                Txt(title, AdtTheme.type.headline, modifier = Modifier.padding(horizontal = 20.dp), maxLines = 2)
                Spacer(Modifier.height(14.dp))
                Column(
                    Modifier
                        .weight(1f, fill = false)
                        .then(if (scroll) Modifier.verticalScroll(rememberScrollState()) else Modifier)
                        .padding(horizontal = 20.dp),
                    content = content,
                )
                if (buttons != null) {
                    Spacer(Modifier.height(12.dp))
                    Box(Modifier.padding(horizontal = 12.dp)) { buttons() }
                }
            }
        }
    }
}

/** Diyalog altındaki sağa yaslı düğmeler: [dismiss] yazı düğmesi, [confirm] dolu düğme. */
@Composable
fun DialogButtons(
    confirm: String,
    onConfirm: () -> Unit,
    dismiss: String? = "Vazgeç",
    onDismiss: (() -> Unit)? = null,
    confirmEnabled: Boolean = true,
    extra: String? = null,
    onExtra: (() -> Unit)? = null,
) {
    val c = AdtTheme.colors
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (extra != null && onExtra != null) {
            TextBtn(extra, onExtra, color = c.muted)
        }
        Spacer(Modifier.weight(1f))
        if (dismiss != null && onDismiss != null) TextBtn(dismiss, onDismiss, color = c.muted)
        Spacer(Modifier.width(6.dp))
        Box(Modifier.then(if (confirmEnabled) Modifier else Modifier.background(Color.Transparent))) {
            if (confirmEnabled) Btn(confirm, onConfirm, style = BtnStyle.ACCENT, height = 44.dp)
            else Btn(confirm, {}, style = BtnStyle.OUTLINE, height = 44.dp)
        }
    }
}

/** Sade, büyük harfli yazı düğmesi. */
@Composable
fun TextBtn(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, color: Color = AdtTheme.colors.ink) {
    Txt(
        text.uppercase(TR_LOCALE), AdtTheme.type.label, color = color, maxLines = 1,
        modifier = modifier.press(label = text, onClick = onClick).padding(horizontal = 12.dp, vertical = 12.dp),
    )
}

/**
 * Alttan kayarak açılan sayfa. Kök ekranın en üst katmanında çizilmelidir
 * (ekranın içinde bir Box'ın son çocuğu olarak). Geri tuşu kapatır.
 */
@Composable
fun AdtSheet(
    visible: Boolean,
    onDismiss: () -> Unit,
    title: String? = null,
    subtitle: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val c = AdtTheme.colors
    val state = remember { MutableTransitionState(false) }
    state.targetState = visible
    if (!state.currentState && !state.targetState && state.isIdle) return
    if (visible) BackHandler(onBack = onDismiss)
    val reduce = AdtTheme.reduceMotion
    val r = AdtTheme.corner * 1.7f
    val shape = if (r <= 0.dp) RectangleShape else RoundedCornerShape(topStart = r, topEnd = r)
    // Panel parmakla aşağı çekilerek de kapanır
    val pulled = remember { Animatable(0f) }
    var height by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val dismiss by rememberUpdatedState(onDismiss)
    LaunchedEffect(visible) { if (visible) pulled.snapTo(0f) }
    fun pull(dy: Float) { scope.launch { pulled.snapTo((pulled.value + dy).coerceAtLeast(0f)) } }
    fun release(velocity: Float) {
        if (pulled.value > height * 0.3f || (velocity > 1800f && pulled.value > 0f)) dismiss()
        else scope.launch { pulled.animateTo(0f, spring(stiffness = 600f)) }
    }
    // İçindeki liste en üstteyken aşağı çekmek paneli indirir
    val nested = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (pulled.value <= 0f || available.y >= 0f || source != NestedScrollSource.UserInput) return Offset.Zero
                val used = available.y.coerceAtLeast(-pulled.value)
                pull(used)
                return Offset(0f, used)
            }

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (available.y <= 0f || source != NestedScrollSource.UserInput) return Offset.Zero
                pull(available.y)
                return Offset(0f, available.y)
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (pulled.value <= 0f) return Velocity.Zero
                release(available.y)
                return available
            }
        }
    }
    Box(Modifier.fillMaxSize()) {
        AnimatedVisibility(state, enter = fadeIn(tween(160)), exit = fadeOut(tween(160))) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.45f))
                    .clickable(remember { MutableInteractionSource() }, indication = null, onClick = onDismiss),
            )
        }
        AnimatedVisibility(
            state,
            modifier = Modifier.align(Alignment.BottomCenter),
            enter = if (reduce) fadeIn(tween(120)) else slideInVertically(spring(dampingRatio = 0.92f, stiffness = 380f)) { it },
            exit = if (reduce) fadeOut(tween(120)) else slideOutVertically(tween(200, easing = FastOutLinearInEasing)) { it },
        ) {
            Column(
                Modifier
                    // Yatayda ve tablette panel boydan boya uzamaz
                    .widthIn(max = 640.dp)
                    .fillMaxWidth()
                    .heightIn(max = (LocalConfiguration.current.screenHeightDp * 0.88f).dp)
                    .onSizeChanged { height = it.height }
                    .graphicsLayer { translationY = pulled.value }
                    .clip(shape)
                    .background(c.paper)
                    .border(1.dp, c.line, shape)
                    .nestedScroll(nested)
                    .draggable(rememberDraggableState { pull(it) }, Orientation.Vertical, onDragStopped = { release(it) })
                    .clickable(remember { MutableInteractionSource() }, indication = null) {}
                    .navigationBarsPadding()
                    .imePadding()
                    .padding(bottom = 12.dp),
            ) {
                Box(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 6.dp), contentAlignment = Alignment.Center) {
                    Box(Modifier.width(36.dp).height(4.dp).clip(AdtTheme.pillShape).background(c.faint.copy(alpha = 0.6f)))
                }
                if (title != null) {
                    Spacer(Modifier.height(8.dp))
                    Txt(title, AdtTheme.type.title, modifier = Modifier.padding(horizontal = 20.dp), maxLines = 2)
                    if (subtitle != null) {
                        Txt(subtitle, AdtTheme.type.caption, color = c.muted, modifier = Modifier.padding(horizontal = 20.dp), maxLines = 2)
                    }
                    Spacer(Modifier.height(8.dp))
                }
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), content = content)
            }
        }
    }
}

/** Sayfa/menü satırı: simge + yazı (+ isteğe bağlı sağ açıklama). */
@Composable
fun MenuRow(
    icon: ImageVector?,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    detail: String? = null,
    tint: Color = AdtTheme.colors.ink,
    enabled: Boolean = true,
) {
    val c = AdtTheme.colors
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .pressRow(enabled = enabled, label = label, onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            AdtIcon(icon, null, tint = if (enabled) tint else c.faint, size = 22.dp)
            Spacer(Modifier.width(18.dp))
        }
        Txt(label, AdtTheme.type.bodyStrong, color = if (enabled) tint else c.faint, modifier = Modifier.weight(1f), maxLines = 1)
        if (detail != null) Txt(detail, AdtTheme.type.caption, color = c.muted, maxLines = 1)
    }
}

/** Ayar/seçenek satırı: başlık + açıklama + sağda anahtar. */
@Composable
fun ToggleRow(title: String, checked: Boolean, onChange: (Boolean) -> Unit, subtitle: String? = null, modifier: Modifier = Modifier) {
    val c = AdtTheme.colors
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .press(role = androidx.compose.ui.semantics.Role.Switch, toggled = checked, onClick = { onChange(!checked) })
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Txt(title, AdtTheme.type.bodyStrong)
            if (subtitle != null) Txt(subtitle, AdtTheme.type.caption, color = c.muted)
        }
        Spacer(Modifier.width(12.dp))
        Toggle(checked, onChange, Modifier.clearAndSetSemantics {}) // satırın kendisi zaten anahtar
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
/** Seçenekler arasından biri: yatay çipler (taşarsa alt satıra geçer). */
@Composable
fun <T> ChoiceChips(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit, modifier: Modifier = Modifier) {
    androidx.compose.foundation.layout.FlowRow(
        modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        options.forEach { (value, label) -> Chip(label, value == selected, { onSelect(value) }) }
    }
}

/** Küçük, büyük harfli alan etiketi (formlarda). */
@Composable
fun FieldLabel(text: String, modifier: Modifier = Modifier) {
    Txt(text.uppercase(TR_LOCALE), AdtTheme.type.label, color = AdtTheme.colors.muted, modifier = modifier.padding(top = 14.dp, bottom = 6.dp))
}

/** Tek satırlık metin isteyen diyalog (yeni klasör, yeniden adlandır…). */
@Composable
fun InputDialog(
    title: String,
    initial: String,
    placeholder: String,
    confirm: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
    password: Boolean = false,
    message: String? = null,
) {
    var value by remember { mutableStateOf(initial) }
    val focus = remember { FocusRequester() }
    AdtDialog(
        title = title,
        onDismiss = onDismiss,
        buttons = {
            DialogButtons(confirm, { onConfirm(value.trim()) }, onDismiss = onDismiss, confirmEnabled = value.isNotBlank())
        },
    ) {
        if (message != null) {
            Txt(message, AdtTheme.type.body, color = AdtTheme.colors.muted)
            Spacer(Modifier.height(12.dp))
        }
        TextInput(
            value = value,
            onValueChange = { value = it },
            placeholder = placeholder,
            style = AdtTheme.type.body,
            focusRequester = focus,
            password = password,
            onSubmit = { if (value.isNotBlank()) onConfirm(value.trim()) },
        )
    }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
}

/** Evet/Hayır onayı. [danger] ise onay düğmesi uyarı tonundadır. */
@Composable
fun ConfirmDialog(
    title: String,
    message: String,
    confirm: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
    extra: String? = null,
    onExtra: (() -> Unit)? = null,
) {
    AdtDialog(
        title = title, onDismiss = onDismiss,
        buttons = { DialogButtons(confirm, onConfirm, onDismiss = onDismiss, extra = extra, onExtra = onExtra) },
    ) {
        Txt(message, AdtTheme.type.body, color = AdtTheme.colors.muted)
    }
}

/** İnce ilerleme çubuğu (0..1). [fraction] null ise belirsiz (kayan) çubuk. */
@Composable
fun ProgressBar(fraction: Float?, modifier: Modifier = Modifier) {
    val c = AdtTheme.colors
    Box(modifier.fillMaxWidth().height(6.dp).clip(AdtTheme.pillShape).background(c.line)) {
        if (fraction != null) {
            Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).height(6.dp).background(c.accent))
        } else {
            val t = androidx.compose.animation.core.rememberInfiniteTransition(label = "pb")
            val x by t.animateFloat(
                0f, 1f,
                androidx.compose.animation.core.infiniteRepeatable(tween(1100), androidx.compose.animation.core.RepeatMode.Restart),
                label = "pbx",
            )
            androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth()) {
                Box(
                    Modifier
                        .padding(start = maxWidth * (x * 0.75f))
                        .width(maxWidth * 0.25f)
                        .height(6.dp)
                        .background(c.accent),
                )
            }
        }
    }
}

/** Kare simge rozeti (dosya türü gibi), vurgu ya da yüzey zeminli. */
@Composable
fun IconTile(icon: ImageVector, modifier: Modifier = Modifier, bg: Color = AdtTheme.colors.surface, tint: Color = AdtTheme.colors.ink, size: androidx.compose.ui.unit.Dp = 44.dp) {
    Box(modifier.size(size).clip(AdtTheme.shape).background(bg), contentAlignment = Alignment.Center) {
        AdtIcon(icon, null, tint = tint, size = size * 0.5f)
    }
}

/**
 * Ekranların üst çubuğu: geri düğmesi, başlık (+ alt başlık) ve sağda eylemler.
 * Durum çubuğu boşluğunu kendisi bırakır (statusBarsPadding).
 */
@Composable
fun TopBar(
    title: String,
    onBack: (() -> Unit)?,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    backIcon: ImageVector = com.alideniz.adtfiles.ui.icons.AdtIcons.Back,
    actions: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit = {},
) {
    val c = AdtTheme.colors
    Column(modifier.fillMaxWidth().background(c.paper).statusBarsPadding()) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (onBack != null) IconBtn(backIcon, "Geri", onBack) else Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f).padding(horizontal = 6.dp)) {
                Txt(title, AdtTheme.type.title, maxLines = 1)
                if (subtitle != null) Txt(subtitle, AdtTheme.type.caption, color = c.muted, maxLines = 1)
            }
            actions()
        }
        Line()
    }
}

/**
 * Araç ekranlarının (Çöp kutusu, Son dosyalar, Depolama) üst bölümü: tarayıcının başlığıyla aynı düzen.
 */
@Composable
fun ScreenHeader(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    backIcon: ImageVector = com.alideniz.adtfiles.ui.icons.AdtIcons.Back,
    backLabel: String = "Geri",
    side: String? = null,
    caption: String? = null,
    titleColor: Color = AdtTheme.colors.ink,
    actions: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit = {},
) {
    val c = AdtTheme.colors
    Column(modifier.fillMaxWidth().background(c.paper).statusBarsPadding()) {
        Row(
            Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconBtn(backIcon, backLabel, onBack)
            Spacer(Modifier.weight(1f))
            actions()
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalAlignment = Alignment.Bottom) {
            Txt(title, AdtTheme.type.headline, color = titleColor, maxLines = 1, modifier = Modifier.weight(1f))
            if (side != null) {
                Spacer(Modifier.width(10.dp))
                Txt(side, AdtTheme.type.caption, color = c.muted, maxLines = 1, modifier = Modifier.padding(bottom = 3.dp))
            }
        }
        if (caption != null) {
            Txt(caption, AdtTheme.type.caption, color = c.muted, maxLines = 2, modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 4.dp))
        }
        Spacer(Modifier.height(12.dp))
        Line()
    }
}

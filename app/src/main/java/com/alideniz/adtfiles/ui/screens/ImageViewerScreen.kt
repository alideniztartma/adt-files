package com.alideniz.adtfiles.ui.screens

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.alideniz.adtfiles.data.Prefs
import com.alideniz.adtfiles.ops.Launcher
import com.alideniz.adtfiles.ui.components.ConfirmDialog
import com.alideniz.adtfiles.ui.components.IconBtn
import com.alideniz.adtfiles.ui.components.Txt
import com.alideniz.adtfiles.ui.components.press
import com.alideniz.adtfiles.ui.dialogs.PropertiesDialog
import com.alideniz.adtfiles.ui.icons.AdtIcon
import com.alideniz.adtfiles.ui.icons.AdtIcons
import com.alideniz.adtfiles.ui.theme.AdtTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private const val IV_MAX_SCALE = 6f
private const val IV_DOUBLE_TAP_SCALE = 2.5f
private val IvBarBg = Color.Black.copy(alpha = 0.55f)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ImageViewerScreen(paths: List<String>, startIndex: Int, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val items = remember(paths) { mutableStateListOf<String>().apply { addAll(paths) } }
    val pagerState = rememberPagerState(initialPage = startIndex.coerceIn(0, (paths.size - 1).coerceAtLeast(0))) { items.size }
    var barsVisible by remember { mutableStateOf(true) }
    var zoomed by remember { mutableStateOf(false) }
    val rotations = remember { mutableStateMapOf<String, Float>() }
    var infoPath by remember { mutableStateOf<String?>(null) }
    var deletePath by remember { mutableStateOf<String?>(null) }
    val askDelete by Prefs.confirmDelete.collectAsState()

    BackHandler(onBack = onBack)
    LaunchedEffect(items.size) { if (items.isEmpty()) onBack() }

    val currentIndex = pagerState.currentPage.coerceIn(0, (items.size - 1).coerceAtLeast(0))
    val current = items.getOrNull(currentIndex)

    fun doDelete(p: String) {
        scope.launch {
            val ok = withContext(Dispatchers.IO) { runCatching { File(p).delete() }.getOrDefault(false) }
            if (ok) {
                rotations.remove(p)
                items.remove(p)
                zoomed = false
            } else {
                Toast.makeText(context, "Silinemedi", Toast.LENGTH_SHORT).show()
            }
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (items.isNotEmpty()) {
            HorizontalPager(
                state = pagerState,
                modifier = Modifier.fillMaxSize(),
                userScrollEnabled = !zoomed,
            ) { page ->
                val p = items.getOrNull(page)
                if (p != null) {
                    IvZoomablePage(
                        path = p,
                        rotation = rotations[p] ?: 0f,
                        isCurrent = page == pagerState.currentPage,
                        onZoomChange = { z -> if (page == pagerState.currentPage) zoomed = z },
                        onTap = { barsVisible = !barsVisible },
                    )
                }
            }
        }

        AnimatedVisibility(
            visible = barsVisible && current != null,
            modifier = Modifier.align(Alignment.TopCenter),
            enter = fadeIn(),
            exit = fadeOut(),
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(IvBarBg)
                    .statusBarsPadding()
                    .padding(horizontal = 6.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconBtn(AdtIcons.Back, "Geri", onBack, tint = Color.White)
                Column(Modifier.weight(1f).padding(horizontal = 6.dp)) {
                    Txt(current?.let { File(it).name } ?: "", AdtTheme.type.title, color = Color.White, maxLines = 1)
                    Txt("${currentIndex + 1} / ${items.size}", AdtTheme.type.caption, color = Color.White.copy(alpha = 0.7f), maxLines = 1)
                }
            }
        }

        AnimatedVisibility(
            visible = barsVisible && current != null,
            modifier = Modifier.align(Alignment.BottomCenter),
            enter = fadeIn(),
            exit = fadeOut(),
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(IvBarBg)
                    .navigationBarsPadding()
                    .padding(vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                val p = current
                IvAction(AdtIcons.Share, "Paylaş") { p?.let { Launcher.share(context, listOf(it)) } }
                IvAction(AdtIcons.Open, "Birlikte aç") { p?.let { Launcher.openAs(context, it, "image") } }
                IvAction(AdtIcons.Refresh, "Döndür") {
                    if (p != null) rotations[p] = ((rotations[p] ?: 0f) + 90f) % 360f
                }
                IvAction(AdtIcons.Info, "Bilgi") { infoPath = p }
                IvAction(AdtIcons.Trash, "Sil") {
                    if (p != null) {
                        if (askDelete) deletePath = p else doDelete(p)
                    }
                }
            }
        }
    }

    infoPath?.let { p ->
        PropertiesDialog(listOf(p)) { infoPath = null }
    }
    deletePath?.let { p ->
        ConfirmDialog(
            title = "Silinsin mi?",
            message = "\"${File(p).name}\" kalıcı olarak silinecek.",
            confirm = "Sil",
            onDismiss = { deletePath = null },
            onConfirm = {
                deletePath = null
                doDelete(p)
            },
        )
    }
}

@Composable
private fun IvAction(icon: ImageVector, label: String, onClick: () -> Unit) {
    Column(
        Modifier
            .press(label = label, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        AdtIcon(icon, label, tint = Color.White, size = 22.dp)
        Spacer(Modifier.height(4.dp))
        Txt(label, AdtTheme.type.caption, color = Color.White, maxLines = 1)
    }
}

@Composable
private fun IvZoomablePage(
    path: String,
    rotation: Float,
    isCurrent: Boolean,
    onZoomChange: (Boolean) -> Unit,
    onTap: () -> Unit,
) {
    val context = LocalContext.current
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var boxSize by remember { mutableStateOf(IntSize.Zero) }
    val zoomCb by rememberUpdatedState(onZoomChange)
    val tapCb by rememberUpdatedState(onTap)

    LaunchedEffect(isCurrent) {
        if (!isCurrent) {
            scale = 1f
            offset = Offset.Zero
        }
    }
    val isZoomed = scale > 1.01f
    LaunchedEffect(isZoomed, isCurrent) { if (isCurrent) zoomCb(isZoomed) }

    fun clamp(o: Offset, s: Float): Offset {
        val maxX = boxSize.width * (s - 1f) / 2f
        val maxY = boxSize.height * (s - 1f) / 2f
        return Offset(o.x.coerceIn(-maxX, maxX), o.y.coerceIn(-maxY, maxY))
    }

    val request = remember(path) {
        ImageRequest.Builder(context)
            .data(File(path))
            .size(4096, 4096)
            .build()
    }

    Box(
        Modifier
            .fillMaxSize()
            .onSizeChanged { boxSize = it }
            .pointerInput(path) {
                detectTapGestures(
                    onDoubleTap = { pos ->
                        if (scale > 1.01f) {
                            scale = 1f
                            offset = Offset.Zero
                        } else {
                            val center = Offset(boxSize.width / 2f, boxSize.height / 2f)
                            val ns = IV_DOUBLE_TAP_SCALE
                            offset = clamp((center - pos) * (ns - 1f), ns)
                            scale = ns
                        }
                    },
                    onTap = { tapCb() },
                )
            }
            .pointerInput(path) {
                // Yakınlaşmamışken tek parmak hareketini tüketme: sayfa kaydırması çalışsın.
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        val pressedCount = event.changes.count { it.pressed }
                        val consumedByOther = event.changes.any { it.isConsumed }
                        if (!consumedByOther && (pressedCount >= 2 || scale > 1.01f)) {
                            val zoom = event.calculateZoom()
                            val pan = event.calculatePan()
                            val centroid = event.calculateCentroid(useCurrent = true)
                            val ns = (scale * zoom).coerceIn(1f, IV_MAX_SCALE)
                            val ratio = ns / scale
                            val center = Offset(boxSize.width / 2f, boxSize.height / 2f)
                            var no = offset * ratio + pan
                            if (centroid.isSpecified) no += (centroid - center) * (1f - ratio)
                            scale = ns
                            offset = if (ns <= 1.01f) Offset.Zero else clamp(no, ns)
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        }
                    } while (event.changes.any { it.pressed })
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        AsyncImage(
            model = request,
            contentDescription = File(path).name,
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    translationX = offset.x
                    translationY = offset.y
                    rotationZ = rotation
                },
        )
    }
}

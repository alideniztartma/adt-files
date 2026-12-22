package com.alideniz.adtfiles.ui.screens

import android.content.Context
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.alideniz.adtfiles.ops.CopyEngine
import com.alideniz.adtfiles.ui.components.AdtDialog
import com.alideniz.adtfiles.ui.components.AdtSheet
import com.alideniz.adtfiles.ui.components.DialogButtons
import com.alideniz.adtfiles.ui.components.IconBtn
import com.alideniz.adtfiles.ui.components.InputDialog
import com.alideniz.adtfiles.ui.components.Line
import com.alideniz.adtfiles.ui.components.LoadingBlock
import com.alideniz.adtfiles.ui.components.MenuRow
import com.alideniz.adtfiles.ui.components.MessageBlock
import com.alideniz.adtfiles.ui.components.TextInput
import com.alideniz.adtfiles.ui.components.TopBar
import com.alideniz.adtfiles.ui.components.Txt
import com.alideniz.adtfiles.ui.components.press
import com.alideniz.adtfiles.ui.icons.AdtIcons
import com.alideniz.adtfiles.ui.theme.AdtTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets

/*
 * Metin düzenleyici. <= 4 MB dosyalar BasicTextField ile düzenlenir (satır numaralı);
 * daha büyük (ya da çok satırlı) dosyalar salt okunur, tembel listeyle gösterilir.
 */

private const val TE_MAX_BYTES = 4 * 1024 * 1024
private const val TE_MAX_EDIT_LINES = 100_000
/** Kaydırma kapalıyken çok uzun satırlar çizim sınırlarını aşmasın diye. */
private const val TE_MAX_NOWRAP_LINE = 5_000
/** Salt okunur görünümde bir satır bu uzunluktan sonra parçalanır. */
private const val TE_ROW_CHUNK = 3_000
private const val TE_MAX_MATCHES = 5_000

private class TeLoaded(
    val text: String,
    val charset: Charset,
    val bom: ByteArray,
    val crlf: Boolean,
    val truncated: Boolean,
    val writable: Boolean,
    val lazyMode: Boolean,
    val maxLineLength: Int,
    /** Tembel görünüm satırları: metindeki [başlangıç, bitiş) aralıkları. */
    val rowStarts: IntArray,
    val rowEnds: IntArray,
)

private fun teIso8859_9(): Charset = runCatching { Charset.forName("ISO-8859-9") }.getOrDefault(StandardCharsets.ISO_8859_1)

private fun teDecodeStrictUtf8(bytes: ByteArray, len: Int): String? = try {
    StandardCharsets.UTF_8.newDecoder()
        .onMalformedInput(CodingErrorAction.REPORT)
        .onUnmappableCharacter(CodingErrorAction.REPORT)
        .decode(ByteBuffer.wrap(bytes, 0, len))
        .toString()
} catch (e: CharacterCodingException) {
    null
}

private fun teLineStarts(text: String): IntArray {
    var count = 1
    for (ch in text) if (ch == '\n') count++
    val arr = IntArray(count)
    var i = 1
    for (k in text.indices) if (text[k] == '\n') arr[i++] = k + 1
    return arr
}

/** [starts] içinde offset'i içeren satırın indeksi (ikili arama). */
private fun teIndexOf(starts: IntArray, offset: Int): Int {
    var lo = 0
    var hi = starts.size - 1
    while (lo < hi) {
        val mid = (lo + hi + 1) ushr 1
        if (starts[mid] <= offset) lo = mid else hi = mid - 1
    }
    return lo
}

private fun teFindAll(text: String, q: String): List<Int> {
    if (q.isEmpty()) return emptyList()
    val out = ArrayList<Int>()
    var from = 0
    while (out.size < TE_MAX_MATCHES) {
        val i = text.indexOf(q, from, ignoreCase = true)
        if (i < 0) break
        out += i
        from = i + maxOf(1, q.length)
    }
    return out
}

/** İlk eşleşmenin [from] veya sonrasında olduğu indeks. */
private fun teFirstMatchAtOrAfter(matches: List<Int>, from: Int): Int {
    var lo = 0
    var hi = matches.size
    while (lo < hi) {
        val mid = (lo + hi) ushr 1
        if (matches[mid] < from) lo = mid + 1 else hi = mid
    }
    return lo
}

private fun teAllCrlf(s: String): Boolean {
    var any = false
    for (i in s.indices) if (s[i] == '\n') {
        if (i == 0 || s[i - 1] != '\r') return false
        any = true
    }
    return any
}

private fun teLoad(path: String): TeLoaded {
    val f = File(path)
    val truncated = f.length() > TE_MAX_BYTES
    val bytes: ByteArray = FileInputStream(f).use { ins ->
        if (truncated) {
            val buf = ByteArray(TE_MAX_BYTES)
            var n = 0
            while (n < buf.size) {
                val r = ins.read(buf, n, buf.size - n)
                if (r < 0) break
                n += r
            }
            if (n < buf.size) buf.copyOf(n) else buf
        } else {
            ins.readBytes()
        }
    }
    var charset: Charset = StandardCharsets.UTF_8
    var bom = ByteArray(0)
    val b0 = if (bytes.isNotEmpty()) bytes[0].toInt() and 0xFF else -1
    val b1 = if (bytes.size > 1) bytes[1].toInt() and 0xFF else -1
    val b2 = if (bytes.size > 2) bytes[2].toInt() and 0xFF else -1
    when {
        b0 == 0xEF && b1 == 0xBB && b2 == 0xBF -> { bom = bytes.copyOf(3) }
        b0 == 0xFE && b1 == 0xFF -> { charset = StandardCharsets.UTF_16BE; bom = bytes.copyOf(2) }
        b0 == 0xFF && b1 == 0xFE -> { charset = StandardCharsets.UTF_16LE; bom = bytes.copyOf(2) }
    }
    val raw: String = if (bom.isNotEmpty()) {
        String(bytes, bom.size, bytes.size - bom.size, charset)
    } else {
        var decoded: String? = null
        // Kesilmiş dosyada son karakter yarım kalmış olabilir: 3 bayta kadar kırparak dene.
        val tries = if (truncated) 4 else 1
        for (cut in 0 until tries) {
            val len = bytes.size - cut
            if (len < 0) break
            decoded = teDecodeStrictUtf8(bytes, len)
            if (decoded != null) break
        }
        if (decoded == null) {
            charset = teIso8859_9()
            String(bytes, charset)
        } else {
            decoded
        }
    }
    // Karışık satır sonlarında (\n ve \r\n bir arada) dokunulmamış satırlar değişmesin: yalnızca tümü
    // CRLF ise düzenlerken \n'e çevrilip kaydederken geri konur.
    val crlf = teAllCrlf(raw)
    val text = if (crlf) raw.replace("\r\n", "\n") else raw
    val starts = teLineStarts(text)
    var maxLen = 0
    for (i in starts.indices) {
        val end = if (i + 1 < starts.size) starts[i + 1] - 1 else text.length
        val l = end - starts[i]
        if (l > maxLen) maxLen = l
    }
    val lazy = truncated || starts.size > TE_MAX_EDIT_LINES
    var rowStarts = IntArray(0)
    var rowEnds = IntArray(0)
    if (lazy) {
        val rs = ArrayList<Int>(starts.size)
        val re = ArrayList<Int>(starts.size)
        for (i in starts.indices) {
            val s = starts[i]
            val e = if (i + 1 < starts.size) starts[i + 1] - 1 else text.length
            var p = s
            do {
                val q = minOf(e, p + TE_ROW_CHUNK)
                rs += p
                re += q
                p = q
            } while (p < e)
        }
        rowStarts = rs.toIntArray()
        rowEnds = re.toIntArray()
    }
    return TeLoaded(
        text = text,
        charset = charset,
        bom = bom,
        crlf = crlf,
        truncated = truncated,
        writable = f.canWrite() && !lazy,
        lazyMode = lazy,
        maxLineLength = maxLen,
        rowStarts = rowStarts,
        rowEnds = rowEnds,
    )
}

/**
 * Atomik kaydeder: disk dolar ya da uygulama kapanırsa eski metin bozulmadan durur. Dosyanın
 * kodlamasında karşılığı olmayan karakter (ör. ISO-8859-9 dosyaya emoji) "?" olarak kaybolmasın diye
 * o durumda UTF-8'e geçilir. Dönen değer kullanılan kodlamadır.
 */
private fun teSave(path: String, text: String, l: TeLoaded): Charset {
    val out = if (l.crlf) text.replace("\n", "\r\n") else text
    val charset = if (l.charset.newEncoder().canEncode(out)) l.charset else StandardCharsets.UTF_8
    val bytes = out.toByteArray(charset)
    CopyEngine.writeAtomically(File(path)) {
        if (l.bom.isNotEmpty() && charset == l.charset) it.write(l.bom)
        it.write(bytes)
    }
    return charset
}

/** Kaydedilmemiş metnin taslağı: uygulama arka planda öldürülürse yazılanlar kaybolmasın. */
private class TeDraft(context: Context, path: String) {
    private val source = File(path)
    private val dir = File(context.filesDir, "taslaklar")
    private val file = File(dir, Integer.toHexString(path.hashCode()) + "-" + source.name.length + ".txt")
    /** Taslak yalnızca dosya o zamandan beri değişmediyse geçerlidir. */
    private fun stamp() = "${source.path}|${source.length()}|${source.lastModified()}"

    fun save(text: String) = runCatching {
        dir.mkdirs()
        file.writeText(stamp() + "\n" + text)
    }

    fun load(): String? = runCatching {
        if (!file.exists()) return null
        val all = file.readText()
        val cut = all.indexOf('\n')
        if (cut > 0 && all.substring(0, cut) == stamp()) all.substring(cut + 1) else { file.delete(); null }
    }.getOrNull()

    fun clear() { file.delete() }
}

@Composable
fun TextEditorScreen(path: String, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val c = AdtTheme.colors
    val fileName = remember(path) { File(path).name }

    var loaded by remember { mutableStateOf<TeLoaded?>(null) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var value by remember { mutableStateOf(TextFieldValue("")) }
    var dirty by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var wrap by remember { mutableStateOf(true) }
    var fontSize by remember { mutableFloatStateOf(14f) }
    var searchOpen by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var matches by remember { mutableStateOf<List<Int>>(emptyList()) }
    var matchIdx by remember { mutableIntStateOf(0) }
    var showGoto by remember { mutableStateOf(false) }
    var showMenu by remember { mutableStateOf(false) }
    var showExit by remember { mutableStateOf(false) }
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    var viewport by remember { mutableStateOf(IntSize.Zero) }
    val vScroll = rememberScrollState()
    val hScroll = rememberScrollState()
    val listState = rememberLazyListState()
    val searchFocus = remember { FocusRequester() }
    val measurer = rememberTextMeasurer()
    val draft = remember(path) { TeDraft(context.applicationContext, path) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, draft) {
        val watcher = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_STOP && dirty) {
                val text = value.text
                // Ekran durduktan sonra da tamamlansın diye arayüz kapsamına bağlı değil.
                Thread { draft.save(text) }.start()
            }
        }
        lifecycle.addObserver(watcher)
        onDispose { lifecycle.removeObserver(watcher) }
    }

    LaunchedEffect(path) {
        try {
            val l = withContext(Dispatchers.IO) { teLoad(path) }
            loaded = l
            val kept = if (l.writable) withContext(Dispatchers.IO) { draft.load() } else null
            value = TextFieldValue(kept ?: l.text)
            if (kept != null && kept != l.text) {
                dirty = true
                Toast.makeText(context, "Kaydedilmemiş değişikliklerin geri getirildi", Toast.LENGTH_LONG).show()
            }
            if (l.maxLineLength > TE_MAX_NOWRAP_LINE) wrap = true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            loadError = e.message ?: "Dosya okunamadı"
        }
    }

    val l = loaded
    val editable = l != null && !l.lazyMode
    val readOnly = l == null || !l.writable
    val canToggleWrap = l != null && l.maxLineLength <= TE_MAX_NOWRAP_LINE
    val showNumbers = editable && value.text.length <= 1_500_000
    val lineStarts = remember(value.text, showNumbers) { if (showNumbers) teLineStarts(value.text) else IntArray(0) }

    LaunchedEffect(query, value.text, searchOpen) {
        if (!searchOpen || query.isEmpty()) {
            matches = emptyList()
            return@LaunchedEffect
        }
        delay(180)
        val text = value.text
        val q = query
        matches = withContext(Dispatchers.Default) { teFindAll(text, q) }
        if (matchIdx >= matches.size) matchIdx = 0
    }

    fun scrollToOffset(offset: Int, selectLen: Int) {
        val cur = loaded ?: return
        if (cur.lazyMode) {
            val row = teIndexOf(cur.rowStarts, offset)
            scope.launch { listState.scrollToItem((row - 3).coerceAtLeast(0)) }
            return
        }
        val end = (offset + selectLen).coerceAtMost(value.text.length)
        value = value.copy(selection = TextRange(offset.coerceIn(0, value.text.length), end))
        val lay = layout ?: return
        val safe = offset.coerceIn(0, lay.layoutInput.text.length)
        val line = lay.getLineForOffset(safe)
        val top = lay.getLineTop(line)
        scope.launch {
            vScroll.animateScrollTo((top - viewport.height / 3f).toInt().coerceAtLeast(0))
            if (!wrap) {
                val x = lay.getHorizontalPosition(safe, true)
                hScroll.animateScrollTo((x - viewport.width / 3f).toInt().coerceAtLeast(0))
            }
        }
    }

    fun jumpToMatch(idx: Int) {
        if (matches.isEmpty()) return
        val i = ((idx % matches.size) + matches.size) % matches.size
        matchIdx = i
        scrollToOffset(matches[i], query.length)
    }

    fun goToLine(n: Int) {
        val cur = loaded ?: return
        val starts = if (cur.lazyMode) teLineStarts(cur.text) else if (lineStarts.isNotEmpty()) lineStarts else teLineStarts(value.text)
        val idx = (n - 1).coerceIn(0, starts.size - 1)
        scrollToOffset(starts[idx], 0)
    }

    fun save(after: (() -> Unit)? = null) {
        val cur = loaded ?: return
        if (!cur.writable || saving) return
        saving = true
        val text = value.text
        scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { teSave(path, text, cur) } }
            saving = false
            if (r.isSuccess) {
                if (value.text == text) dirty = false
                draft.clear()
                val switched = r.getOrNull() != cur.charset
                Toast.makeText(context, if (switched) "Kaydedildi (UTF-8'e çevrildi)" else "Kaydedildi", Toast.LENGTH_SHORT).show()
                after?.invoke()
            } else {
                Toast.makeText(context, "Kaydedilemedi: ${r.exceptionOrNull()?.message ?: "hata"}", Toast.LENGTH_LONG).show()
            }
        }
    }

    val requestBack: () -> Unit = {
        when {
            showMenu -> showMenu = false
            searchOpen -> searchOpen = false
            dirty -> showExit = true
            else -> onBack()
        }
    }
    BackHandler(onBack = requestBack)

    val textStyle = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontSize = fontSize.sp,
        lineHeight = (fontSize * 1.45f).sp,
        color = c.ink,
    )
    val numberStyle = textStyle.copy(color = c.faint)
    val highlight = c.accent.copy(alpha = 0.28f)
    val highlightCurrent = c.accent.copy(alpha = 0.65f)

    Box(Modifier.fillMaxSize().background(c.paper)) {
        Column(Modifier.fillMaxSize().navigationBarsPadding().imePadding()) {
            TopBar(
                title = fileName,
                onBack = requestBack,
                subtitle = when {
                    l == null && loadError == null -> "yükleniyor…"
                    l == null -> null
                    l.truncated -> "salt okunur · ilk 4 MB"
                    l.lazyMode -> "salt okunur · çok satırlı"
                    !l.writable -> "salt okunur"
                    saving -> "kaydediliyor…"
                    dirty -> "değiştirildi"
                    else -> l.charset.name()
                },
            ) {
                IconBtn(AdtIcons.Search, "Metinde ara", {
                    searchOpen = !searchOpen
                })
                if (!readOnly) {
                    IconBtn(AdtIcons.Check, "Kaydet", { save() }, enabled = dirty && !saving, tint = if (dirty) c.accentText else c.ink)
                }
                IconBtn(AdtIcons.More, "Diğer", { showMenu = true })
            }

            if (searchOpen) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextInput(
                        value = query,
                        onValueChange = { query = it; matchIdx = 0 },
                        placeholder = "Metinde ara",
                        modifier = Modifier.weight(1f),
                        style = AdtTheme.type.body,
                        focusRequester = searchFocus,
                        onSubmit = { jumpToMatch(matchIdx + 1) },
                        trailing = {
                            Txt(
                                when {
                                    query.isEmpty() -> ""
                                    matches.isEmpty() -> "0"
                                    else -> "${matchIdx + 1}/${matches.size}${if (matches.size >= TE_MAX_MATCHES) "+" else ""}"
                                },
                                AdtTheme.type.caption, color = c.muted, maxLines = 1,
                            )
                        },
                    )
                    IconBtn(AdtIcons.Up, "Önceki", { jumpToMatch(matchIdx - 1) }, enabled = matches.isNotEmpty())
                    IconBtn(AdtIcons.ChevronDown, "Sonraki", { jumpToMatch(matchIdx + 1) }, enabled = matches.isNotEmpty())
                }
                LaunchedEffect(Unit) { runCatching { searchFocus.requestFocus() } }
                Line()
            }

            Box(Modifier.weight(1f).fillMaxWidth().onSizeChanged { viewport = it }) {
                when {
                    loadError != null -> MessageBlock("Açılamadı", loadError ?: "", icon = AdtIcons.Warning)
                    l == null -> LoadingBlock()
                    l.lazyMode -> {
                        val curMatch = matches.getOrNull(matchIdx)
                        val qLen = query.length
                        Box(
                            Modifier
                                .fillMaxSize()
                                .then(if (!wrap) Modifier.horizontalScroll(hScroll) else Modifier),
                        ) {
                            SelectionContainer {
                                LazyColumn(state = listState, modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
                                    items(l.rowStarts.size) { row ->
                                        val s = l.rowStarts[row]
                                        val e = l.rowEnds[row]
                                        val rowText = l.text.substring(s, e)
                                        val annotated: AnnotatedString = if (matches.isEmpty() || qLen == 0) {
                                            AnnotatedString(rowText)
                                        } else {
                                            buildAnnotatedString {
                                                append(rowText)
                                                var k = teFirstMatchAtOrAfter(matches, s)
                                                while (k < matches.size && matches[k] < e) {
                                                    val ms = matches[k] - s
                                                    val me = minOf(e - s, ms + qLen)
                                                    addStyle(
                                                        SpanStyle(background = if (matches[k] == curMatch) highlightCurrent else highlight),
                                                        ms, me,
                                                    )
                                                    k++
                                                }
                                            }
                                        }
                                        BasicText(
                                            text = annotated,
                                            style = textStyle,
                                            softWrap = wrap,
                                            modifier = Modifier.padding(vertical = 0.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                    else -> {
                        val lay = layout
                        val gutterWidthPx = remember(lineStarts.size, fontSize, showNumbers) {
                            if (!showNumbers) 0 else {
                                val digits = lineStarts.size.toString().length.coerceAtLeast(2)
                                measurer.measure(AnnotatedString("9".repeat(digits)), numberStyle).size.width + with(density) { 16.dp.roundToPx() }
                            }
                        }
                        val curMatch = matches.getOrNull(matchIdx)
                        val qLen = query.length
                        Row(Modifier.fillMaxSize().verticalScroll(vScroll)) {
                            if (showNumbers && lay != null) {
                                Box(
                                    Modifier
                                        .width(with(density) { gutterWidthPx.toDp() })
                                        .height(with(density) { lay.size.height.toDp() } + 24.dp)
                                        .background(c.surface)
                                        .drawBehind {
                                            val textLen = lay.layoutInput.text.length
                                            if (lay.lineCount == 0) return@drawBehind
                                            val top = (vScroll.value - 12.dp.toPx()).coerceAtLeast(0f)
                                            val bottom = top + viewport.height + 24.dp.toPx()
                                            val first = lay.getLineForVerticalPosition(top).coerceIn(0, lay.lineCount - 1)
                                            val last = lay.getLineForVerticalPosition(bottom).coerceIn(0, lay.lineCount - 1)
                                            val padTop = 12.dp.toPx()
                                            val padRight = 8.dp.toPx()
                                            for (v in first..last) {
                                                val start = lay.getLineStart(v)
                                                if (start > textLen || lineStarts.isEmpty()) continue
                                                val logical = teIndexOf(lineStarts, start)
                                                if (lineStarts[logical] != start) continue
                                                val r = measurer.measure(AnnotatedString((logical + 1).toString()), numberStyle)
                                                drawText(
                                                    r,
                                                    topLeft = Offset(size.width - padRight - r.size.width, lay.getLineTop(v) + padTop),
                                                )
                                            }
                                        },
                                )
                            }
                            BoxWithConstraints(Modifier.weight(1f)) {
                                val minW = maxWidth
                                Box(
                                    Modifier
                                        .fillMaxWidth()
                                        .then(if (!wrap) Modifier.horizontalScroll(hScroll) else Modifier),
                                ) {
                                    BasicTextField(
                                        value = value,
                                        onValueChange = { nv ->
                                            if (nv.text != value.text) dirty = true
                                            value = nv
                                        },
                                        readOnly = readOnly,
                                        textStyle = textStyle,
                                        cursorBrush = SolidColor(c.accent),
                                        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
                                        onTextLayout = { layout = it },
                                        modifier = Modifier
                                            .then(if (wrap) Modifier.fillMaxWidth() else Modifier.widthIn(min = minW))
                                            .padding(horizontal = 10.dp, vertical = 12.dp)
                                            .drawBehind {
                                                val cur = layout ?: return@drawBehind
                                                if (matches.isEmpty() || qLen == 0) return@drawBehind
                                                val textLen = cur.layoutInput.text.length
                                                val top = vScroll.value.toFloat() - 200f
                                                val bottom = vScroll.value + viewport.height + 200f
                                                val firstLine = cur.getLineForVerticalPosition(top.coerceAtLeast(0f))
                                                val lastLine = cur.getLineForVerticalPosition(bottom)
                                                val fromOff = cur.getLineStart(firstLine)
                                                val toOff = cur.getLineEnd(lastLine)
                                                var k = teFirstMatchAtOrAfter(matches, fromOff)
                                                var drawn = 0
                                                while (k < matches.size && matches[k] <= toOff && drawn < 400) {
                                                    val ms = matches[k]
                                                    val me = minOf(textLen, ms + qLen)
                                                    if (ms < me) {
                                                        drawPath(
                                                            cur.getPathForRange(ms, me),
                                                            if (ms == curMatch) highlightCurrent else highlight,
                                                        )
                                                    }
                                                    k++
                                                    drawn++
                                                }
                                            },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        AdtSheet(visible = showMenu, onDismiss = { showMenu = false }, title = fileName, subtitle = l?.charset?.name()) {
            MenuRow(
                AdtIcons.ListView,
                "Sözcük kaydırma",
                { if (canToggleWrap) wrap = !wrap },
                detail = when {
                    !canToggleWrap -> "Uzun satır: hep açık"
                    wrap -> "Açık"
                    else -> "Kapalı"
                },
                enabled = canToggleWrap,
            )
            MenuRow(AdtIcons.Hash, "Satıra git", { showMenu = false; showGoto = true }, enabled = l != null)
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Txt("Yazı boyutu", AdtTheme.type.bodyStrong, modifier = Modifier.weight(1f))
                TeSizeButton("A−") { fontSize = (fontSize - 1f).coerceAtLeast(9f) }
                Txt("${fontSize.toInt()}", AdtTheme.type.bodyStrong, modifier = Modifier.padding(horizontal = 14.dp))
                TeSizeButton("A+") { fontSize = (fontSize + 1f).coerceAtMost(24f) }
            }
            if (!readOnly) {
                MenuRow(AdtIcons.Check, "Kaydet", { showMenu = false; save() }, enabled = dirty && !saving)
            }
            Spacer(Modifier.height(8.dp))
        }
    }

    if (showGoto) {
        InputDialog(
            title = "Satıra git",
            initial = "",
            placeholder = "Satır numarası",
            confirm = "Git",
            onDismiss = { showGoto = false },
            onConfirm = { s ->
                showGoto = false
                s.trim().toIntOrNull()?.let { goToLine(it) }
            },
        )
    }

    if (showExit) {
        AdtDialog(
            title = "Kaydedilmemiş değişiklikler",
            onDismiss = { showExit = false },
            buttons = {
                DialogButtons(
                    confirm = "Kaydet",
                    onConfirm = { showExit = false; save { onBack() } },
                    dismiss = "Vazgeç",
                    onDismiss = { showExit = false },
                    extra = "At",
                    onExtra = { showExit = false; dirty = false; draft.clear(); onBack() },
                )
            },
        ) {
            Txt("\"$fileName\" dosyasındaki değişiklikler kaydedilmedi.", AdtTheme.type.body, color = c.muted)
        }
    }
}

@Composable
private fun TeSizeButton(text: String, onClick: () -> Unit) {
    val c = AdtTheme.colors
    Box(
        Modifier
            .width(48.dp)
            .height(36.dp)
            .background(c.surface)
            .press(label = text, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Txt(text, AdtTheme.type.bodyStrong)
    }
}

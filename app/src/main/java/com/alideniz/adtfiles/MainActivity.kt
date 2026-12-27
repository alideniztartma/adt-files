package com.alideniz.adtfiles

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import com.alideniz.adtfiles.archive.ArchiveEngine
import com.alideniz.adtfiles.core.SafePath
import com.alideniz.adtfiles.data.FileRepo
import com.alideniz.adtfiles.data.Prefs
import com.alideniz.adtfiles.ops.FileOps
import com.alideniz.adtfiles.ops.Launcher
import com.alideniz.adtfiles.ui.AppDialog
import com.alideniz.adtfiles.ui.AppRoot
import com.alideniz.adtfiles.ui.AppState
import com.alideniz.adtfiles.ui.components.LocalHapticsEnabled
import com.alideniz.adtfiles.ui.screens.AccessPermissionScreen
import com.alideniz.adtfiles.ui.theme.AdtTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

class MainActivity : ComponentActivity() {
    private companion object {
        const val KEY_NAV = "nav"
        const val KEY_SAF = "saf"
    }

    private lateinit var state: AppState
    private var hasAccess by mutableStateOf(true)

    /** Android/data|obb için SAF klasör izni ("BU KLASÖRÜ KULLAN"). */
    private var pendingSafPath: String? = null
    private val safLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            val want = pendingSafPath ?: return@registerForActivityResult
            pendingSafPath = null
            if (uri == null) return@registerForActivityResult
            if (com.alideniz.adtfiles.data.Saf.onGranted(this, uri, want)) state.refresh()
            else Toast.makeText(this, "Yanlış klasör seçildi. Açılan klasörde doğrudan “Bu klasörü kullan”a dokun.", Toast.LENGTH_LONG).show()
        }

    private val notificationLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    private val legacyStorageLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            onAccessMaybeChanged()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        hasAccess = FileOps.hasAllFilesAccess(this)
        val last = Prefs.lastDir.value
        val start = if (Prefs.rememberLastDir.value && File(last).isDirectory) last else Prefs.homeDir.value
        state = AppState(this, start)
        state.safRequest = { p ->
            pendingSafPath = p
            runCatching { safLauncher.launch(com.alideniz.adtfiles.data.Saf.initialUri(p)) }
                .onFailure { Toast.makeText(this, "Klasör seçici açılamadı", Toast.LENGTH_LONG).show() }
        }

        savedInstanceState?.getString(KEY_NAV)?.let { state.restoreNav(it) }
        pendingSafPath = savedInstanceState?.getString(KEY_SAF)

        if (savedInstanceState == null) requestNotificationPermission()

        setContent {
            val themeMode by Prefs.themeMode.collectAsState()
            val accent by Prefs.accent.collectAsState()
            val pureBlack by Prefs.pureBlack.collectAsState()
            val corner by Prefs.corner.collectAsState()
            val fontScale by Prefs.fontScale.collectAsState()
            val reduceMotion by Prefs.reduceMotion.collectAsState()
            val haptics by Prefs.haptics.collectAsState()
            val dark = when (themeMode) {
                "dark" -> true
                "light" -> false
                else -> isSystemInDarkTheme()
            }
            DisposableEffect(dark) {
                val transparent = android.graphics.Color.TRANSPARENT
                val style = if (dark) SystemBarStyle.dark(transparent) else SystemBarStyle.light(transparent, transparent)
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
                onDispose { }
            }
            AdtTheme(
                themeMode = themeMode,
                accent = Color(accent),
                pureBlack = pureBlack,
                corner = corner.dp,
                fontScale = fontScale,
                reduceMotion = reduceMotion,
            ) {
                CompositionLocalProvider(LocalHapticsEnabled provides haptics) {
                    if (hasAccess) AppRoot(state) else AccessPermissionScreen(onGrant = ::requestFilesAccess)
                }
            }
        }

        if (savedInstanceState == null) handleIntent(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (::state.isInitialized) outState.putString(KEY_NAV, state.saveNav())
        outState.putString(KEY_SAF, pendingSafPath)
    }

    override fun onResume() {
        super.onResume()
        onAccessMaybeChanged()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    override fun onDestroy() {
        super.onDestroy()
        if (::state.isInitialized) state.dispose()
    }

    private fun onAccessMaybeChanged() {
        val now = FileOps.hasAllFilesAccess(this)
        // Başka uygulamada eklenen/silinen dosyalar dönünce listede görünsün.
        if (now && ::state.isInitialized) state.refresh()
        hasAccess = now
    }

    private fun requestFilesAccess() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                startActivity(FileOps.allFilesAccessIntent(this))
            } catch (e: Exception) {
                Toast.makeText(this, "İzin ekranı açılamadı", Toast.LENGTH_SHORT).show()
            }
        } else {
            legacyStorageLauncher.launch(
                arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE)
            )
        }
    }

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            runCatching { notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) }
        }
    }

    // ================================================================ dış niyetler

    private fun handleIntent(intent: Intent?) {
        intent ?: return
        // Ana ekrandaki klasör kısayolu
        intent.getStringExtra(Launcher.EXTRA_DIR)?.let { dir ->
            if (File(dir).isDirectory) state.goToDir(dir) else state.toast("Klasör artık yok: ${File(dir).name}")
            return
        }
        when (intent.action) {
            Intent.ACTION_VIEW -> {
                val uri = intent.data ?: return
                state.scope.launch {
                    val path = withContext(Dispatchers.IO) { resolvePath(uri) ?: copyToCache(uri, "incoming") }
                    if (path == null) {
                        state.toast("Dosya açılamadı")
                    } else if (ArchiveEngine.isArchive(path) || uri.scheme == "content") {
                        state.openArchive(path)
                    } else {
                        File(path).parent?.let { state.goToDir(it) }
                    }
                }
            }
            Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE -> {
                val uris = sharedUris(intent)
                if (uris.isEmpty()) return
                state.scope.launch {
                    val paths = withContext(Dispatchers.IO) {
                        val dir = lazy { sharedDir() }
                        uris.mapNotNull { u -> resolvePath(u) ?: copyInto(u, dir.value) }
                    }
                    if (paths.isEmpty()) state.toast("Paylaşılan dosyalar okunamadı")
                    else state.dialog = AppDialog.Compress(paths)
                }
            }
        }
    }

    private fun sharedUris(intent: Intent): List<Uri> {
        val out = LinkedHashSet<Uri>()
        if (intent.action == Intent.ACTION_SEND_MULTIPLE) {
            IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)?.let { out.addAll(it) }
        } else {
            IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)?.let { out.add(it) }
        }
        intent.clipData?.let { clip ->
            for (i in 0 until clip.itemCount) clip.getItemAt(i).uri?.let { out.add(it) }
        }
        return out.toList()
    }

    /** file:// yolu ya da (tüm dosya erişimiyle okunabilen) içerik sağlayıcının gerçek yolu. */
    private fun resolvePath(uri: Uri): String? {
        if (uri.scheme == "file") return uri.path?.takeIf { File(it).canRead() }
        if (uri.scheme != "content") return null
        val data = runCatching {
            contentResolver.query(uri, arrayOf("_data"), null, null, null)?.use { c ->
                if (c.moveToFirst() && !c.isNull(0)) c.getString(0) else null
            }
        }.getOrNull()
        return data?.takeIf { File(it).isFile && File(it).canRead() }
    }

    private fun displayName(uri: Uri): String {
        val name = runCatching {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst() && !c.isNull(0)) c.getString(0) else null
            }
        }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/')
        return (name ?: "dosya").replace('/', '_').replace('\u0000', '_').ifBlank { "dosya" }
    }

    /** İçeriği önbelleğe kopyalar (cacheDir/<klasör>/<zaman>/<ad>). */
    private fun copyToCache(uri: Uri, folder: String): String? =
        copyInto(uri, File(cacheDir, "$folder/${System.currentTimeMillis()}").apply { mkdirs() })

    /** Paylaşılanlar için görünür klasör: İndirilenler/ADT Files/<zaman> (olmazsa önbellek). */
    private fun sharedDir(): File {
        val base = File(android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS), "ADT Files")
        val dir = File(base, java.text.SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", java.util.Locale.US).format(java.util.Date()))
        return if (dir.mkdirs() || dir.isDirectory) dir else File(cacheDir, "shared/${System.currentTimeMillis()}").apply { mkdirs() }
    }

    /** Aynı adla gelen ikinci dosya ilkini ezmez ("foto (1).jpg"); yarım kopya bırakılmaz. */
    private fun copyInto(uri: Uri, dir: File): String? {
        val out = File(dir, FileRepo.uniqueName(dir.path, SafePath.sanitizeName(displayName(uri))))
        val ok = runCatching {
            val input = contentResolver.openInputStream(uri) ?: return@runCatching false
            input.use { ins -> FileOutputStream(out).use { ins.copyTo(it) } }
            true
        }.getOrDefault(false)
        if (!ok) out.delete()
        return if (ok) out.absolutePath else null
    }
}

package com.alideniz.adtfiles.data

import android.content.Context
import android.content.SharedPreferences
import android.os.Environment
import com.alideniz.adtfiles.archive.ArchiveType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * Tüm kullanıcı ayarları. Her ayar bir StateFlow'dur; arayüz collectAsState ile dinler,
 * set* fonksiyonlarıyla değiştirir. [Prefs.init] Application.onCreate içinde çağrılır.
 */
object Prefs {
    private lateinit var sp: SharedPreferences

    // ---------------------------------------------------------------- görünüm
    /** "system" | "light" | "dark" */
    val themeMode = MutableStateFlow("system")
    /** ARGB vurgu rengi (varsayılan ADT yeşili). */
    val accent = MutableStateFlow(0xFF18B36B.toInt())
    val pureBlack = MutableStateFlow(false)
    /** Köşe yuvarlaklığı dp: 0 keskin, 12 yumuşak, 22 yuvarlak (ADT Music ile aynı). */
    const val DEFAULT_CORNER = 12
    val corner = MutableStateFlow(DEFAULT_CORNER)
    val fontScale = MutableStateFlow(1f)
    val reduceMotion = MutableStateFlow(false)
    val haptics = MutableStateFlow(true)

    // ---------------------------------------------------------------- dosya listesi
    val showHidden = MutableStateFlow(false)
    val sort = MutableStateFlow(SortSpec())
    /** "list" | "grid" */
    val viewMode = MutableStateFlow("list")
    val showThumbnails = MutableStateFlow(true)
    /** Klasörlerde öğe sayısını göster. */
    val showFolderCount = MutableStateFlow(true)
    /** Dosya boyutlarını 1000 tabanlı (kB) yerine 1024 tabanlı (KiB) göster. */
    val binaryUnits = MutableStateFlow(true)
    val confirmDelete = MutableStateFlow(true)
    /** Silinenler önce çöp kutusuna gider. */
    val useTrash = MutableStateFlow(true)
    /** Çöptekiler kaç gün sonra kalıcı silinsin (0 = hiçbir zaman). */
    val trashDays = MutableStateFlow(30)
    /** Klasörlerin toplam boyutunu listede göster. */
    val showFolderSize = MutableStateFlow(false)
    /** Açılış klasörü. */
    val homeDir = MutableStateFlow(defaultHome())
    /** Son açık klasörü hatırla ve oradan başla. */
    val rememberLastDir = MutableStateFlow(true)
    val lastDir = MutableStateFlow(defaultHome())

    // ---------------------------------------------------------------- arşiv
    /** Arşive dokununca: "menu" (ZArchiver gibi seçenek menüsü) | "open" (doğrudan içine gir) */
    val archiveTapAction = MutableStateFlow("menu")
    val defaultArchiveType = MutableStateFlow(ArchiveType.SEVEN_Z)
    val defaultLevel = MutableStateFlow(5)
    /** zip adları için kodlama; "auto" = otomatik. */
    val archiveCharset = MutableStateFlow("auto")
    /** Çıkarınca hedef klasörü aç. */
    val openAfterExtract = MutableStateFlow(false)
    /** Sıkıştırma/çıkarma için kullanılacak iş parçacığı (0 = otomatik). */
    val threads = MutableStateFlow(0)

    // ---------------------------------------------------------------- kısayollar
    val bookmarks = MutableStateFlow<List<Bookmark>>(emptyList())
    val recentDirs = MutableStateFlow<List<String>>(emptyList())
    /** Son kullanılan şifreler bellekte tutulmaz (güvenlik). */

    fun init(context: Context) {
        sp = context.getSharedPreferences("adt_files", Context.MODE_PRIVATE)
        themeMode.value = sp.getString("themeMode", "system")!!
        accent.value = sp.getInt("accent", 0xFF18B36B.toInt())
        pureBlack.value = sp.getBoolean("pureBlack", false)
        corner.value = sp.getInt("corner2", DEFAULT_CORNER)
        fontScale.value = sp.getFloat("fontScale", 1f)
        reduceMotion.value = sp.getBoolean("reduceMotion", false)
        haptics.value = sp.getBoolean("haptics", true)
        showHidden.value = sp.getBoolean("showHidden", false)
        sort.value = SortSpec(
            by = runCatching { SortBy.valueOf(sp.getString("sortBy", "NAME")!!) }.getOrDefault(SortBy.NAME),
            ascending = sp.getBoolean("sortAsc", true),
            foldersFirst = sp.getBoolean("foldersFirst", true),
        )
        viewMode.value = sp.getString("viewMode", "list")!!
        showThumbnails.value = sp.getBoolean("thumbs", true)
        showFolderCount.value = sp.getBoolean("folderCount", true)
        binaryUnits.value = sp.getBoolean("binaryUnits", true)
        confirmDelete.value = sp.getBoolean("confirmDelete", true)
        useTrash.value = sp.getBoolean("useTrash", true)
        trashDays.value = sp.getInt("trashDays", 30)
        showFolderSize.value = sp.getBoolean("folderSize", false)
        homeDir.value = sp.getString("homeDir", defaultHome())!!
        rememberLastDir.value = sp.getBoolean("rememberLastDir", true)
        lastDir.value = sp.getString("lastDir", homeDir.value)!!
        archiveTapAction.value = sp.getString("archiveTap", "menu")!!
        defaultArchiveType.value = runCatching { ArchiveType.valueOf(sp.getString("archType", "SEVEN_Z")!!) }.getOrDefault(ArchiveType.SEVEN_Z)
        defaultLevel.value = sp.getInt("level", 5)
        archiveCharset.value = sp.getString("charset", "auto")!!
        openAfterExtract.value = sp.getBoolean("openAfterExtract", false)
        threads.value = sp.getInt("threads", 0)
        bookmarks.value = runCatching {
            val arr = JSONArray(sp.getString("bookmarks", "[]"))
            (0 until arr.length()).map { arr.getJSONObject(it).let { o -> Bookmark(o.getString("p"), o.getString("l")) } }
        }.getOrDefault(emptyList())
        recentDirs.value = runCatching {
            val arr = JSONArray(sp.getString("recent", "[]"))
            (0 until arr.length()).map { arr.getString(it) }
        }.getOrDefault(emptyList())
    }

    fun defaultHome(): String = Environment.getExternalStorageDirectory().absolutePath

    private fun edit(block: SharedPreferences.Editor.() -> Unit) {
        if (::sp.isInitialized) sp.edit().apply(block).apply()
    }

    fun setThemeMode(v: String) { themeMode.value = v; edit { putString("themeMode", v) } }
    fun setAccent(v: Int) { accent.value = v; edit { putInt("accent", v) } }
    fun setPureBlack(v: Boolean) { pureBlack.value = v; edit { putBoolean("pureBlack", v) } }
    fun setCorner(v: Int) { corner.value = v; edit { putInt("corner2", v) } }
    fun setFontScale(v: Float) { fontScale.value = v; edit { putFloat("fontScale", v) } }
    fun setReduceMotion(v: Boolean) { reduceMotion.value = v; edit { putBoolean("reduceMotion", v) } }
    fun setHaptics(v: Boolean) { haptics.value = v; edit { putBoolean("haptics", v) } }
    fun setShowHidden(v: Boolean) { showHidden.value = v; edit { putBoolean("showHidden", v) } }
    fun setSort(v: SortSpec) {
        sort.value = v
        edit { putString("sortBy", v.by.name); putBoolean("sortAsc", v.ascending); putBoolean("foldersFirst", v.foldersFirst) }
    }
    fun setViewMode(v: String) { viewMode.value = v; edit { putString("viewMode", v) } }
    fun setShowThumbnails(v: Boolean) { showThumbnails.value = v; edit { putBoolean("thumbs", v) } }
    fun setShowFolderCount(v: Boolean) { showFolderCount.value = v; edit { putBoolean("folderCount", v) } }
    fun setBinaryUnits(v: Boolean) { binaryUnits.value = v; edit { putBoolean("binaryUnits", v) } }
    fun setConfirmDelete(v: Boolean) { confirmDelete.value = v; edit { putBoolean("confirmDelete", v) } }
    fun setUseTrash(v: Boolean) { useTrash.value = v; edit { putBoolean("useTrash", v) } }
    fun setTrashDays(v: Int) { trashDays.value = v; edit { putInt("trashDays", v) } }
    fun setShowFolderSize(v: Boolean) { showFolderSize.value = v; edit { putBoolean("folderSize", v) } }
    fun setHomeDir(v: String) { homeDir.value = v; edit { putString("homeDir", v) } }
    fun setRememberLastDir(v: Boolean) { rememberLastDir.value = v; edit { putBoolean("rememberLastDir", v) } }
    fun setLastDir(v: String) { lastDir.value = v; edit { putString("lastDir", v) } }
    fun setArchiveTapAction(v: String) { archiveTapAction.value = v; edit { putString("archiveTap", v) } }
    fun setDefaultArchiveType(v: ArchiveType) { defaultArchiveType.value = v; edit { putString("archType", v.name) } }
    fun setDefaultLevel(v: Int) { defaultLevel.value = v; edit { putInt("level", v) } }
    fun setArchiveCharset(v: String) { archiveCharset.value = v; edit { putString("charset", v) } }
    fun setOpenAfterExtract(v: Boolean) { openAfterExtract.value = v; edit { putBoolean("openAfterExtract", v) } }
    fun setThreads(v: Int) { threads.value = v; edit { putInt("threads", v) } }

    fun isBookmarked(path: String) = bookmarks.value.any { it.path == path }

    fun toggleBookmark(path: String, label: String = java.io.File(path).name.ifEmpty { path }) {
        val list = bookmarks.value
        setBookmarks(if (list.any { it.path == path }) list.filterNot { it.path == path } else list + Bookmark(path, label))
    }

    fun setBookmarks(list: List<Bookmark>) {
        bookmarks.value = list
        edit {
            val arr = JSONArray()
            list.forEach { arr.put(JSONObject().put("p", it.path).put("l", it.label)) }
            putString("bookmarks", arr.toString())
        }
    }

    /** Ziyaret edilen klasörü "son klasörler" listesinin başına ekler (en fazla 15). */
    fun pushRecent(path: String) {
        val list = (listOf(path) + recentDirs.value.filterNot { it == path }).take(15)
        recentDirs.value = list
        edit { putString("recent", JSONArray(list).toString()) }
    }

    fun clearRecent() { recentDirs.value = emptyList(); edit { putString("recent", "[]") } }

    /** Salt okunur görünüm (yardımcı). */
    fun <T> ro(f: MutableStateFlow<T>): StateFlow<T> = f.asStateFlow()
}

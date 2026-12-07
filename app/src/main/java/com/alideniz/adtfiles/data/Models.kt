package com.alideniz.adtfiles.data

import androidx.compose.runtime.Immutable

/** Dosyanın görünen türü: simge, renk ve "nasıl açılır" kararı buna göre verilir. */
enum class FileKind { FOLDER, ARCHIVE, IMAGE, VIDEO, AUDIO, TEXT, CODE, PDF, DOC, SHEET, SLIDE, APK, FONT, EBOOK, OTHER }

/** Dosya sistemindeki tek bir öğe. [path] her zaman mutlak yoldur. */
@Immutable
data class FileItem(
    val path: String,
    val name: String,
    val isDir: Boolean,
    /** Bayt; klasörde 0. */
    val size: Long,
    /** Son değişiklik, epoch ms. */
    val modified: Long,
    val hidden: Boolean,
    /** Klasördeki öğe sayısı; bilinmiyorsa ya da dosyaysa -1. */
    val childCount: Int = -1,
    val kind: FileKind,
    /** Küçük harf uzantı ("tar.gz" gibi bileşik uzantılar dahil), yoksa "". */
    val ext: String,
    val canRead: Boolean = true,
    val canWrite: Boolean = true,
    val isSymlink: Boolean = false,
)

enum class SortBy { NAME, SIZE, DATE, TYPE }

@Immutable
data class SortSpec(
    val by: SortBy = SortBy.NAME,
    val ascending: Boolean = true,
    val foldersFirst: Boolean = true,
)

/** Telefon belleği, SD kart, USB bellek. */
@Immutable
data class StorageVolumeInfo(
    val path: String,
    val label: String,
    val totalBytes: Long,
    val freeBytes: Long,
    val isPrimary: Boolean,
    val isRemovable: Boolean,
)

/** Kısayol / yer imi. */
@Immutable
data class Bookmark(val path: String, val label: String)

/** Panodaki dosyalar (kopyala / kes). */
@Immutable
data class Clipboard(val paths: List<String>, val cut: Boolean)

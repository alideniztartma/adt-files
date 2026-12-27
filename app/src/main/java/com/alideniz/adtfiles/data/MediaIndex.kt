package com.alideniz.adtfiles.data

import android.content.Context
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Telefonun tamamındaki dosyaların türe göre toplandığı kümeler. */
enum class Category(val label: String, val kinds: Set<FileKind>) {
    IMAGE("Görseller", setOf(FileKind.IMAGE)),
    VIDEO("Videolar", setOf(FileKind.VIDEO)),
    AUDIO("Sesler", setOf(FileKind.AUDIO)),
    DOC("Belgeler", setOf(FileKind.TEXT, FileKind.PDF, FileKind.DOC, FileKind.SHEET, FileKind.SLIDE, FileKind.EBOOK)),
    ARCHIVE("Arşivler", setOf(FileKind.ARCHIVE)),
    APK("APK'lar", setOf(FileKind.APK)),
}

/**
 * Depolamayı taramadan, sistemin medya dizininden okur: on binlerce dosyada bile bir saniyenin altındadır.
 * Boyut ve tarih de dizinden gelir; hiçbir dosyaya tek tek sorulmaz.
 */
object MediaIndex {
    private inline fun scan(context: Context, vararg cols: String, each: (android.database.Cursor) -> Unit) {
        context.contentResolver.query(
            MediaStore.Files.getContentUri("external"), cols, null, null,
            MediaStore.Files.FileColumns.DATE_MODIFIED + " DESC",
        )?.use { c -> while (c.moveToNext()) each(c) }
    }

    private fun hiddenPath(p: String) = p.contains("/.")

    @Suppress("DEPRECATION") // tüm dosyalara erişim izniyle gerçek yol gerekli
    private const val DATA = MediaStore.Files.FileColumns.DATA

    suspend fun counts(context: Context, showHidden: Boolean): Map<Category, Int> = withContext(Dispatchers.IO) {
        val n = IntArray(Category.entries.size)
        val byKind = Category.entries.flatMap { c -> c.kinds.map { it to c.ordinal } }.toMap()
        var i = 0
        scan(context, DATA) { c ->
            if (i++ and 0x3FF == 0) ensureActive()
            val path = c.getString(0) ?: return@scan
            if (!showHidden && hiddenPath(path)) return@scan
            byKind[FileRepo.kindOf(path.substringAfterLast('/'), false)]?.let { n[it]++ }
        }
        Category.entries.associateWith { n[it.ordinal] }
    }

    suspend fun load(context: Context, category: Category, showHidden: Boolean): List<FileItem> = withContext(Dispatchers.IO) {
        val out = ArrayList<FileItem>()
        var i = 0
        scan(context, DATA, MediaStore.Files.FileColumns.SIZE, MediaStore.Files.FileColumns.DATE_MODIFIED, MediaStore.Files.FileColumns.MIME_TYPE) { c ->
            if (i++ and 0x3FF == 0) ensureActive()
            val path = c.getString(0) ?: return@scan
            if (!showHidden && hiddenPath(path)) return@scan
            val name = path.substringAfterLast('/')
            val kind = FileRepo.kindOf(name, false)
            // Türü ve boyutu olmayan kayıt "x.zip" adlı bir klasör olabilir
            if (kind !in category.kinds || (c.isNull(3) && c.isNull(1))) return@scan
            out.add(
                FileItem(
                    path = path, name = name, isDir = false,
                    size = if (c.isNull(1)) 0L else c.getLong(1),
                    modified = if (c.isNull(2)) 0L else c.getLong(2) * 1000L,
                    hidden = name.startsWith("."), kind = kind, ext = FileRepo.extOf(name),
                ),
            )
        }
        out
    }
}

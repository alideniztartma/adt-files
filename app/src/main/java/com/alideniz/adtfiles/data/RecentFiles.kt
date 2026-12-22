package com.alideniz.adtfiles.data

import android.content.Context
import android.provider.MediaStore
import com.alideniz.adtfiles.core.TR_LOCALE
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

/** Son değişen dosyalar: tüm depolamayı taramak yerine sistemin medya dizininden okunur. */
object RecentFiles {
    private const val LIMIT = 300

    suspend fun load(context: Context, showHidden: Boolean): List<FileItem> = withContext(Dispatchers.IO) {
        @Suppress("DEPRECATION") // tüm dosyalara erişim izniyle gerçek yol gerekli
        val data = MediaStore.Files.FileColumns.DATA
        val out = ArrayList<FileItem>()
        context.contentResolver.query(
            MediaStore.Files.getContentUri("external"),
            arrayOf(data),
            null, null,
            MediaStore.Files.FileColumns.DATE_MODIFIED + " DESC",
        )?.use { c ->
            while (out.size < LIMIT && c.moveToNext()) {
                ensureActive()
                val path = c.getString(0) ?: continue
                if (!showHidden && path.contains("/.")) continue
                val f = File(path)
                if (!f.isFile) continue // klasörler ve silinmiş kayıtlar
                out.add(FileRepo.toItem(f))
            }
        }
        out.sortedByDescending { it.modified }
    }

    private val DAY_NAME = DateTimeFormatter.ofPattern("d MMMM EEEE", TR_LOCALE)
    private val MONTH_NAME = DateTimeFormatter.ofPattern("MMMM yyyy", TR_LOCALE)

    /** "Bugün", "Dün", "18 Aralık Cuma" (son bir hafta), daha eskiler "Kasım 2026". */
    fun dayLabel(ms: Long, today: LocalDate = LocalDate.now(), zone: ZoneId = ZoneId.systemDefault()): String {
        val d = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()
        val days = ChronoUnit.DAYS.between(d, today)
        return when {
            days <= 0L -> "Bugün"
            days == 1L -> "Dün"
            days < 7L -> d.format(DAY_NAME)
            else -> d.format(MONTH_NAME)
        }
    }
}

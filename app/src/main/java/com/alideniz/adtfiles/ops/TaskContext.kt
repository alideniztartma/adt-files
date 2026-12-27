package com.alideniz.adtfiles.ops

/**
 * Uzun süren her işin (kopyala, sil, sıkıştır, çıkar, sağlama toplamı…) çalışırken
 * dış dünyayla konuştuğu arayüz. [TaskManager] bunu uygular; arşiv motoru ve dosya
 * işlemleri yalnızca bu arayüzü görür, arayüz kodunu bilmez.
 */
interface TaskContext {
    /** İlerleme bildir. [total] <= 0 ise belirsiz ilerleme. [current] o an işlenen dosyanın adı. */
    fun progress(done: Long, total: Long, current: String = "")

    /** İşlem kullanıcı tarafından iptal edildiyse true. Uzun döngüler sık sık kontrol etmeli. */
    val isCancelled: Boolean

    /** İptal edildiyse [kotlinx.coroutines.CancellationException] fırlatır. */
    fun ensureActive() {
        if (isCancelled) throw kotlinx.coroutines.CancellationException("İptal edildi")
    }

    /**
     * Aynı adlı öğe var: kullanıcıya sorar (ya da önceki "hepsine uygula" kararını döner). [detail] iki dosyanın
     * boyutu ve tarihidir: kullanıcı hangisinin yeni olduğunu görerek seçer.
     */
    suspend fun askConflict(name: String, isDir: Boolean, detail: ConflictDetail? = null): ConflictDecision

    /**
     * Arşiv şifre istiyor. [wrongBefore] true ise önceki şifre yanlıştı.
     * Kullanıcı vazgeçerse null döner (iş iptal edilmeli).
     */
    suspend fun askPassword(archiveName: String, wrongBefore: Boolean): String?

    /** İşe devam edilsin mi (ör. zip bombası şüphesi)? Sorulamıyorsa false: güvenli taraf durmaktır. */
    suspend fun askConfirm(title: String, message: String, confirm: String): Boolean = false

    /** Bu iş öğeleri çöpe taşıdı: bitince "Geri al" sunulur. */
    fun trashed(keys: List<String>) {}

    /** Bitince kullanıcıya gösterilecek kısa not (ör. "3 dosya atlandı"). */
    fun note(message: String)
}

enum class ConflictAction {
    OVERWRITE, SKIP, RENAME, CANCEL,
    /** Gelen daha yeniyse üzerine yaz, değilse atla. [settle] ile çözülür. */
    NEWER;

    /** [NEWER]'ı bu çift için kesin karara çevirir. Tarihi bilinmeyen dosyada güvenli taraf atlamaktır. */
    fun settle(d: ConflictDetail?): ConflictAction = when {
        this != NEWER -> this
        // FAT/exFAT tarihi 2 saniye hassasiyetle tutar
        d != null && d.oldModified > 0 && d.newModified > d.oldModified + 2000 -> OVERWRITE
        else -> SKIP
    }
}

/** Çakışan iki dosya: diskteki (old) ve gelen (new). Bilinmeyen -1. */
data class ConflictDetail(val oldSize: Long, val oldModified: Long, val newSize: Long, val newModified: Long)

data class ConflictDecision(val action: ConflictAction, val applyToAll: Boolean = false)

/** Çakışma ayarı: ASK ise [TaskContext.askConflict] ile sorulur. */
enum class OverwriteMode { ASK, OVERWRITE, SKIP, RENAME }

/** İş türü: bildirim simgesi ve başlıklar için. */
enum class TaskKind { COPY, MOVE, DELETE, COMPRESS, EXTRACT, ARCHIVE_EDIT, TEST, CHECKSUM, INSTALL, SEARCH, TRASH, RESTORE, OTHER }

enum class TaskStatus { RUNNING, DONE, FAILED, CANCELLED }

/** Arayüzün gösterdiği iş durumu. */
data class TaskState(
    val id: Long,
    val kind: TaskKind,
    val title: String,
    val status: TaskStatus = TaskStatus.RUNNING,
    val done: Long = 0,
    val total: Long = 0,
    val current: String = "",
    val startedAt: Long = System.currentTimeMillis(),
    /** Hata ya da bitiş notları. */
    val message: String? = null,
    /** İş kullanıcıdan cevap bekliyorsa dolu. */
    val question: TaskQuestion? = null,
    /** İş bitince açılabilecek yol (ör. çıkarılan klasör, oluşan arşiv). */
    val resultPath: String? = null,
    /** Bu işin çöpe taşıdıkları ("Geri al" için). */
    val trashKeys: List<String> = emptyList(),
) {
    val fraction: Float? get() = if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else null
}

sealed interface TaskQuestion {
    data class Conflict(val name: String, val isDir: Boolean, val detail: ConflictDetail? = null) : TaskQuestion
    data class Password(val archiveName: String, val wrongBefore: Boolean) : TaskQuestion
    data class Confirm(val title: String, val message: String, val confirm: String) : TaskQuestion
}

/** Cevaplar: [TaskManager.answer] ile verilir. */
sealed interface TaskAnswer {
    data class Conflict(val decision: ConflictDecision) : TaskAnswer
    data class Password(val password: String?) : TaskAnswer
    data class Confirm(val yes: Boolean) : TaskAnswer
}

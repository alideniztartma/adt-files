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

    /** Aynı adlı öğe var: kullanıcıya sorar (ya da önceki "hepsine uygula" kararını döner). */
    suspend fun askConflict(name: String, isDir: Boolean): ConflictDecision

    /**
     * Arşiv şifre istiyor. [wrongBefore] true ise önceki şifre yanlıştı.
     * Kullanıcı vazgeçerse null döner (iş iptal edilmeli).
     */
    suspend fun askPassword(archiveName: String, wrongBefore: Boolean): String?

    /** Bitince kullanıcıya gösterilecek kısa not (ör. "3 dosya atlandı"). */
    fun note(message: String)
}

enum class ConflictAction { OVERWRITE, SKIP, RENAME, CANCEL }

data class ConflictDecision(val action: ConflictAction, val applyToAll: Boolean = false)

/** Çakışma ayarı: ASK ise [TaskContext.askConflict] ile sorulur. */
enum class OverwriteMode { ASK, OVERWRITE, SKIP, RENAME }

/** İş türü: bildirim simgesi ve başlıklar için. */
enum class TaskKind { COPY, MOVE, DELETE, COMPRESS, EXTRACT, ARCHIVE_EDIT, TEST, CHECKSUM, INSTALL, SEARCH, OTHER }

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
) {
    val fraction: Float? get() = if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else null
}

sealed interface TaskQuestion {
    data class Conflict(val name: String, val isDir: Boolean) : TaskQuestion
    data class Password(val archiveName: String, val wrongBefore: Boolean) : TaskQuestion
}

/** Cevaplar: [TaskManager.answer] ile verilir. */
sealed interface TaskAnswer {
    data class Conflict(val decision: ConflictDecision) : TaskAnswer
    data class Password(val password: String?) : TaskAnswer
}

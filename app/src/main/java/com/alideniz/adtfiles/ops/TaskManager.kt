package com.alideniz.adtfiles.ops

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.alideniz.adtfiles.archive.PasswordRequiredException
import com.alideniz.adtfiles.archive.UnsupportedArchiveException
import com.alideniz.adtfiles.archive.WrongPasswordException
import com.alideniz.adtfiles.core.TempFiles
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.FileNotFoundException
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/** Uzun süren işlerin (kopyala, sil, sıkıştır, çıkar…) yöneticisi. Arayüz [tasks] akışını dinler. */
object TaskManager {
    private var app: Context? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val ids = AtomicLong(0)
    private val runs = ConcurrentHashMap<Long, Run>()

    private val _tasks = MutableStateFlow<List<TaskState>>(emptyList())
    /** Tüm işler; en yeni sonda. */
    val tasks: StateFlow<List<TaskState>> = _tasks.asStateFlow()

    private val _finished = MutableSharedFlow<TaskState>(extraBufferCapacity = 32)
    /** Biten / başarısız / iptal edilen iş olayları. */
    val finished: SharedFlow<TaskState> = _finished.asSharedFlow()

    fun init(context: Context) {
        app = context.applicationContext
    }

    private fun update(id: Long, f: (TaskState) -> TaskState) {
        _tasks.update { list -> list.map { if (it.id == id) f(it) else it } }
    }

    private fun stateOf(id: Long): TaskState? = _tasks.value.firstOrNull { it.id == id }

    /** Bir işin TaskContext uygulaması. */
    private class Run(val id: Long) : TaskContext {
        @Volatile var job: Job? = null
        @Volatile var cancelRequested = false
        @Volatile var pending: CompletableDeferred<TaskAnswer>? = null
        @Volatile var stickyConflict: ConflictDecision? = null
        @Volatile private var lastEmit = 0L
        val notes = ArrayList<String>()

        override val isCancelled: Boolean
            get() = cancelRequested || job?.isCancelled == true

        override fun progress(done: Long, total: Long, current: String) {
            val now = System.nanoTime()
            val finished = total > 0 && done >= total
            if (!finished && now - lastEmit < 60_000_000L) return // ~16 güncelleme/sn yeter
            lastEmit = now
            update(id) { it.copy(done = done, total = total, current = current) }
        }

        private suspend fun ask(q: TaskQuestion): TaskAnswer {
            val d = CompletableDeferred<TaskAnswer>()
            pending = d
            update(id) { it.copy(question = q) }
            try {
                return d.await()
            } finally {
                pending = null
                update(id) { it.copy(question = null) }
            }
        }


        override suspend fun askConflict(name: String, isDir: Boolean, detail: ConflictDetail?): ConflictDecision {
            stickyConflict?.let { return it }
            if (isCancelled) throw CancellationException("İptal edildi")
            val a = ask(TaskQuestion.Conflict(name, isDir, detail))
            val decision = (a as? TaskAnswer.Conflict)?.decision ?: ConflictDecision(ConflictAction.CANCEL)
            if (decision.applyToAll && decision.action != ConflictAction.CANCEL) stickyConflict = decision
            return decision
        }

        override suspend fun askPassword(archiveName: String, wrongBefore: Boolean): String? {
            if (isCancelled) throw CancellationException("İptal edildi")
            val a = ask(TaskQuestion.Password(archiveName, wrongBefore))
            return (a as? TaskAnswer.Password)?.password
        }

        override suspend fun askConfirm(title: String, message: String, confirm: String): Boolean {
            if (isCancelled) throw CancellationException("İptal edildi")
            val a = ask(TaskQuestion.Confirm(title, message, confirm))
            return (a as? TaskAnswer.Confirm)?.yes == true
        }

        override fun trashed(keys: List<String>) {
            update(id) { it.copy(trashKeys = it.trashKeys + keys) }
        }

        override fun note(message: String) {
            synchronized(notes) { notes.add(message) }
        }

        fun notesText(): String? = synchronized(notes) { if (notes.isEmpty()) null else notes.joinToString("\n") }
    }

    /**
     * Yeni iş başlat. [block] uygulama kapsamında IO iş parçacığında çalışır; dönüşü sonuç yoludur.
     * Dönen değer işin kimliğidir.
     */
    fun start(kind: TaskKind, title: String, block: suspend TaskContext.() -> String?): Long {
        val id = ids.incrementAndGet()
        val run = Run(id)
        runs[id] = run
        _tasks.update { it + TaskState(id = id, kind = kind, title = title) }
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val result = run.block()
                if (run.isCancelled) {
                    finish(id, TaskStatus.CANCELLED, "İptal edildi", null)
                } else {
                    finish(id, TaskStatus.DONE, run.notesText(), result)
                }
            } catch (e: CancellationException) {
                finish(id, TaskStatus.CANCELLED, e.message?.takeIf { it.isNotBlank() && it != "StandaloneCoroutine was cancelled" } ?: "İptal edildi", null)
            } catch (e: Throwable) {
                val msg = friendlyMessage(e)
                val notes = run.notesText()
                finish(id, TaskStatus.FAILED, if (notes != null) "$msg\n$notes" else msg, null)
            }
        }
        run.job = job
        job.start()
        startService()
        return id
    }

    private fun finish(id: Long, status: TaskStatus, message: String?, resultPath: String?) {
        runs.remove(id)
        TempFiles.settle()
        update(id) {
            it.copy(
                status = status,
                message = message,
                resultPath = resultPath,
                question = null,
                done = if (status == TaskStatus.DONE && it.total > 0) it.total else it.done,
            )
        }
        stateOf(id)?.let { _finished.tryEmit(it) }
    }

    private fun startService() {
        val ctx = app ?: return
        try {
            ContextCompat.startForegroundService(ctx, Intent(ctx, OpsService::class.java))
        } catch (_: Throwable) {
            // Arka plandan ön plan hizmeti başlatılamadı (Android 12+); iş yine de sürer.
        }
    }

    fun cancel(id: Long) {
        val run = runs[id] ?: return
        run.cancelRequested = true
        update(id) { if (it.status == TaskStatus.RUNNING) it.copy(current = "İptal ediliyor…") else it }
        run.pending?.complete(TaskAnswer.Conflict(ConflictDecision(ConflictAction.CANCEL)))
        run.job?.cancel(CancellationException("İptal edildi"))
    }

    fun answer(id: Long, answer: TaskAnswer) {
        runs[id]?.pending?.complete(answer)
    }

    fun dismiss(id: Long) {
        _tasks.update { list -> list.filterNot { it.id == id && it.status != TaskStatus.RUNNING } }
    }

    fun clearFinished() {
        _tasks.update { list -> list.filter { it.status == TaskStatus.RUNNING } }
    }

    /** Çalışan iş var mı (OpsService için). */
    internal fun runningTasks(): List<TaskState> = _tasks.value.filter { it.status == TaskStatus.RUNNING }

    private fun friendlyMessage(e: Throwable): String {
        val raw = e.message.orEmpty()
        return when {
            e is WrongPasswordException -> "Şifre yanlış"
            e is PasswordRequiredException -> "Şifre gerekli"
            e is UnsupportedArchiveException -> raw.ifBlank { "Desteklenmeyen arşiv biçimi" }
            e is OutOfMemoryError -> "Bellek yetersiz"
            raw.contains("ENOSPC") -> "Depolama alanı dolu"
            raw.contains("EROFS") -> "Hedef salt okunur"
            raw.contains("EACCES") || raw.contains("EPERM") -> "Erişim izni yok: " + raw.substringBefore(':').trim()
            raw.contains("ENOENT") -> "Dosya bulunamadı: " + raw.substringBefore(':').trim()
            e is SecurityException -> "Erişim izni yok" + if (raw.isNotBlank()) " ($raw)" else ""
            e is FileNotFoundException -> "Dosya bulunamadı ya da açılamadı" + if (raw.isNotBlank()) ": $raw" else ""
            e is java.util.zip.ZipException -> "Arşiv bozuk ya da desteklenmiyor" + if (raw.isNotBlank()) " ($raw)" else ""
            e is IOException -> raw.ifBlank { "Okuma/yazma hatası" }
            else -> raw.ifBlank { e.javaClass.simpleName }
        }
    }
}

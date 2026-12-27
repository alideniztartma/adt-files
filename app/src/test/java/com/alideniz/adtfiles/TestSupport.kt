package com.alideniz.adtfiles

import com.alideniz.adtfiles.ops.ConflictAction
import com.alideniz.adtfiles.ops.ConflictDecision
import com.alideniz.adtfiles.ops.TaskContext
import java.io.File
import java.util.Random

/** Kullanıcının yerine cevap veren iş bağlamı. */
class FakeCtx(
    private val conflict: ConflictAction = ConflictAction.CANCEL,
    private val applyAll: Boolean = true,
    private val passwords: List<String?> = emptyList(),
    private val confirm: Boolean = false,
    /** Bu kadar bayt işlendikten sonra iptal edilir. */
    private val cancelAfter: Long = Long.MAX_VALUE,
) : TaskContext {
    val notes = ArrayList<String>()
    val conflicts = ArrayList<String>()
    val asked = ArrayList<Boolean>()
    var confirms = 0
    @Volatile var cancelled = false

    override fun progress(done: Long, total: Long, current: String) { if (done >= cancelAfter) cancelled = true }
    override val isCancelled: Boolean get() = cancelled
    override suspend fun askConflict(name: String, isDir: Boolean, detail: com.alideniz.adtfiles.ops.ConflictDetail?): ConflictDecision {
        conflicts.add(name)
        return ConflictDecision(conflict, applyAll)
    }
    override suspend fun askPassword(archiveName: String, wrongBefore: Boolean): String? {
        asked.add(wrongBefore)
        return passwords.getOrNull(asked.size - 1)
    }
    override suspend fun askConfirm(title: String, message: String, confirm: String): Boolean { confirms++; return this.confirm }
    override fun note(message: String) { notes.add(message) }
}

fun File.put(rel: String, text: String = rel): File = File(this, rel).also { it.parentFile?.mkdirs(); it.writeText(text) }

fun File.putRandom(rel: String, size: Int, seed: Long = 7): File =
    File(this, rel).also { f -> f.parentFile?.mkdirs(); f.writeBytes(ByteArray(size).also { Random(seed).nextBytes(it) }) }

/** Ağacın içeriği: göreli yol → içerik özeti (klasörde "/"). */
fun File.tree(): Map<String, String> = walkTopDown().filter { it != this }.associate {
    it.relativeTo(this).path to if (it.isDirectory) "/" else it.readBytes().contentHashCode().toString() + ":" + it.length()
}.toSortedMap()

fun File.names(): List<String> = walkTopDown().filter { it != this }.map { it.relativeTo(this).path }.sorted().toList()

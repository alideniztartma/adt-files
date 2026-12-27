package com.alideniz.adtfiles

import android.os.Environment
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.alideniz.adtfiles.archive.ArchiveEngine
import com.alideniz.adtfiles.archive.ArchiveType
import com.alideniz.adtfiles.archive.CompressOptions
import com.alideniz.adtfiles.archive.ExtractOptions
import com.alideniz.adtfiles.data.FileRepo
import com.alideniz.adtfiles.data.SortSpec
import com.alideniz.adtfiles.ops.ConflictAction
import com.alideniz.adtfiles.ops.ConflictDecision
import com.alideniz.adtfiles.ops.FileOps
import com.alideniz.adtfiles.ops.TaskContext
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.Random

/** Gerçek Android'de (öykünücü ya da telefon) motorun hızı ve doğruluğu. Sonuçlar "HIZ" etiketiyle günlüğe yazılır. */
@RunWith(AndroidJUnit4::class)
class DeviceSpeedTest {
    private val ctx = object : TaskContext {
        override fun progress(done: Long, total: Long, current: String) {}
        override val isCancelled = false
        override suspend fun askConflict(name: String, isDir: Boolean) = ConflictDecision(ConflictAction.OVERWRITE, true)
        override suspend fun askPassword(archiveName: String, wrongBefore: Boolean): String? = null
        override fun note(message: String) {}
    }
    private val root = File(Environment.getExternalStorageDirectory(), "hiz-denemesi")
    private val small = File(root, "kucuk")
    private val big = File(root, "buyuk")

    @Before fun setUp() {
        root.deleteRecursively()
        val r = Random(1)
        val b = ByteArray(1000)
        for (i in 0 until SMALL) {
            val f = File(small, "k${i / 250}/dosya_$i.txt").also { it.parentFile!!.mkdirs() }
            for (j in b.indices) b[j] = (r.nextInt(20) + 65).toByte()
            f.writeBytes(b)
        }
        big.mkdirs()
        val m = ByteArray(1 shl 20)
        File(big, "a.bin").outputStream().use { o -> repeat(60) { k -> if (k % 2 == 0) r.nextBytes(m) else m.fill(k.toByte()); o.write(m) } }
    }

    @After fun tearDown() { root.deleteRecursively() }

    private fun <T> time(name: String, block: suspend () -> T): T {
        val s = System.nanoTime()
        val v = runBlocking { block() }
        Log.i("HIZ", "%-26s %6d ms".format(name, (System.nanoTime() - s) / 1_000_000))
        return v
    }

    @Test fun motor() {
        time("listele $SMALL (ilk)") { FileRepo.search(small.path, "dosya", false, {}, { false }) }
        val flat = File(root, "duz").also { d -> d.mkdirs(); repeat(5000) { File(d, "resim ($it).jpg").createNewFile() } }
        repeat(2) { time("tek klasör 5000 listele") { FileRepo.list(flat.path, false, SortSpec(), false) } }
        time("klasör boyutu") { FileRepo.dirStats(small.path) }
        time("kopyala $SMALL küçük") { FileOps.copy(listOf(small.path), "$root/kopya", false, ctx) }
        val types = listOf(ArchiveType.ZIP, ArchiveType.SEVEN_Z, ArchiveType.TAR_ZST, ArchiveType.TAR_GZ)
        for (t in types) {
            val a = time("${t.ext} oluştur $SMALL küçük") { ArchiveEngine.create(listOf(small.path), "$root/k.${t.ext}", CompressOptions(t), ctx) }
            time("${t.ext} listele") { ArchiveEngine.open(a) }
            val n = time("${t.ext} çıkar $SMALL") { ArchiveEngine.extract(a, ExtractOptions("$root/c-${t.ext}"), ctx) }
            assertEquals(SMALL, n)
        }
        for (t in listOf(ArchiveType.ZIP, ArchiveType.SEVEN_Z)) {
            val a = time("${t.ext} oluştur 60 MB") { ArchiveEngine.create(listOf(big.path), "$root/b.${t.ext}", CompressOptions(t), ctx) }
            time("${t.ext} çıkar 60 MB") { ArchiveEngine.extract(a, ExtractOptions("$root/d-${t.ext}"), ctx) }
        }
        time("kopyala 60 MB") { FileOps.copy(listOf(big.path), "$root/kopya", false, ctx) }
        time("sil (hepsi)") { FileOps.delete(listOf("$root/kopya"), ctx) }
    }

    private companion object { const val SMALL = 2000 }
}

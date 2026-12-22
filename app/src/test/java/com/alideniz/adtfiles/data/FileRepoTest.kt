package com.alideniz.adtfiles.data

import com.alideniz.adtfiles.FakeCtx
import com.alideniz.adtfiles.core.TempFiles
import com.alideniz.adtfiles.core.TrashBin
import com.alideniz.adtfiles.ops.FileOps
import com.alideniz.adtfiles.put
import com.alideniz.adtfiles.ui.components.foldForSearch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.time.LocalDate
import java.time.ZoneOffset

@RunWith(RobolectricTestRunner::class)
class FileRepoTest {
    @get:Rule val tmp = TemporaryFolder()
    private val root get() = tmp.root

    @Before fun setUp() { TrashStore.rootOverride = root }
    @After fun tearDown() { TrashStore.rootOverride = null }

    private fun list(sort: SortSpec = SortSpec(), hidden: Boolean = false) =
        runBlocking { FileRepo.list(root.path, hidden, sort, countChildren = true) }.map { it.name }

    @Test fun listeleme() {
        root.put("b10.txt"); root.put("b2.txt", "uzun içerik"); root.put(".gizli"); root.put("z/1"); root.put("a/1"); root.put("a/2")
        TrashBin(root).put(root.put("silinen"), 1)
        val temp = TempFiles.create(root).also { it.writeText("x") }
        assertEquals(listOf("a", "z", "b2.txt", "b10.txt"), list())
        assertEquals("çöp ve geçici dosya gizliler açıkken de görünmez", listOf("a", "z", ".gizli", "b2.txt", "b10.txt"), list(hidden = true))
        assertEquals(listOf("a", "z", "b2.txt", "b10.txt"), list(SortSpec(SortBy.SIZE, ascending = false)))
        TempFiles.release(temp)
    }

    @Test fun onBinDosyaHizliListelenir() {
        repeat(10_000) { File(root, "dosya $it.jpg").createNewFile() }
        list() // ısınma
        val t = System.nanoTime()
        val names = list()
        val ms = (System.nanoTime() - t) / 1_000_000
        println("10.000 dosya: $ms ms")
        assertEquals(10_000, names.size)
        assertEquals("dosya 9.jpg", names[9])
        assertTrue("$ms ms", ms < 3_000)
    }

    @Test fun coptenGeriAlma() {
        val a = root.put("k/a.txt", "a"); val b = root.put("k/b.txt", "b")
        val keys = ArrayList<String>()
        val ctx = object : com.alideniz.adtfiles.ops.TaskContext by FakeCtx() { override fun trashed(keys: List<String>) { keys.let { k -> this@FileRepoTest.saved.addAll(k) } } }
        assertTrue(TrashStore.covers(listOf(a.path, b.path)))
        runBlocking { FileOps.trash(listOf(a.path, b.path), ctx) }
        keys.addAll(saved)
        assertFalse(a.exists() || b.exists())
        assertEquals(2, runBlocking { TrashStore.list(emptyList()) }.size)
        runBlocking { FileOps.restore(keys, ctx) }
        assertEquals("a", a.readText()); assertEquals("b", b.readText())
    }

    private val saved = ArrayList<String>()

    @Test fun yenidenAdlandirma() {
        val a = root.put("a.txt", "a"); root.put("b.txt", "b")
        assertTrue(FileOps.rename(a.path, "b.txt").isFailure)
        assertTrue(FileOps.rename(a.path, "../x").isFailure)
        assertEquals("b", File(root, "b.txt").readText())
        // Harf duyarlı dosya sisteminde "A.txt" ayrı bir dosyadır: ezilmemeli.
        root.put("A.txt", "başka dosya")
        assertTrue(FileOps.rename(a.path, "A.txt").isFailure)
        assertEquals("başka dosya", File(root, "A.txt").readText())
        File(root, "A.txt").delete()
        assertTrue(FileOps.rename(a.path, "A.TXT").isSuccess)
        assertEquals("a", File(root, "A.TXT").readText())
    }

    @Test fun aramaKatlamasi() {
        assertEquals("ask sarkisi", foldForSearch("Aşk ŞARKISI"))
        assertEquals("istanbul", foldForSearch("İSTANBUL"))
        assertEquals("readme.txt", foldForSearch("README.TXT"))
        assertEquals("cafe", foldForSearch("Café"))
    }

    @Test fun gunEtiketleri() {
        val today = LocalDate.of(2026, 12, 22)
        fun label(d: LocalDate) = RecentFiles.dayLabel(d.atTime(12, 0).toInstant(ZoneOffset.UTC).toEpochMilli(), today, ZoneOffset.UTC)
        assertEquals("Bugün", label(today))
        assertEquals("Dün", label(today.minusDays(1)))
        assertEquals("18 Aralık Cuma", label(today.minusDays(4)))
        assertEquals("Kasım 2026", label(LocalDate.of(2026, 11, 3)))
    }
}

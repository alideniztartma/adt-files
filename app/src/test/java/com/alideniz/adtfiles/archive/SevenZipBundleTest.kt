package com.alideniz.adtfiles.archive

import com.alideniz.adtfiles.FakeCtx
import com.alideniz.adtfiles.names
import com.alideniz.adtfiles.put
import com.alideniz.adtfiles.putRandom
import com.alideniz.adtfiles.tree
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

/** Hızlı 7z yolu: 7-Zip'in yazdığı bloklar + yeniden yazılan dizin, gerçek 7-Zip ile geri okunur. */
class SevenZipBundleTest {
    @get:Rule val tmp = TemporaryFolder()
    private val src by lazy { tmp.newFolder("kaynak") }

    private fun create(name: String, opts: CompressOptions = CompressOptions(), ctx: FakeCtx = FakeCtx(), vararg roots: String = arrayOf("k")) =
        runBlocking { File(ArchiveEngine.create(roots.map { File(src, it).path }, File(tmp.root, name).path, opts, ctx)) }

    private fun roundTrip(f: File, password: String? = null): File {
        val to = File(tmp.root, "açılan-${f.name}").also { it.deleteRecursively() }
        val t = runBlocking { ArchiveEngine.test(f.path, password, FakeCtx()) }
        assertTrue("${f.name}: ${t.errors}", t.ok)
        runBlocking { ArchiveEngine.extract(f.path, ExtractOptions(to.path, password = password), FakeCtx()) }
        assertEquals(f.name, src.tree(), to.tree())
        return to
    }

    @Test fun cokKucukDosya() {
        for (i in 0 until 1500) src.put("k/d${i % 40}/dosya ğ$i.${listOf("txt", "json", "kt")[i % 3]}", "içerik $i ".repeat(i % 60))
        File(src, "k/boş klasör/iç").mkdirs()
        for ((name, o) in mapOf(
            "n.7z" to CompressOptions(), "s.7z" to CompressOptions(password = "şifre ğ1"), "h.7z" to CompressOptions(password = "uzun şifre", encryptNames = true),
            "kaydet.7z" to CompressOptions(level = 0), "ultra.7z" to CompressOptions(level = 9), "b.7z" to CompressOptions(level = 1, volumeSize = 30_000, password = "p", encryptNames = true),
        )) {
            val f = create(name, o)
            roundTrip(f, o.password)
            val info = runBlocking { ArchiveEngine.open(f.path, o.password) }
            assertEquals(name, "7z", info.format.lowercase())
            assertEquals(name, o.encryptNames, info.headerEncrypted)
            assertEquals(name, o.password != null, info.encrypted)
        }
    }

    /** Boyut ve konum alanlarının her uzunluğu (1-5 baytlık sayılar) ve blok sınırları. */
    @Test fun bloklaraBolme() {
        for ((i, s) in listOf(1, 127, 128, 16_383, 16_384, 2_097_151, 2_097_152).withIndex()) src.putRandom("k/$i.bin", s, i.toLong())
        val items = collectSources(listOf(File(src, "k").path)).items
        val blocks = SevenZipBundle.plan(items, 16_500)
        assertEquals(7, blocks.sumOf { it.size })
        assertTrue(blocks.filter { it.size > 1 }.all { b -> b.sumOf { it.size } <= 16_500 })
        assertTrue(blocks.size >= 4)
        roundTrip(create("x.7z"))
        // Blok sayısı birden çokken de aynı: blok sınırını aşan veri.
        for (i in 0 until 5) src.putRandom("k/büyük$i.dat", 15_000_000, i + 50L)
        roundTrip(create("y.7z", CompressOptions(level = 1)))
    }

    @Test fun tarihlerKorunur() {
        val f = src.put("k/a.txt", "a"); src.put("k/b.txt", "b")
        f.setLastModified(1_000_000_000_000L)
        val to = roundTrip(create("t.7z"))
        assertEquals(1_000_000_000_000L, File(to, "k/a.txt").lastModified())
    }

    @Test fun sonradanDuzenlenebilir() {
        for (i in 0 until 30) src.put("k/d$i.txt", "metin $i ".repeat(50))
        val f = create("e.7z")
        val extra = tmp.newFolder("ek").put("yeni ş.txt", "eklenen")
        runBlocking {
            ArchiveEngine.addFiles(f.path, listOf(extra.path), "k", null, FakeCtx())
            ArchiveEngine.deleteEntries(f.path, listOf("k/d3.txt"), null, FakeCtx())
            ArchiveEngine.renameEntry(f.path, "k/d4.txt", "dört.txt", null, FakeCtx())
        }
        val to = File(tmp.root, "düzenli")
        runBlocking { ArchiveEngine.extract(f.path, ExtractOptions(to.path), FakeCtx()) }
        assertEquals(31, to.names().size)
        assertEquals("metin 4 ".repeat(50), File(to, "k/dört.txt").readText())
        assertEquals("eklenen", File(to, "k/yeni ş.txt").readText())
    }

    /** 7-Zip köprüsü bu isteği sessizce yok sayıyordu: adlar şifresiz okunabiliyordu. */
    @Test fun adlarGercektenSifrelenir() {
        src.put("k/gizli-ad.txt", "x"); src.put("k/ikinci.txt", "yy"); File(src, "k/gizli-klasör").mkdirs()
        val base = CompressOptions(password = "şifre", encryptNames = true)
        for ((name, o) in mapOf("kati.7z" to base, "ayri.7z" to base.copy(solid = false), "kaydet.7z" to base.copy(level = 0), "parca.7z" to base.copy(volumeSize = 100))) {
            val f = create(name, o)
            assertThrows(name, PasswordRequiredException::class.java) { runBlocking { ArchiveEngine.open(f.path) } }
            assertThrows(name, WrongPasswordException::class.java) { runBlocking { ArchiveEngine.open(f.path, "yanlış") } }
            roundTrip(f, "şifre")
        }
        // Düzenlemek adları açığa çıkarmamalı.
        val f = create("d.7z", base)
        runBlocking {
            ArchiveEngine.renameEntry(f.path, "k/ikinci.txt", "üçüncü.txt", "şifre", FakeCtx())
            ArchiveEngine.deleteEntries(f.path, listOf("k/gizli-ad.txt"), "şifre", FakeCtx())
            ArchiveEngine.addFiles(f.path, listOf(File(src, "k/gizli-ad.txt").path), "k", "şifre", FakeCtx())
        }
        assertThrows(PasswordRequiredException::class.java) { runBlocking { ArchiveEngine.open(f.path) } }
        assertEquals(
            listOf("k", "k/gizli-ad.txt", "k/gizli-klasör", "k/üçüncü.txt"),
            runBlocking { ArchiveEngine.open(f.path, "şifre") }.entries.map { it.path }.sorted(),
        )
        // Yalnız boş dosyalar: sıkışık veri yok, dizin yine gizli.
        File(src, "bos").mkdirs(); File(src, "bos/adı-gizli.txt").createNewFile()
        val e = create("bos.7z", base, FakeCtx(), "bos")
        assertThrows(PasswordRequiredException::class.java) { runBlocking { ArchiveEngine.open(e.path) } }
        assertEquals(2, runBlocking { ArchiveEngine.open(e.path, "şifre") }.entries.size)
    }

    @Test fun iptalHicbirSeyBirakmaz() {
        for (i in 0 until 20) src.putRandom("k/$i.bin", 400_000, i.toLong())
        assertThrows(CancellationException::class.java) { create("i.7z", CompressOptions(level = 1), FakeCtx(cancelAfter = 1_000_000)) }
        assertEquals(listOf("kaynak"), tmp.root.list()!!.toList())
    }

    @Test fun degisenDosyadaDurur() {
        for (i in 0 until 3) src.putRandom("k/$i.bin", 50_000, i.toLong())
        val items = collectSources(listOf(File(src, "k").path)).items
        File(src, "k/1.bin").appendText("sonradan")
        VolumedOutStream(File(tmp.root, "d.7z")).use { out ->
            assertThrows(net.sf.sevenzipjbinding.SevenZipException::class.java) {
                SevenZipBundle.create(items, out, CompressOptions(), 1, null, FakeCtx())
            }
        }
        assertThrows(IOException::class.java) { SevenZipBackend.create7z(items, File(tmp.root, "d2.7z").path, CompressOptions(), FakeCtx()) }
    }
}

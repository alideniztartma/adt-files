package com.alideniz.adtfiles.archive

import com.alideniz.adtfiles.FakeCtx
import com.alideniz.adtfiles.names
import com.alideniz.adtfiles.ops.ConflictAction
import com.alideniz.adtfiles.ops.TaskContext
import com.alideniz.adtfiles.put
import com.alideniz.adtfiles.putRandom
import com.alideniz.adtfiles.tree
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.nio.file.Files

/** tar, tar.* ve tek dosyalık sıkıştırıcılar: oluştur → test et → aç → düzenle. */
open class TarRoundTripTest {
    @get:Rule val tmp = TemporaryFolder()
    private val src by lazy { tmp.newFolder("kaynak") }
    private val out by lazy { File(tmp.root, "açılan") }

    protected open val tarTypes = listOf(ArchiveType.TAR, ArchiveType.TAR_GZ, ArchiveType.TAR_BZ2, ArchiveType.TAR_LZ4)
    protected open val singleTypes = listOf(ArchiveType.GZ, ArchiveType.BZ2, ArchiveType.LZ4)

    private fun sample() {
        src.put("belge/Türkçe ğüşıöç.txt", "içerik")
        src.put("belge/boş.txt", "")
        src.putRandom("belge/alt/veri.bin", 300_000)
        File(src, "belge/boş klasör").mkdirs()
    }

    private fun create(name: String, opts: CompressOptions, vararg names: String = arrayOf("belge"), ctx: TaskContext = FakeCtx()) =
        runBlocking { File(ArchiveEngine.create(names.map { File(src, it).path }, File(tmp.root, name).path, opts, ctx)) }

    private fun extract(f: File, to: File = out, ctx: FakeCtx = FakeCtx()) =
        runBlocking { ArchiveEngine.extract(f.path, ExtractOptions(to.path), ctx) }

    @Test fun gidisDonus() {
        sample()
        for (t in tarTypes) {
            val f = create("a.${t.ext}", CompressOptions(t))
            assertTrue(t.name, runBlocking { ArchiveEngine.test(f.path, null, FakeCtx()) }.ok)
            val to = File(out, t.name)
            assertEquals(3, extract(f, to))
            assertEquals(t.name, src.tree(), to.tree())
        }
    }

    @Test fun tekDosya() {
        src.putRandom("veri.bin", 200_000)
        for (t in singleTypes) {
            val f = create("veri.bin.${t.ext}", CompressOptions(t), "veri.bin")
            val to = File(out, t.name)
            extract(f, to)
            assertEquals(t.name, src.tree(), to.tree())
        }
    }

    @Test fun kaynaklariSilYalnizcaDogrulaninca() {
        sample()
        val before = src.tree()
        val f = create("a.tar.gz", CompressOptions(ArchiveType.TAR_GZ, deleteSource = true))
        assertTrue("kaynak silinmiş olmalı", src.names().isEmpty())
        extract(f)
        assertEquals(before, out.tree())
    }

    @Test fun iptalKaynagiVeEskiArsiviKorur() {
        sample()
        src.putRandom("belge/büyük.bin", 5_000_000)
        val old = tmp.root.put("a.tar", "eski arşiv")
        val before = src.tree()
        assertThrows(CancellationException::class.java) {
            create("a.tar", CompressOptions(ArchiveType.TAR, deleteSource = true), ctx = FakeCtx(ConflictAction.OVERWRITE, cancelAfter = 2_000_000))
        }
        assertEquals(before, src.tree())
        assertEquals("eski arşiv", old.readText())
        assertEquals(listOf("a.tar", "kaynak"), tmp.root.list()!!.sorted())
    }

    @Test fun sikistirirkenDegisenDosyaSilinmez() {
        src.putRandom("k/a.bin", 400_000)
        src.put("k/b.txt", "b")
        val ctx = object : TaskContext by FakeCtx() {
            // Doğrulama başladığı anda b.txt değişir ve klasöre yeni dosya gelir.
            override fun progress(done: Long, total: Long, current: String) {
                if (current == "Doğrulanıyor…") { File(src, "k/b.txt").writeText("sonradan değişti"); File(src, "k/yeni.txt").writeText("yeni") }
            }
        }
        create("k.tar", CompressOptions(ArchiveType.TAR, deleteSource = true), "k", ctx = ctx)
        assertEquals(listOf("k", "k/b.txt", "k/yeni.txt"), src.names())
        assertEquals("sonradan değişti", File(src, "k/b.txt").readText())
    }

    @Test fun kaynagiSilKlasorBagininHedefiniSilmez() {
        val outside = tmp.newFolder("önemli")
        outside.put("foto.jpg")
        src.put("k/a.txt")
        Files.createSymbolicLink(File(src, "k/bağ").toPath(), outside.toPath())
        create("k.tar", CompressOptions(ArchiveType.TAR, deleteSource = true), "k")
        assertTrue(File(outside, "foto.jpg").exists())
    }

    @Test fun ayniAdliIkiKaynakIkisiDeGirer() {
        src.put("x/not.txt", "bir"); src.put("y/not.txt", "iki")
        val f = create("n.tar", CompressOptions(ArchiveType.TAR), "x/not.txt", "y/not.txt")
        extract(f)
        assertEquals(mapOf("not.txt" to "bir", "not (1).txt" to "iki"), out.listFiles()!!.associate { it.name to it.readText() })
    }

    @Test fun ayniAdVarsaSorulurVeYeniAdVerilir() {
        sample()
        val old = tmp.root.put("a.tar.gz", "eski")
        val f = create("a.tar.gz", CompressOptions(ArchiveType.TAR_GZ), ctx = FakeCtx(ConflictAction.RENAME))
        assertEquals("a (1).tar.gz", f.name)
        assertEquals("eski", old.readText())
    }

    @Test fun ciktiKaynagininIcindeyse() {
        sample()
        val f = create("kaynak/belge/kendisi.tar", CompressOptions(ArchiveType.TAR, deleteSource = true))
        assertTrue("arşiv, silinen kaynağın içinde olsa da durmalı", f.exists())
        extract(f)
        assertFalse(File(out, "belge/kendisi.tar").exists())
        assertTrue(File(out, "belge/alt/veri.bin").exists())
    }

    @Test fun duzenle() {
        sample()
        val extra = src.put("ek/yeni.txt", "eklenen")
        for (t in tarTypes) runBlocking {
            val f = create("d.${t.ext}", CompressOptions(t))
            ArchiveEngine.addFiles(f.path, listOf(extra.path), "belge/alt", null, FakeCtx())
            ArchiveEngine.createFolder(f.path, "belge/klasör", null, FakeCtx())
            ArchiveEngine.renameEntry(f.path, "belge/alt", "taşındı", null, FakeCtx())
            ArchiveEngine.deleteEntries(f.path, listOf("belge/boş.txt", "belge/boş klasör"), null, FakeCtx())
            val to = File(out, t.name)
            extract(f, to)
            assertEquals(
                listOf("belge", "belge/Türkçe ğüşıöç.txt", "belge/klasör", "belge/taşındı", "belge/taşındı/veri.bin", "belge/taşındı/yeni.txt"),
                to.names(),
            )
            assertEquals("eklenen", File(to, "belge/taşındı/yeni.txt").readText())
        }
        assertTrue("geçici dosya kalmamalı", tmp.root.list()!!.none { it.startsWith(".adt") })
    }

    @Test fun duzenlemeIptaliArsiviBozmaz() {
        sample()
        val f = create("d.tar", CompressOptions(ArchiveType.TAR))
        val before = f.readBytes()
        val big = src.putRandom("büyük.bin", 5_000_000)
        assertThrows(CancellationException::class.java) {
            runBlocking { ArchiveEngine.addFiles(f.path, listOf(big.path), "", null, FakeCtx(cancelAfter = 2_000_000)) }
        }
        assertTrue(before.contentEquals(f.readBytes()))
        assertEquals(listOf("d.tar", "kaynak"), tmp.root.list()!!.sorted())
    }

    @Test fun bozukArsivTestteYakalanir() {
        sample()
        val f = create("a.tar.gz", CompressOptions(ArchiveType.TAR_GZ))
        val b = f.readBytes()
        for (i in 1000 until 1200) b[i] = (b[i] + 1).toByte()
        f.writeBytes(b)
        assertFalse(runBlocking { ArchiveEngine.test(f.path, null, FakeCtx()) }.ok)
        assertThrows(IOException::class.java) { extract(f) }
    }
}

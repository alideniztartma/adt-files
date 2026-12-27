package com.alideniz.adtfiles.ops

import com.alideniz.adtfiles.FakeCtx
import com.alideniz.adtfiles.core.Space
import com.alideniz.adtfiles.core.TempFiles
import com.alideniz.adtfiles.names
import com.alideniz.adtfiles.put
import com.alideniz.adtfiles.putRandom
import com.alideniz.adtfiles.tree
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files

class CopyEngineTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var src: File
    private lateinit var dst: File

    /** Kaynak ile hedef ayrı birimlerdeymiş gibi: aralarında rename çalışmaz. */
    private open inner class CrossVolume(private val failAfter: Long = Long.MAX_VALUE) : CopyEngine.Fs() {
        private var written = 0L
        override fun rename(from: File, to: File): Boolean {
            fun vol(f: File) = if (f.path.startsWith(src.path)) 1 else 2
            return vol(from) == vol(to) && from.renameTo(to)
        }
        override fun write(out: FileOutputStream, buf: ByteArray, len: Int) {
            written += len
            if (written > failAfter) throw IOException("write failed: ENOSPC (No space left on device)")
            super.write(out, buf, len)
        }
    }

    @Before fun setUp() {
        src = tmp.newFolder("telefon")
        dst = tmp.newFolder("sdkart")
    }

    @After fun reset() { Space.usable = { it.usableSpace } }

    private fun run(
        move: Boolean, vararg names: String, ctx: FakeCtx = FakeCtx(), to: File = dst,
        mode: OverwriteMode = OverwriteMode.ASK, fs: CopyEngine.Fs = CopyEngine.Fs(),
    ) = runBlocking { CopyEngine(ctx, move, mode, fs).run(names.map { File(src, it).path }, to.path) }

    private fun sample() {
        src.put("albüm/1.txt", "bir")
        src.putRandom("albüm/alt/2.bin", 700_000)
        File(src, "albüm/boş").mkdirs()
    }

    @Test fun kopyala() {
        sample()
        val stamp = 1_600_000_000_000L
        File(src, "albüm/1.txt").setLastModified(stamp)
        run(false, "albüm")
        assertEquals(src.tree(), dst.tree())
        assertEquals(stamp, File(dst, "albüm/1.txt").lastModified())
    }

    @Test fun birimlerArasiTasima() {
        sample()
        val before = src.tree()
        run(true, "albüm", fs = CrossVolume())
        assertEquals(before, dst.tree())
        assertTrue(src.names().isEmpty())
    }

    @Test fun diskDolarsaKaynakTamKalirHedefteYarimKalmaz() {
        sample()
        src.put("albüm/0-önce.txt", "önce kopyalanan")
        val before = src.tree()
        assertThrows(IOException::class.java) { run(true, "albüm", fs = CrossVolume(failAfter = 300_000)) }
        assertEquals("taşıma yarıda kaldı: kaynak eksiksiz olmalı", before, src.tree())
        assertEquals("hedefte artık olmamalı", emptyList<String>(), dst.names())
    }

    @Test fun diskeIslenemeyenKopyaninKaynagiSilinmez() {
        src.put("k/sağlam.txt", "bir"); src.put("k/şüpheli.txt", "iki")
        // SD kart fsync'e hata veriyor (yalnızca ikinci dosyada).
        val fs = object : CrossVolume() {
            override fun sync(out: FileOutputStream, file: File) {
                if (file.name == "şüpheli.txt") throw java.io.SyncFailedException("sync failed") else super.sync(out, file)
            }
        }
        val ctx = FakeCtx()
        run(true, "k", ctx = ctx, fs = fs)
        assertEquals("yalnızca doğrulanamayanın kaynağı kalır", listOf("k", "k/şüpheli.txt"), src.names())
        assertEquals("iki", File(src, "k/şüpheli.txt").readText())
        assertEquals("kopyalar durur", listOf("k", "k/sağlam.txt", "k/şüpheli.txt"), dst.names())
        assertEquals("iki", File(dst, "k/şüpheli.txt").readText())
        assertTrue(ctx.notes.toString(), ctx.notes.single().contains("1 dosya kopyalandı ama diske işlendiği doğrulanamadı"))
    }

    @Test fun buyukDosyaDiskeIslenemezseKaynagiKalir() {
        src.putRandom("k/büyük.bin", 1_500_000); src.put("k/küçük.txt", "bir")
        val fs = object : CrossVolume() {
            override fun sync(out: FileOutputStream, file: File) {
                if (file.name == "büyük.bin") throw java.io.SyncFailedException("sync failed") else super.sync(out, file)
            }
        }
        run(true, "k", fs = fs)
        assertEquals(listOf("k", "k/büyük.bin"), src.names())
        assertEquals(listOf("k", "k/büyük.bin", "k/küçük.txt"), dst.names())
    }

    @Test fun hicbirKaynakKopyalarDiskeInmedenSilinmez() {
        sample()
        val fs = object : CrossVolume() {
            override fun sync(out: FileOutputStream, file: File) {
                assertTrue("kaynak erken silindi", File(src, "albüm/1.txt").exists())
                super.sync(out, file)
            }
        }
        run(true, "albüm", fs = fs)
        assertTrue(src.names().isEmpty())
    }

    @Test fun geciciKlasoreKaynakTasinmaz() {
        // Klasörün kendisi yeniden adlandırılamıyor ama içindekiler adlandırılabiliyor; sonra disk doluyor.
        // İçindekiler geçici klasöre taşınsaydı, geçici klasör silinince tek kopyaları giderdi.
        sample()
        val before = src.tree()
        val fs = object : CrossVolume(failAfter = 300_000) {
            override fun rename(from: File, to: File) = if (from.isDirectory && !TempFiles.isTemp(from.name)) false else from.renameTo(to)
        }
        assertThrows(IOException::class.java) { run(true, "albüm", fs = fs) }
        assertEquals(before, src.tree())
        assertEquals(emptyList<String>(), dst.names())
    }

    @Test fun kopyalanirkenYarimKlasorGorunmez() {
        sample()
        var seen = ""
        val fs = object : CrossVolume() {
            override fun write(out: FileOutputStream, buf: ByteArray, len: Int) {
                if (File(dst, "albüm").exists()) seen = "yarım klasör göründü"
                super.write(out, buf, len)
            }
        }
        run(false, "albüm", fs = fs)
        assertEquals("", seen)
        assertEquals(src.tree(), dst.tree())
    }

    @Test fun birlestirmedeYeniAltKlasorDeGeriAlinir() {
        src.put("k/a/yeni.txt", "1"); src.putRandom("k/b.bin", 400_000); src.put("k/a/derin/x.txt", "2")
        dst.put("k/eski.txt", "eski")
        val before = src.tree()
        // Alt klasör yerine konur, ardından ya da öncesinde büyük dosyada disk dolar.
        assertThrows(IOException::class.java) { run(true, "k", mode = OverwriteMode.OVERWRITE, fs = CrossVolume(failAfter = 200_000)) }
        assertEquals(before, src.tree())
        assertEquals(listOf("k", "k/eski.txt"), dst.names())
    }

    @Test fun iptalKaynagiKorur() {
        sample()
        val before = src.tree()
        assertThrows(CancellationException::class.java) { run(true, "albüm", ctx = FakeCtx(cancelAfter = 200_000), fs = CrossVolume()) }
        assertEquals(before, src.tree())
        assertEquals(emptyList<String>(), dst.names())
    }

    @Test fun birlestirmedeHataVarOlaniBozmaz() {
        sample()
        dst.put("albüm/eski.txt", "eski")
        val before = src.tree()
        assertThrows(IOException::class.java) {
            run(true, "albüm", mode = OverwriteMode.OVERWRITE, fs = CrossVolume(failAfter = 300_000))
        }
        assertEquals(before, src.tree())
        assertEquals("eski", File(dst, "albüm/eski.txt").readText())
        assertEquals(listOf("albüm", "albüm/eski.txt"), dst.names())
    }

    @Test fun uzerineYazarkenHataEskiyiKorur() {
        src.putRandom("a.bin", 600_000)
        dst.put("a.bin", "eski sürüm")
        assertThrows(IOException::class.java) { run(false, "a.bin", mode = OverwriteMode.OVERWRITE, fs = CrossVolume(failAfter = 300_000)) }
        assertEquals("eski sürüm", File(dst, "a.bin").readText())
        assertEquals(listOf("a.bin"), dst.names())
    }

    @Test fun uzerineYaz() {
        src.put("a", "yeni"); dst.put("a", "eski")
        run(false, "a", mode = OverwriteMode.OVERWRITE)
        assertEquals("yeni", File(dst, "a").readText())
    }

    @Test fun turFarkliysaEskisiAncakYenisiHazirkenGider() {
        src.putRandom("x/büyük.bin", 600_000)
        dst.put("x", "aynı adlı dosya")
        assertThrows(IOException::class.java) { run(false, "x", mode = OverwriteMode.OVERWRITE, fs = CrossVolume(failAfter = 300_000)) }
        assertEquals("aynı adlı dosya", File(dst, "x").readText())
        run(false, "x", mode = OverwriteMode.OVERWRITE)
        assertEquals(src.tree(), dst.tree())
    }

    @Test fun klasorunYerineDosya() {
        src.put("x", "dosya")
        dst.put("x/içerik.txt")
        run(true, "x", mode = OverwriteMode.OVERWRITE)
        assertEquals("dosya", File(dst, "x").readText())
        assertEquals(listOf("x"), dst.names())
        assertTrue(src.names().isEmpty())
    }

    @Test fun kaynagiIcerenKlasorunUzerineYazilamaz() {
        // telefon/foo/foo (dosya) → telefon: hedefteki "foo" klasörünü silmek kaynağı da silerdi.
        src.put("foo/foo", "tek kopya")
        src.put("foo/diğer")
        val before = src.tree()
        for (move in listOf(true, false)) {
            assertThrows(IOException::class.java) { run(move, "foo/foo", to = src, mode = OverwriteMode.OVERWRITE) }
            assertEquals(before, src.tree())
        }
    }

    @Test fun kendiIcineTasinamaz() {
        sample()
        val before = src.tree()
        for (to in listOf("albüm", "albüm/alt")) for (move in listOf(true, false)) {
            assertThrows(IOException::class.java) { run(move, "albüm", to = File(src, to)) }
        }
        assertEquals(before, src.tree())
    }

    @Test fun kendiIcineDenetimiHicbirSeyeDokunmadanYapilir() {
        src.put("önce.txt")
        src.put("k/alt/x")
        assertThrows(IOException::class.java) { run(true, "önce.txt", "k", to = File(src, "k/alt")) }
        assertTrue(File(src, "önce.txt").exists())
    }

    @Test fun ayniKlasoreYapistir() {
        src.put("a.txt", "x")
        run(true, "a.txt", to = src)
        assertEquals(listOf("a.txt"), src.names())
        run(false, "a.txt", to = src)
        assertEquals(listOf("a (1).txt", "a.txt"), src.names())
    }

    @Test fun baglaAyniDosyayaKopyalamakSilmez() {
        src.put("k/a.txt", "x")
        Files.createSymbolicLink(File(dst, "kısayol").toPath(), File(src, "k").toPath())
        for (move in listOf(true, false)) run(move, "k/a.txt", to = File(dst, "kısayol"), mode = OverwriteMode.OVERWRITE)
        assertTrue(File(src, "k").listFiles()!!.any { it.readText() == "x" })
        assertEquals("x", File(src, "k/a.txt").readText())
    }

    @Test fun atlaVeYenidenAdlandir() {
        src.put("a", "yeni"); src.put("b", "yeni")
        dst.put("a", "eski")
        val skip = FakeCtx(ConflictAction.SKIP)
        run(true, "a", "b", ctx = skip, fs = CrossVolume())
        assertEquals("eski", File(dst, "a").readText())
        assertTrue("atlanan kaynak silinmez", File(src, "a").exists())
        assertFalse(File(src, "b").exists())
        assertTrue(skip.notes.any { it.contains("atlandı") })
        run(true, "a", ctx = FakeCtx(ConflictAction.RENAME))
        assertEquals("yeni", File(dst, "a (1)").readText())
    }

    @Test fun birlesenKlasordeAtlananDosyaVarsaKaynakKlasorKalir() {
        src.put("k/a", "yeni"); src.put("k/b", "yeni")
        dst.put("k/a", "eski")
        runBlocking {
            val ctx = object : TaskContext by FakeCtx() {
                override suspend fun askConflict(name: String, isDir: Boolean, detail: com.alideniz.adtfiles.ops.ConflictDetail?) =
                    ConflictDecision(if (isDir) ConflictAction.OVERWRITE else ConflictAction.SKIP)
            }
            CopyEngine(ctx, true, OverwriteMode.ASK, CrossVolume()).run(listOf(File(src, "k").path), dst.path)
        }
        assertEquals(listOf("k", "k/a"), src.names())
        assertEquals("eski", File(dst, "k/a").readText())
        assertEquals("yeni", File(dst, "k/b").readText())
    }

    @Test fun yerYoksaBaslamaz() {
        sample()
        Space.usable = { 100_000 }
        val e = assertThrows(IOException::class.java) { run(false, "albüm") }
        assertTrue(e.message!!, e.message!!.contains("Yeterli yer yok"))
        assertEquals(emptyList<String>(), dst.names())
    }

    @Test fun klasorBagiIzlenmez() {
        src.put("k/a")
        Files.createSymbolicLink(File(src, "k/döngü").toPath(), File(src, "k").toPath())
        Files.createSymbolicLink(File(src, "k/kopuk").toPath(), File(src, "yok").toPath())
        val ctx = FakeCtx()
        run(false, "k", ctx = ctx)
        assertEquals(listOf("k", "k/a"), dst.names())
        assertEquals(listOf("2 bağlantı (link) atlandı"), ctx.notes)
    }

    @Test fun atomikYazmaHatadaEskiyiKorur() {
        val f = src.put("not.txt", "önemli not")
        assertThrows(IOException::class.java) {
            CopyEngine.writeAtomically(f) { it.write("yarı".toByteArray()); throw IOException("ENOSPC") }
        }
        assertEquals("önemli not", f.readText())
        CopyEngine.writeAtomically(f) { it.write("yeni".toByteArray()) }
        assertEquals("yeni", f.readText())
        assertEquals(listOf("not.txt"), src.names())
    }
}

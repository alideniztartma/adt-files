package com.alideniz.adtfiles.archive

import com.alideniz.adtfiles.FakeCtx
import com.alideniz.adtfiles.names
import com.alideniz.adtfiles.ops.ConflictAction
import com.alideniz.adtfiles.ops.OverwriteMode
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
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** zip4j ve gerçek 7-Zip motoru (masaüstü yerel kitaplığıyla) üzerinden gidiş-dönüş. */
class ZipAndSevenZipTest {
    @get:Rule val tmp = TemporaryFolder()
    private val src by lazy { tmp.newFolder("kaynak") }
    private val out by lazy { File(tmp.root, "açılan") }

    private fun sample() {
        src.put("belge/Türkçe ğüşıöç.txt", "içerik")
        src.put("belge/boş.txt", "")
        src.putRandom("belge/alt/veri.bin", 300_000)
        src.put("belge/alt/metin.txt", "tekrar ".repeat(20_000))
        File(src, "belge/boş klasör").mkdirs()
    }

    private fun create(name: String, opts: CompressOptions, ctx: FakeCtx = FakeCtx(), vararg names: String = arrayOf("belge")) =
        runBlocking { File(ArchiveEngine.create(names.map { File(src, it).path }, File(tmp.root, name).path, opts, ctx)) }

    private fun extract(f: File, to: File = out, ctx: FakeCtx = FakeCtx(), opts: ExtractOptions = ExtractOptions(to.path)) =
        runBlocking { ArchiveEngine.extract(f.path, opts, ctx) }

    private fun noTemps() = assertTrue(tmp.root.names().toString(), tmp.root.names().none { it.contains(".adt") })

    private val variants = mapOf(
        "zip" to CompressOptions(ArchiveType.ZIP),
        "zip-store" to CompressOptions(ArchiveType.ZIP, level = 0),
        "zip-aes" to CompressOptions(ArchiveType.ZIP, password = "şifre 123"),
        "zip-aes-store" to CompressOptions(ArchiveType.ZIP, level = 0, password = "p"),
        "zip-eski" to CompressOptions(ArchiveType.ZIP, password = "p", zipEncryption = ZipEncryption.ZIPCRYPTO),
        "zip-bölünmüş" to CompressOptions(ArchiveType.ZIP, volumeSize = 100_000),
        "7z" to CompressOptions(ArchiveType.SEVEN_Z),
        "7z-hızlı-katısız" to CompressOptions(ArchiveType.SEVEN_Z, level = 1, solid = false),
        "7z-kaydet" to CompressOptions(ArchiveType.SEVEN_Z, level = 0),
        "7z-şifreli" to CompressOptions(ArchiveType.SEVEN_Z, password = "p"),
        "7z-adlar-şifreli" to CompressOptions(ArchiveType.SEVEN_Z, password = "p", encryptNames = true),
        "7z-bölünmüş" to CompressOptions(ArchiveType.SEVEN_Z, volumeSize = 100_000),
        "7z-bölünmüş-şifreli" to CompressOptions(ArchiveType.SEVEN_Z, volumeSize = 70_000, password = "p", encryptNames = true),
    )

    @Test fun gidisDonusTumCesitler() {
        sample()
        for ((name, opts) in variants) {
            val f = create("$name.${opts.type.ext}", opts)
            assertTrue(name, f.isFile)
            val t = runBlocking { ArchiveEngine.test(f.path, opts.password, FakeCtx()) }
            assertTrue("$name: ${t.errors}", t.ok)
            assertEquals(name, 4, t.checked)
            val to = File(out, name)
            assertEquals(name, 4, extract(f, to, opts = ExtractOptions(to.path, password = opts.password)))
            assertEquals(name, src.tree(), to.tree())
        }
        noTemps()
    }

    @Test fun kaynagiSilTumCesitler() {
        for ((name, opts) in variants) {
            sample()
            val before = src.tree()
            val f = create("$name.${opts.type.ext}", opts.copy(deleteSource = true))
            assertTrue(name, src.names().isEmpty())
            val to = File(out, name)
            extract(f, to, opts = ExtractOptions(to.path, password = opts.password))
            assertEquals(name, before, to.tree())
        }
    }

    @Test fun yanlisSifreYarimDosyaBirakmaz() {
        sample()
        for (name in listOf("zip-aes", "zip-eski", "7z-şifreli", "7z-adlar-şifreli")) {
            val opts = variants.getValue(name)
            val f = create("$name.${opts.type.ext}", opts)
            val to = File(out, name)
            // Üç yanlış, sonra vazgeç.
            val ctx = FakeCtx(passwords = listOf("yanlış", "q", null))
            assertThrows(name, CancellationException::class.java) { extract(f, to, ctx) }
            assertEquals(name, listOf(false, true, true), ctx.asked)
            assertEquals("$name: hiçbir şey kalmamalı", emptyList<String>(), to.names().filter { File(to, it).length() > 0 && File(to, it).isFile })
            assertFalse(name, to.names().any { it.contains(".adt") })
        }
        noTemps()
    }

    @Test fun yanlisSifredenSonraDogrusu() {
        sample()
        for (name in listOf("zip-aes", "zip-eski", "7z-şifreli", "7z-adlar-şifreli")) {
            val opts = variants.getValue(name)
            val f = create("$name.${opts.type.ext}", opts)
            val to = File(out, name)
            val ctx = FakeCtx(passwords = listOf("yanlış", opts.password))
            extract(f, to, ctx)
            assertEquals(name, src.tree(), to.tree())
        }
    }

    @Test fun sifreDogruArsivBozuksaSonsuzaDekSifreSorulmaz() {
        src.putRandom("belge/1.bin", 50_000, 1); src.putRandom("belge/2.bin", 50_000, 2); src.putRandom("belge/3.bin", 50_000, 3)
        for ((name, opts) in mapOf(
            "b.zip" to CompressOptions(ArchiveType.ZIP, password = "p"),
            "b.7z" to CompressOptions(ArchiveType.SEVEN_Z, password = "p", solid = false),
        )) {
            val f = create(name, opts)
            val b = f.readBytes()
            for (i in 120_000 until 120_050) b[i] = (b[i] + 1).toByte() // üçüncü dosyanın verisi
            f.writeBytes(b)
            val ctx = FakeCtx(passwords = List(5) { "p" })
            val to = File(out, name)
            assertThrows(name, IOException::class.java) { extract(f, to, ctx, ExtractOptions(to.path, password = "p")) }
            assertEquals("$name: şifre yeniden sorulmamalı", 0, ctx.asked.size)
            assertFalse(name, File(to, "belge/3.bin").exists())
        }
    }

    @Test fun zipSlipSevenZipMotoru() {
        val f = File(tmp.root, "kotu.zip")
        val evil = listOf("../disari1.txt", "a/../../disari2.txt", "..\\disari3.txt", "/mutlak.txt")
        ZipOutputStream(f.outputStream()).use { z ->
            for (n in evil + "iyi/x.txt") { z.putNextEntry(ZipEntry(n)); z.write(n.toByteArray()); z.closeEntry() }
        }
        val to = File(tmp.root, "kutu/hedef")
        extract(f, to)
        assertEquals(listOf("hedef"), File(tmp.root, "kutu").list()!!.toList())
        assertTrue(File(to, "iyi/x.txt").exists())
        assertFalse(File("/mutlak.txt").exists())
        assertTrue(to.names().toString(), to.names().none { it.contains("..") })
    }

    @Test fun eskiArsivIptaldeKorunur() {
        src.putRandom("belge/büyük.bin", 8_000_000)
        for ((name, opts) in mapOf("e.zip" to CompressOptions(ArchiveType.ZIP), "e.7z" to CompressOptions(ArchiveType.SEVEN_Z, level = 1))) {
            val old = tmp.root.put(name, "eski arşiv")
            assertThrows(name, CancellationException::class.java) {
                create(name, opts.copy(deleteSource = true), FakeCtx(ConflictAction.OVERWRITE, cancelAfter = 1_000_000))
            }
            assertEquals(name, "eski arşiv", old.readText())
            assertTrue(name, File(src, "belge/büyük.bin").length() == 8_000_000L)
        }
        noTemps()
    }

    @Test fun bolunmusArsivinUzerineTekParca() {
        sample()
        val opts = CompressOptions(ArchiveType.ZIP, volumeSize = 70_000)
        create("s.zip", opts)
        assertTrue(File(tmp.root, "s.z01").exists())
        val f = create("s.zip", CompressOptions(ArchiveType.ZIP), FakeCtx(ConflictAction.OVERWRITE))
        assertFalse("eski parça kalırsa yeni zip bölünmüş sanılır", File(tmp.root, "s.z01").exists())
        extract(f)
        assertEquals(src.tree(), out.tree())
    }

    @Test fun duzenle() {
        val extra = tmp.newFolder("ek").put("yeni.txt", "eklenen")
        for ((name, opts) in mapOf(
            "d.zip" to CompressOptions(ArchiveType.ZIP), "d.7z" to CompressOptions(ArchiveType.SEVEN_Z),
            "ds.zip" to CompressOptions(ArchiveType.ZIP, password = "p"), "ds.7z" to CompressOptions(ArchiveType.SEVEN_Z, password = "p"),
        )) runBlocking {
            sample()
            val pw = opts.password
            val f = create(name, opts)
            ArchiveEngine.addFiles(f.path, listOf(extra.path), "belge/alt", pw, FakeCtx())
            ArchiveEngine.createFolder(f.path, "belge/klasör", pw, FakeCtx())
            ArchiveEngine.renameEntry(f.path, "belge/alt", "taşındı", pw, FakeCtx())
            ArchiveEngine.deleteEntries(f.path, listOf("belge/boş.txt", "belge/boş klasör"), pw, FakeCtx())
            val to = File(out, name)
            extract(f, to, opts = ExtractOptions(to.path, password = pw))
            assertEquals(
                name,
                listOf(
                    "belge", "belge/Türkçe ğüşıöç.txt", "belge/klasör", "belge/taşındı",
                    "belge/taşındı/metin.txt", "belge/taşındı/veri.bin", "belge/taşındı/yeni.txt",
                ),
                to.names(),
            )
            assertEquals(name, "eklenen", File(to, "belge/taşındı/yeni.txt").readText())
            assertTrue(name, runBlocking { ArchiveEngine.open(f.path, pw) }.entries.filter { !it.isDir }.all { it.encrypted == (pw != null) || it.size == 0L })
        }
        noTemps()
    }

    @Test fun sifreliArsiveYanlisSifreyleEklenemez() {
        sample()
        val extra = tmp.newFolder("ek").put("yeni.txt", "eklenen")
        for (name in listOf("zip-aes", "7z-şifreli")) {
            val opts = variants.getValue(name)
            val f = create("$name.${opts.type.ext}", opts)
            val before = f.readBytes()
            val ctx = FakeCtx(passwords = listOf(null))
            assertThrows(name, CancellationException::class.java) {
                runBlocking { ArchiveEngine.addFiles(f.path, listOf(extra.path), "", "yanlış", ctx) }
            }
            assertTrue(name, before.contentEquals(f.readBytes()))
        }
    }

    @Test fun tumGirdilerSilinebilir() {
        sample()
        for (t in listOf(ArchiveType.ZIP, ArchiveType.SEVEN_Z)) {
            val f = create("bos.${t.ext}", CompressOptions(t))
            runBlocking { ArchiveEngine.deleteEntries(f.path, listOf("belge"), null, FakeCtx()) }
            assertTrue(t.name, f.exists())
        }
    }

    @Test fun ustuneYazVeAtla() {
        sample()
        val f = create("u.zip", CompressOptions(ArchiveType.ZIP))
        out.put("belge/alt/metin.txt", "eski")
        extract(f, opts = ExtractOptions(out.path, overwrite = OverwriteMode.SKIP, deleteArchive = true))
        assertEquals("eski", File(out, "belge/alt/metin.txt").readText())
        assertTrue("atlanan dosyanın tek kopyası arşivde", f.exists())
        extract(f, opts = ExtractOptions(out.path, overwrite = OverwriteMode.OVERWRITE, deleteArchive = true))
        assertEquals(src.tree(), out.tree())
        assertFalse(f.exists())
    }

    @Test fun parcaAdlari() {
        assertEquals("a", ArchiveEngine.baseName("a.tar.gz"))
        assertEquals("x", ArchiveEngine.baseName("x.part01.rar"))
        assertEquals("b", ArchiveEngine.baseName("b.7z.001"))
        assertEquals("c", ArchiveEngine.baseName("c.z01"))
        val dir = tmp.root
        for (n in listOf("v.7z.001", "v.7z.002", "v.7z.004", "r.part1.rar", "r.part2.rar", "r2.part1.rar", "e.rar", "e.r00", "z.zip", "z.z01")) dir.put(n)
        fun vols(n: String) = Volumes.allVolumeFiles(File(dir, n).path).map { it.name }.sorted()
        assertEquals(listOf("v.7z.001", "v.7z.002"), vols("v.7z.002"))
        assertEquals(listOf("r.part1.rar", "r.part2.rar"), vols("r.part2.rar"))
        assertEquals(listOf("e.r00", "e.rar"), vols("e.r00"))
        assertEquals(listOf("z.z01", "z.zip"), vols("z.z01"))
    }
}

package com.alideniz.adtfiles.archive

import com.alideniz.adtfiles.FakeCtx
import com.alideniz.adtfiles.core.Space
import com.alideniz.adtfiles.names
import com.alideniz.adtfiles.ops.ConflictAction
import com.alideniz.adtfiles.ops.OverwriteMode
import com.alideniz.adtfiles.put
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.archivers.tar.TarConstants
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Kötü niyetli ya da bozuk arşivler: yol kaçışı, bomba, yarım dosya, "arşivi sil" güvencesi. */
class ExtractSafetyTest {
    @get:Rule val tmp = TemporaryFolder()
    private val dest by lazy { File(tmp.root, "kutu/hedef") }

    @After fun reset() { Space.usable = { it.usableSpace } }

    private val evil = listOf("../disari1.txt", "a/../../disari2.txt", "..\\disari3.txt", "/mutlak.txt", "iyi/../../../disari4.txt")

    private fun evilZip() = File(tmp.root, "kotu.zip").also { f ->
        ZipOutputStream(f.outputStream()).use { z ->
            for (n in evil + "iyi/x.txt") { z.putNextEntry(ZipEntry(n)); z.write(n.toByteArray()); z.closeEntry() }
        }
    }

    private fun tar(name: String, gz: Boolean = false, build: (TarArchiveOutputStream) -> Unit) = File(tmp.root, name).also { f ->
        val out = if (gz) GZIPOutputStream(f.outputStream()) else f.outputStream()
        TarArchiveOutputStream(out, "UTF-8").use(build)
    }

    private fun TarArchiveOutputStream.file(name: String, data: ByteArray = name.toByteArray()) {
        val e = TarArchiveEntry(name, true).also { it.size = data.size.toLong() }
        putArchiveEntry(e); write(data); closeArchiveEntry()
    }

    private fun extract(f: File, ctx: FakeCtx = FakeCtx(), opts: ExtractOptions = ExtractOptions(dest.path)) =
        runBlocking { ArchiveEngine.extract(f.path, opts, ctx) }

    private fun assertContained(ctx: FakeCtx) {
        assertEquals("hedefin dışına hiçbir şey yazılmamalı", listOf("hedef"), File(tmp.root, "kutu").list()!!.toList())
        assertFalse(File("/mutlak.txt").exists())
        assertTrue(File(dest, "mutlak.txt").exists())
        assertTrue(File(dest, "iyi/x.txt").exists())
        assertEquals(listOf("4 güvensiz yol (../) atlandı"), ctx.notes)
    }

    @Test fun zipSlipZip4j() {
        val ctx = FakeCtx()
        extract(evilZip(), ctx, ExtractOptions(dest.path, charset = "UTF-8"))
        assertContained(ctx)
    }

    @Test fun zipSlipTar() {
        val ctx = FakeCtx()
        extract(tar("kotu.tar") { t -> (evil + "iyi/x.txt").forEach { t.file(it) } }, ctx)
        assertContained(ctx)
    }

    @Test fun guvensizYolVarsaArsivSilinmez() {
        val f = tar("kotu.tar") { t -> (evil + "iyi/x.txt").forEach { t.file(it) } }
        val ctx = FakeCtx()
        extract(f, ctx, ExtractOptions(dest.path, deleteArchive = true))
        assertTrue(f.exists())
        assertTrue(ctx.notes.any { it.contains("arşiv silinmedi") })
    }

    @Test fun tarSembolikBagYazilmaz() {
        // Önce hedef dışına bağ, sonra bağın "içine" dosya: klasik iki adımlı kaçış.
        val f = tar("bag.tar") { t ->
            t.putArchiveEntry(TarArchiveEntry("kapi", TarConstants.LF_SYMLINK).also { it.linkName = "/tmp" }); t.closeArchiveEntry()
            t.file("kapi/yazilan.txt")
            t.putArchiveEntry(TarArchiveEntry("sert", TarConstants.LF_LINK).also { it.linkName = "/etc/passwd" }); t.closeArchiveEntry()
        }
        val ctx = FakeCtx()
        extract(f, ctx, ExtractOptions(dest.path, deleteArchive = true))
        assertFalse(File("/tmp/yazilan.txt").exists())
        assertEquals(listOf("kapi", "kapi/yazilan.txt"), dest.names())
        assertTrue("bağlantılar atlandığı için arşiv durmalı", f.exists())
    }

    @Test fun ciktiTamamsaArsivSilinir() {
        val f = tar("iyi.tar") { it.file("a/b.txt") }
        extract(f, opts = ExtractOptions(dest.path, deleteArchive = true))
        assertFalse(f.exists())
        assertEquals("a/b.txt", File(dest, "a/b.txt").readText())
    }

    @Test fun atlananDosyaVarsaArsivSilinmez() {
        val f = tar("iyi.tar") { it.file("a.txt"); it.file("b.txt") }
        dest.put("a.txt", "eski")
        extract(f, opts = ExtractOptions(dest.path, deleteArchive = true, overwrite = OverwriteMode.SKIP))
        assertTrue(f.exists())
        assertEquals("eski", File(dest, "a.txt").readText())
    }

    @Test fun kesikArsivYarimDosyaBirakmaz() {
        val f = tar("kesik.tar") { it.file("tam.txt"); it.file("k/buyuk.bin", ByteArray(300_000) { 1 }) }
        f.writeBytes(f.readBytes().copyOf(150_000))
        dest.put("k/buyuk.bin", "eski sürüm")
        assertThrows(IOException::class.java) {
            extract(f, opts = ExtractOptions(dest.path, deleteArchive = true, overwrite = OverwriteMode.OVERWRITE))
        }
        assertTrue(f.exists())
        assertEquals("eski sürüm", File(dest, "k/buyuk.bin").readText())
        assertEquals(listOf("k", "k/buyuk.bin", "tam.txt"), dest.names())
    }

    @Test fun iptaldeYarimDosyaVeBosKlasorKalmaz() {
        val f = tar("b.tar") { it.file("k/alt/buyuk.bin", ByteArray(3_000_000) { it.toByte() }) }
        assertThrows(CancellationException::class.java) { extract(f, FakeCtx(cancelAfter = 1_000_000)) }
        assertFalse("bu işin açtığı klasörler kaldırılmalı", dest.exists())
    }

    @Test fun bombaSorulurVazgecilirseHicbirSeyKalmaz() {
        // 1,2 GB sıfır → ~1,2 MB gz. Boyut hiçbir başlıkta yazmaz; ancak açarken fark edilir.
        val f = File(tmp.root, "bomba.gz")
        GZIPOutputStream(f.outputStream(), 1 shl 16).use { g ->
            val zeros = ByteArray(1 shl 20)
            repeat(1200) { g.write(zeros) }
        }
        val ctx = FakeCtx(confirm = false)
        assertThrows(CancellationException::class.java) { extract(f, ctx) }
        assertEquals(1, ctx.confirms)
        assertFalse(dest.exists())
    }

    @Test fun yerDolmadanDurur() {
        val f = tar("b.tar.gz", gz = true) { it.file("sifir.bin", ByteArray(40_000_000)) }
        Space.usable = { 50L * 1024 * 1024 }
        assertThrows(IOException::class.java) { extract(f) }
        assertFalse(dest.exists())
    }

    @Test fun buyukKucukHarfFarkiVeriKaybettirmez() {
        // Telefon belleği harf duyarsızdır: ikisi aynı dosyaya yazılırdı.
        val f = tar("h.tar") { it.file("Oku.txt", "bir".toByteArray()); it.file("oku.txt", "iki".toByteArray()) }
        extract(f, opts = ExtractOptions(dest.path, overwrite = OverwriteMode.RENAME))
        assertEquals(listOf("Oku.txt", "oku (1).txt"), dest.names())
    }

    @Test fun acilanArsivKendiUzerineYazilamaz() {
        val f = tar("a.tar") { it.file("a.tar", "içteki".toByteArray()) }
        val size = f.length()
        extract(f, opts = ExtractOptions(tmp.root.path, overwrite = OverwriteMode.OVERWRITE))
        assertEquals(size, f.length())
        assertEquals("içteki", File(tmp.root, "a (1).tar").readText())
    }

    @Test fun secimVeOnekAtma() {
        val f = tar("s.tar") { t -> listOf("a/b/1", "a/b/c/2", "a/bb/3", "4").forEach { t.file(it) } }
        val n = extract(f, opts = ExtractOptions(dest.path, entries = listOf("a/b"), stripPrefix = "a/"))
        assertEquals(2, n)
        assertEquals(listOf("b", "b/1", "b/c", "b/c/2"), dest.names())
    }

    @Test fun yeniKlasorBitmedenGorunmezVeBitinceTam() {
        dest.put("durur.txt", "eski")
        val f = tar("y.tar") { t -> t.file("proje/a.txt"); t.file("proje/alt/b.txt"); t.file("Proje/c.txt"); t.file("tek.txt") }
        val ctx = FakeCtx()
        extract(f, ctx)
        assertEquals(listOf("durur.txt", "proje", "proje/a.txt", "proje/alt", "proje/alt/b.txt", "proje/c.txt", "tek.txt"), dest.names())
        assertEquals("eski", File(dest, "durur.txt").readText())
    }

    @Test fun ayniYoldaIkiGirdiSonuncusuKalir() {
        val f = tar("iki.tar") { t -> t.file("k/a.txt", "bir".toByteArray()); t.file("k/a.txt", "iki".toByteArray()) }
        extract(f, FakeCtx(ConflictAction.OVERWRITE))
        assertEquals("iki", File(dest, "k/a.txt").readText())
        assertEquals(listOf("k", "k/a.txt"), dest.names())
    }

    @Test fun kesikArsivdeTamamlananlarKalirGeciciKlasorKalmaz() {
        val f = tar("kesik.tar") { it.file("k/tam.txt"); it.file("k/buyuk.bin", ByteArray(300_000) { 1 }) }
        f.writeBytes(f.readBytes().copyOf(150_000))
        val ctx = FakeCtx()
        assertThrows(IOException::class.java) { extract(f, ctx) }
        assertEquals(listOf("k", "k/tam.txt"), dest.names())
        assertEquals(listOf("kesik.tar", "kutu"), tmp.root.list()!!.sorted())
        assertEquals("geçici klasör kalmamalı", listOf("hedef"), File(tmp.root, "kutu").list()!!.toList())
    }

    @Test fun hemDosyaHemKlasorAyniAdda() {
        val f = tar("c.tar") { t -> t.file("k/x/icerik.txt"); t.file("k/x", "dosya".toByteArray()) }
        val ctx = FakeCtx(ConflictAction.OVERWRITE)
        extract(f, ctx, ExtractOptions(dest.path, overwrite = OverwriteMode.OVERWRITE, deleteArchive = true))
        assertEquals(listOf("k", "k/x", "k/x/icerik.txt"), dest.names())
        assertTrue("çıkmayan dosya varken arşiv silinmez", f.exists())
    }

    @Test fun cokluCakismaTekSoru() {
        val f = tar("c.tar") { t -> listOf("a", "b").forEach { t.file(it) } }
        dest.put("a", "x"); dest.put("b", "x")
        val ctx = FakeCtx(ConflictAction.OVERWRITE, applyAll = true)
        extract(f, ctx)
        assertEquals(1, ctx.conflicts.size)
        assertEquals("b", File(dest, "b").readText())
    }

    @Test fun secimKumesi() {
        val s = EntrySelection(listOf("a/b/", "x"))
        assertTrue("a/b" in s && "a/b/c/d" in s && "x" in s)
        assertFalse("a" in s || "a/bb" in s || "xy" in s)
        assertTrue("ne olursa" in EntrySelection(null))
        assertNotNull(uniqueFile(tmp.root, "b.7z.001"))
        tmp.root.put("b.7z.001")
        assertEquals("b (1).7z.001", uniqueFile(tmp.root, "b.7z.001").name)
        assertNull(runBlocking { DestResolver(dest, OverwriteMode.ASK, "", null, FakeCtx()).target("../x", false) })
    }
}

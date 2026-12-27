package com.alideniz.adtfiles.archive

import com.alideniz.adtfiles.FakeCtx
import com.alideniz.adtfiles.tree
import kotlinx.coroutines.runBlocking
import net.lingala.zip4j.model.ZipParameters
import net.lingala.zip4j.model.enums.AesKeyStrength
import net.lingala.zip4j.model.enums.EncryptionMethod
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.nio.charset.Charset
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** Başka programların yazdığı tuhaf zip'lerde düzenleme: içerik bayt bayt aynı kalmalı. */
class ZipEditorTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun rename(f: File, from: String, to: String) = runBlocking { ArchiveEngine.renameEntry(f.path, from, to, null, FakeCtx()) }

    private fun javaZip(name: String, entries: Map<String, ByteArray>, cs: Charset = Charsets.UTF_8) = File(tmp.root, name).also { f ->
        ZipOutputStream(f.outputStream(), cs).use { z ->
            entries.forEach { (n, d) -> z.putNextEntry(ZipEntry(n)); z.write(d); z.closeEntry() }
        }
    }

    private fun read(f: File) = ZipFile(f).use { z -> z.entries().asSequence().associate { it.name to z.getInputStream(it).readBytes().toString(Charsets.UTF_8) } }

    @Test fun akislaYazilmisZip() { // boyutlar verinin arkasında (data descriptor)
        val f = javaZip("a.zip", linkedMapOf("bir.txt" to "1".toByteArray(), "k/iki.txt" to "2".repeat(5000).toByteArray(), "k/üç.txt" to "3".toByteArray()))
        rename(f, "k", "şişli")
        assertEquals(mapOf("bir.txt" to "1", "şişli/iki.txt" to "2".repeat(5000), "şişli/üç.txt" to "3"), read(f))
    }

    @Test fun onundeBaskaVeriOlanZip() { // kendiliğinden açılan (exe) arşiv gibi
        val z = javaZip("b.zip", mapOf("bir.txt" to "1".toByteArray(), "iki.txt" to "2".toByteArray()))
        val body = z.readBytes()
        val f = File(tmp.root, "sfx.zip").also { it.writeBytes(ByteArray(777) { 'M'.code.toByte() } + body) }
        val before = f.readBytes()
        try {
            rename(f, "bir.txt", "yeni.txt")
            assertEquals(mapOf("yeni.txt" to "1", "iki.txt" to "2"), read(f))
        } catch (_: IOException) {
            assertTrue("yapamıyorsa arşive dokunmamalı", before.contentEquals(f.readBytes()))
        }
    }

    @Test fun altmisBesBindenCokGirdi() { // zip64 dizini
        val f = File(tmp.root, "cok.zip")
        ZipOutputStream(f.outputStream()).use { z -> z.setLevel(0); for (i in 0 until 66_000) { z.putNextEntry(ZipEntry("d/$i")); z.closeEntry() } }
        rename(f, "d/65999", "son")
        ZipFile(f).use { z ->
            assertEquals(66_000, z.size())
            assertTrue(z.getEntry("d/son") != null && z.getEntry("d/65999") == null && z.getEntry("d/0") != null)
        }
    }

    @Test fun sifreliZipSifresizAdlandirilir() {
        val src = File(tmp.root, "gizli.txt").also { it.writeText("sır") }
        val f = File(tmp.root, "s.zip")
        net.lingala.zip4j.ZipFile(f, "parola".toCharArray()).use { z ->
            z.addFile(src, ZipParameters().apply { isEncryptFiles = true; encryptionMethod = EncryptionMethod.AES; aesKeyStrength = AesKeyStrength.KEY_STRENGTH_256 })
        }
        rename(f, "gizli.txt", "çok gizli.txt")
        net.lingala.zip4j.ZipFile(f, "parola".toCharArray()).use { z -> z.extractAll(File(tmp.root, "o").path) }
        assertEquals("sır", File(tmp.root, "o/çok gizli.txt").readText())
    }

    @Test fun sifreliZipeEklenenDeAyniGucteSifrelenir() {
        val src = File(tmp.root, "gizli.txt").also { it.writeText("sır") }
        val bos = File(tmp.root, ".nomedia").also { it.createNewFile() }
        val a = runBlocking { ArchiveEngine.create(listOf(src.path, bos.path), File(tmp.root, "s.zip").path, CompressOptions(ArchiveType.ZIP, password = "şifre"), FakeCtx()) }
        val yeni = File(tmp.root, "yeni.txt").also { it.writeText("bu da sır") }
        runBlocking { ArchiveEngine.addFiles(a, listOf(yeni.path), "", "şifre", FakeCtx()) }
        val e = runBlocking { ArchiveEngine.open(a) }.entries.first { it.path == "yeni.txt" }
        assertTrue("zayıf ZipCrypto değil AES olmalı: ${e.method}", e.encrypted && e.method!!.contains("AES"))
        val n = runBlocking { ArchiveEngine.extract(a, ExtractOptions(File(tmp.root, "o").path, password = "şifre"), FakeCtx()) }
        assertEquals("boş dosya da çıkmalı", 3, n)
        assertEquals("bu da sır", File(tmp.root, "o/yeni.txt").readText())
        assertThrows(Exception::class.java) { runBlocking { ArchiveEngine.addFiles(a, listOf(src.path), "k", "yanlış", FakeCtx()) } }
    }

    /** Başka programların (zip4j kullanan telefon uygulamaları) şifreli yazdığı boş dosya. */
    @Test fun baskaPrograminSifreliBosDosyasiAcilir() {
        val f = File(tmp.root, "z.zip")
        val bos = File(tmp.root, "bos.txt").also { it.createNewFile() }
        val dolu = File(tmp.root, "dolu.txt").also { it.writeText("var") }
        net.lingala.zip4j.ZipFile(f, "p".toCharArray()).use { z ->
            val p = ZipParameters().apply { isEncryptFiles = true; encryptionMethod = EncryptionMethod.AES; aesKeyStrength = AesKeyStrength.KEY_STRENGTH_256 }
            z.addFile(bos, p); z.addFile(dolu, p)
        }
        assertEquals(2, runBlocking { ArchiveEngine.extract(f.path, ExtractOptions(File(tmp.root, "o").path, password = "p"), FakeCtx()) })
        assertEquals(0L, File(tmp.root, "o/bos.txt").length())
        assertTrue(runBlocking { ArchiveEngine.test(f.path, "p", FakeCtx()) }.ok)
    }

    @Test fun silVeEkle() {
        val f = javaZip("se.zip", linkedMapOf("a" to "1".toByteArray(), "k/b" to ByteArray(70_000) { it.toByte() }, "k/c" to "3".toByteArray(), "d" to "4".toByteArray()))
        runBlocking { ArchiveEngine.deleteEntries(f.path, listOf("k", "a"), null, FakeCtx()) }
        assertEquals(mapOf("d" to "4"), read(f))
        val yeni = File(tmp.root, "ek.txt").also { it.writeText("ek") }
        runBlocking { ArchiveEngine.addFiles(f.path, listOf(yeni.path), "alt", null, FakeCtx()); ArchiveEngine.createFolder(f.path, "boş", null, FakeCtx()) }
        assertEquals(setOf("d", "alt/ek.txt", "boş/"), read(f).keys)
        runBlocking { ArchiveEngine.deleteEntries(f.path, listOf("d", "alt", "boş"), null, FakeCtx()) }
        ZipFile(f).use { assertEquals(0, it.size()) }
        runBlocking { ArchiveEngine.addFiles(f.path, listOf(yeni.path), "", null, FakeCtx()) }
        assertEquals("boşalan zip'e yeniden eklenebilmeli", mapOf("ek.txt" to "ek"), read(f))
    }

    @Test fun varOlanAdinUzerineYazmaz() {
        val f = javaZip("v.zip", mapOf("a" to "1".toByteArray(), "b" to "2".toByteArray()))
        val before = f.readBytes()
        assertThrows(IOException::class.java) { rename(f, "a", "b") }
        assertTrue(before.contentEquals(f.readBytes()))
    }

    @Test fun kesikZipOlduguGibiKalir() {
        val f = javaZip("kesik.zip", mapOf("a" to ByteArray(9000) { it.toByte() }, "b" to "2".toByteArray()))
        f.writeBytes(f.readBytes().copyOf(f.length().toInt() - 30))
        val before = tmp.root.tree()
        assertThrows(Exception::class.java) { rename(f, "a", "c") }
        assertEquals(before, tmp.root.tree())
    }
}

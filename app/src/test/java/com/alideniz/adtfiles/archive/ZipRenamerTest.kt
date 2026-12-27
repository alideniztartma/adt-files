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

/** Başka programların yazdığı tuhaf zip'lerde ad değiştirme: içerik bayt bayt aynı kalmalı. */
class ZipRenamerTest {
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

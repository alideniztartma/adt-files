package com.alideniz.adtfiles.archive

import com.alideniz.adtfiles.FakeCtx
import com.alideniz.adtfiles.ops.ConflictAction
import com.alideniz.adtfiles.ops.ConflictDetail
import com.alideniz.adtfiles.put
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.FileNotFoundException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Arşivin içinden düzenlenen dosyayı geri kaydetme ve bilinen şifrelerin denenmesi. */
class ReplaceEntryTest {
    @get:Rule val tmp = TemporaryFolder()

    @After fun reset() { ArchiveEngine.knownPasswords = { emptyList() }; ArchiveEngine.onPasswordWorked = { _, _ -> } }

    private fun src() = File(tmp.root, "belgeler").also { it.put("not.txt", "eski"); it.put("alt/başka.txt", "dokunma"); it.put("boş.txt", "") }
    private fun make(t: ArchiveType, pw: String? = null, names: Boolean = false) = runBlocking {
        ArchiveEngine.create(listOf(src().path), File(tmp.root, "a.${t.ext}").path, CompressOptions(t, password = pw, encryptNames = names), FakeCtx(ConflictAction.OVERWRITE))
    }
    private fun read(a: String, pw: String? = null, ctx: FakeCtx = FakeCtx()): Map<String, String> {
        val d = File(tmp.root, "o").also { it.deleteRecursively() }
        runBlocking { ArchiveEngine.extract(a, ExtractOptions(d.path, password = pw), ctx) }
        return d.walk().filter { it.isFile }.associate { it.relativeTo(d).path to it.readText() }
    }

    @Test fun herBicimdeYalnizcaODosyaDegisir() {
        val edited = tmp.root.put("önbellek/not.txt", "yeni metin, ğüşiöç")
        for (t in listOf(ArchiveType.ZIP, ArchiveType.SEVEN_Z, ArchiveType.TAR_GZ, ArchiveType.TAR_ZST)) {
            val a = make(t)
            runBlocking { ArchiveEngine.replaceEntry(a, "belgeler/not.txt", edited, null, FakeCtx()) }
            assertEquals(t.name, mapOf("belgeler/not.txt" to "yeni metin, ğüşiöç", "belgeler/alt/başka.txt" to "dokunma", "belgeler/boş.txt" to ""), read(a))
        }
    }

    @Test fun sifreliArsivdeSifreliKalir() {
        val edited = tmp.root.put("önbellek/not.txt", "yeni")
        for ((t, names) in listOf(ArchiveType.ZIP to false, ArchiveType.SEVEN_Z to false, ArchiveType.SEVEN_Z to true)) {
            val a = make(t, "parola", names)
            runBlocking { ArchiveEngine.replaceEntry(a, "belgeler/not.txt", edited, "parola", FakeCtx()) }
            assertEquals("yeni", read(a, "parola")["belgeler/not.txt"])
            val e = runBlocking { ArchiveEngine.open(a, "parola") }.entries.first { it.path == "belgeler/not.txt" }
            assertTrue("$t şifreli kalmalı", e.encrypted)
        }
    }

    @Test fun akislaYazilmisZipteDeOlur() {
        val f = File(tmp.root, "java.zip")
        ZipOutputStream(f.outputStream()).use { z -> for (n in listOf("a.txt", "şu.txt")) { z.putNextEntry(ZipEntry(n)); z.write(n.toByteArray()); z.closeEntry() } }
        runBlocking { ArchiveEngine.replaceEntry(f.path, "a.txt", tmp.root.put("ö/a.txt", "yeni"), null, FakeCtx()) }
        assertEquals(mapOf("a.txt" to "yeni", "şu.txt" to "şu.txt"), read(f.path))
    }

    @Test fun olmayanGirdiArsiviDegistirmez() {
        val a = make(ArchiveType.ZIP)
        val before = File(a).readBytes()
        assertThrows(FileNotFoundException::class.java) { runBlocking { ArchiveEngine.replaceEntry(a, "yok.txt", tmp.root.put("ö/x", "x"), null, FakeCtx()) } }
        assertTrue(before.contentEquals(File(a).readBytes()))
    }

    @Test fun kayitliSifreSormadanDenenir() {
        val a = make(ArchiveType.SEVEN_Z, "doğru", names = true)
        var worked = ""
        ArchiveEngine.knownPasswords = { listOf("yanlış", "doğru") }
        ArchiveEngine.onPasswordWorked = { _, p -> worked = p }
        val ctx = FakeCtx()
        assertEquals(3, read(a, ctx = ctx).size)
        assertTrue("sorulmamalıydı", ctx.asked.isEmpty())
        assertEquals("doğru", worked)
        assertEquals("doğru", runBlocking { ArchiveEngine.openWithKnown(a, null, null) }.second)
        ArchiveEngine.knownPasswords = { listOf("yanlış") }
        val ctx2 = FakeCtx(passwords = listOf("doğru"))
        assertEquals(3, read(a, ctx = ctx2).size)
        assertEquals("kullanıcı yanlış yazmadı, öyle denmemeli", listOf(false), ctx2.asked)
    }

    @Test fun yeniyseUzerineYaz() {
        fun d(old: Long, new: Long) = ConflictDetail(1, old, 1, new)
        assertEquals(ConflictAction.OVERWRITE, ConflictAction.NEWER.settle(d(1_000_000, 1_010_000)))
        assertEquals(ConflictAction.SKIP, ConflictAction.NEWER.settle(d(1_000_000, 1_001_000)))
        assertEquals(ConflictAction.SKIP, ConflictAction.NEWER.settle(d(1_010_000, 1_000_000)))
        assertEquals(ConflictAction.SKIP, ConflictAction.NEWER.settle(null))
        assertEquals(ConflictAction.RENAME, ConflictAction.RENAME.settle(null))
        val a = make(ArchiveType.ZIP)
        val out = File(tmp.root, "h")
        val fresh = out.put("belgeler/not.txt", "elimdeki yeni"); fresh.setLastModified(System.currentTimeMillis() + 60_000)
        val old = out.put("belgeler/alt/başka.txt", "çok eski"); old.setLastModified(1_000_000)
        runBlocking { ArchiveEngine.extract(a, ExtractOptions(out.path), FakeCtx(ConflictAction.NEWER)) }
        assertEquals("elimdeki yeni", fresh.readText())
        assertEquals("dokunma", old.readText())
    }
}

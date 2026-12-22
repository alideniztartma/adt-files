package com.alideniz.adtfiles.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class SafePathTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun kacisYollariReddedilir() {
        for (p in listOf("../a", "a/../../b", "..\\..\\b", "a/..", "..", "/../x", "./../x", "C:\\..\\x", "a/.. /b", "")) {
            assertNull(p, SafePath.relative(p))
        }
    }

    @Test fun mutlakYolIceriAlinir() {
        assertEquals("etc/passwd", SafePath.relative("/etc/passwd"))
        assertEquals("etc/passwd", SafePath.relative("//etc//passwd"))
        assertEquals("a/b", SafePath.relative("/./a/./b/"))
        assertEquals("C_/Windows/x.dll", SafePath.relative("C:\\Windows\\x.dll"))
    }

    @Test fun gecersizKarakterler() {
        assertEquals("a_b_.txt", SafePath.sanitizeName("a?b*.txt"))
        assertEquals("_", SafePath.sanitizeName("..."))
        assertEquals("_", SafePath.sanitizeName(" . "))
        assertEquals("ad", SafePath.sanitizeName("ad. "))
        assertEquals("a_b", SafePath.sanitizeName("a\u0000b"))
        assertTrue(SafePath.sanitizeName("ğ".repeat(300) + ".zip").toByteArray().size <= 255)
    }

    @Test fun bagUzerindenDisariYazilamaz() {
        val base = tmp.newFolder("hedef")
        val outside = tmp.newFolder("disari")
        Files.createSymbolicLink(File(base, "bag").toPath(), outside.toPath())
        assertNull(SafePath.resolve(base, "bag/x.txt"))
        assertNotNull(SafePath.resolve(base, "gercek/x.txt"))
        // "hedef2", "hedef" ile başlıyor ama içinde değil
        assertNull(SafePath.resolve(base, "../hedef2/x"))
    }

    @Test fun silmeBagiIzlemez() {
        val outside = tmp.newFolder("onemli")
        File(outside, "foto.jpg").writeText("x")
        val dir = tmp.newFolder("cop")
        Files.createSymbolicLink(File(dir, "bag").toPath(), outside.toPath())
        assertEquals(0, Trees.delete(dir))
        assertFalse(dir.exists())
        assertTrue(File(outside, "foto.jpg").exists())
    }
}

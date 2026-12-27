package com.alideniz.adtfiles.core

import com.alideniz.adtfiles.putRandom
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.RandomAccessFile

class DuplicatesTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun yalnizcaGercektenAyniOlanlar() {
        val r = tmp.root
        r.putRandom("Kamera/a.jpg", 300_000, 1).setLastModified(1_000_000)
        r.putRandom("Download/a (1).jpg", 300_000, 1).setLastModified(5_000_000)
        r.putRandom("WhatsApp/x.jpg", 300_000, 1).setLastModified(3_000_000)
        r.putRandom("ayrı.jpg", 300_000, 2) // aynı boyut, başka içerik
        // Başı ve sonu aynı, yalnızca ortası farklı: parça özeti yetmez
        r.putRandom("Download/orta.jpg", 300_000, 1)
        RandomAccessFile(File(r, "Download/orta.jpg"), "rw").use { it.seek(150_000); it.write(1); it.write(2); it.write(3); it.write(4) }
        r.putRandom("k1.txt", 40_000, 3); r.putRandom("k2.txt", 40_000, 3)
        r.putRandom(".gizli/k3.txt", 40_000, 3)
        r.putRandom("minik1", 100, 4); r.putRandom("minik2", 100, 4)
        val g = Duplicates.find(r)
        assertEquals(2, g.size)
        assertEquals(listOf("a.jpg", "x.jpg", "a (1).jpg"), g[0].files.map { it.name })
        assertEquals(600_000, g[0].wasted)
        assertEquals(setOf("k1.txt", "k2.txt"), g[1].files.map { it.name }.toSet())
        assertTrue(Duplicates.find(r, isCancelled = { true }).isEmpty())
    }
}

package com.alideniz.adtfiles.core

import com.alideniz.adtfiles.put
import com.alideniz.adtfiles.putRandom
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class StorageScanTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun toplamlarVeEnBuyukler() {
        val r = tmp.root
        r.putRandom("video/a.mp4", 5000)
        r.putRandom("video/kisa/b.mp4", 3000)
        r.putRandom("c.jpg", 100)
        r.put("bos/alt/x.txt", "")
        TrashBin(r).put(r.putRandom("silinen.bin", 700), 700)
        Files.createSymbolicLink(File(r, "dongu").toPath(), r.toPath())

        val rep = StorageScan.scan(r, { it.substringAfterLast('.') })
        assertEquals(8100L, rep.root.bytes)
        assertEquals(4, rep.root.files)
        assertEquals(100L, rep.root.ownBytes)
        assertTrue("çöp ayrı sayılır", rep.trashBytes >= 700)
        val video = rep.root.children.first()
        assertEquals("video", video.name)
        assertEquals(8000L, video.bytes)
        assertEquals("kisa", video.children.single().name)
        assertEquals(File(r, "video/kisa").path, video.children.single().path)
        assertEquals(listOf("mp4", "jpg", "txt"), rep.kinds.map { it.kind })
        assertEquals("a.mp4", rep.largest.first().name)
        assertEquals(File(r, "video/a.mp4").path, rep.largest.first().path)
    }

    @Test fun yalnizcaEnBuyuklerTutulur() {
        repeat(StorageScan.TOP + 50) { i -> tmp.root.putRandom("f$i.bin", i + 1) }
        val rep = StorageScan.scan(tmp.root, { "x" })
        assertEquals(StorageScan.TOP, rep.largest.size)
        assertEquals((StorageScan.TOP + 50).toLong(), rep.largest.first().size)
        assertEquals(51L, rep.largest.last().size)
    }

    @Test fun iptalEdilebilir() {
        repeat(20) { tmp.root.put("f$it") }
        var n = 0
        val rep = StorageScan.scan(tmp.root, { "x" }, isCancelled = { ++n > 5 })
        assertTrue(rep.root.files < 20)
    }
}

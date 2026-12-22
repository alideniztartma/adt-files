package com.alideniz.adtfiles.core

import com.alideniz.adtfiles.names
import com.alideniz.adtfiles.put
import com.alideniz.adtfiles.tree
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class TrashBinTest {
    @get:Rule val tmp = TemporaryFolder()
    private val root by lazy { tmp.newFolder("birim") }
    private val bin by lazy { TrashBin(root) }

    @Test fun silVeGeriAl() {
        root.put("DCIM/tatil/1.jpg")
        root.put("DCIM/tatil/alt/2.jpg")
        val before = root.tree()
        val item = bin.put(File(root, "DCIM/tatil"), 20)
        assertFalse(File(root, "DCIM/tatil").exists())
        val listed = bin.list().single()
        assertEquals(item, listed)
        assertEquals("tatil", listed.name)
        assertTrue(listed.isDir)
        assertEquals(File(root, "DCIM/tatil").path, listed.originalPath)

        bin.restore(item.id)
        assertTrue(bin.list().isEmpty())
        assertEquals(before, root.tree().filterKeys { !it.startsWith(TrashBin.DIR_NAME) })
    }

    @Test fun ayniAdliIkiDosyaVeDoluHedef() {
        val a = bin.put(root.put("a.txt", "bir"), 3, now = 1000)
        val b = bin.put(root.put("a.txt", "iki"), 3, now = 2000)
        assertEquals(listOf(b.id, a.id), bin.list().map { it.id })
        root.put("a.txt", "üç")
        assertEquals("a (1).txt", bin.restore(a.id).name)
        assertEquals("a (2).txt", bin.restore(b.id).name)
        assertEquals("üç", File(root, "a.txt").readText())
        assertEquals("bir", File(root, "a (1).txt").readText())
        assertEquals("iki", File(root, "a (2).txt").readText())
    }

    @Test fun eskiKlasorSilinmisseYenidenOlusur() {
        val item = bin.put(root.put("x/y/z.txt"), 1)
        Trees.delete(File(root, "x"))
        assertEquals(File(root, "x/y/z.txt").path, bin.restore(item.id).path)
    }

    @Test fun suresiDolanTemizlenir() {
        bin.put(root.put("eski"), 1, now = 1_000)
        bin.put(root.put("yeni"), 1, now = 9_000)
        assertEquals(1, bin.purge(before = 5_000))
        assertEquals(listOf("yeni"), bin.list().map { it.name })
    }

    @Test fun bilgisiBozukOgeYineKurtarilir() {
        val item = bin.put(root.put("a/b.txt", "veri"), 4)
        File(bin.dir, "${item.id}/bilgi.txt").writeText("yol=../../disari")
        assertEquals("veri", bin.restore(bin.list().single().id).readText())
        assertTrue(File(root, "b.txt").exists())
    }

    @Test fun copunKendisiVeDisaridakilerReddedilir() {
        bin.put(root.put("a"), 1)
        assertThrows(IOException::class.java) { bin.put(bin.dir, 1) }
        assertThrows(IOException::class.java) { bin.put(bin.list().single().file, 1) }
        assertThrows(IOException::class.java) { bin.put(tmp.newFile("baska"), 1) }
        assertThrows(IOException::class.java) { bin.restore("../../x") }
        assertEquals(0, bin.remove(".."))
        assertTrue(root.names().isNotEmpty())
    }

    @Test fun birimKoku() {
        assertEquals("/storage/emulated/0", TrashBin.volumeRootOf("/storage/emulated/0/Download/a"))
        assertEquals("/storage/1A2B-3C4D", TrashBin.volumeRootOf("/storage/1A2B-3C4D/a"))
        for (p in listOf("/storage/emulated/0", "/storage/emulated", "/storage/1A2B-3C4D", "/storage/self/primary/a", "/data/user/0/x")) {
            assertNull(p, TrashBin.volumeRootOf(p))
        }
    }
}

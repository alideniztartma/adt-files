package com.alideniz.adtfiles.core

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class TempFilesTest {
    @get:Rule val tmp = TemporaryFolder()

    @After fun reset() { TempFiles.init(File(tmp.root, "bos")) }

    @Test fun yarimKalanIsinArtigiSonrakiAcilistaSilinir() {
        val journal = File(tmp.root, "gunluk")
        TempFiles.init(journal)
        val part = TempFiles.create(tmp.root).also { it.writeText("yarım") }
        val stage = TempFiles.createDir(tmp.root).also { File(it, "a.zip").writeText("yarım") }
        // Süreç burada öldü: aynı günlükle yeniden başla.
        val saved = journal.readText()
        TempFiles.release(part)
        TempFiles.release(stage)
        part.writeText("yarım")
        stage.mkdir()
        val mine = File(tmp.root, "kullanicinin.txt").also { it.writeText("x") }
        journal.writeText(saved + "\n" + mine.absolutePath)

        TempFiles.init(journal)
        val fresh = TempFiles.create(tmp.root).also { it.writeText("sürüyor") } // temizlik bitmeden başlayan yeni iş
        assertEquals(2, TempFiles.sweep())
        assertFalse(part.exists())
        assertFalse(stage.exists())
        assertTrue("yalnızca bizim adlandırdıklarımız silinir", mine.exists())
        assertTrue("süren işin dosyası silinmez", fresh.exists())
        TempFiles.release(fresh)
        assertFalse(journal.exists())
    }
}

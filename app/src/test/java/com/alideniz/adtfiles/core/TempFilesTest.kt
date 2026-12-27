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
        // Süreç burada öldü; yeni süreç başka damgayla açılır: artıkları ve günlüğü eski damgaya çevir.
        val token = part.name.removePrefix(".adt-").substringBeforeLast('-')
        fun aged(f: File) = File(f.parentFile, f.name.replace(token, "eskidamga")).also { assertTrue(f.renameTo(it)) }
        val saved = journal.readText().trim().replace(token, "eskidamga")
        TempFiles.placed(part); TempFiles.placed(stage)
        val oldPart = aged(part); val oldStage = aged(stage)
        val other = File(tmp.root, ".adt-baskauygulama-1.adtpart").also { it.writeText("yan yana kurulu sürümün süren işi") }
        val legacy = File(tmp.root, ".adt-3k2x.adtpart").also { it.writeText("eski sürümün artığı") }
        val mine = File(tmp.root, "kullanicinin.txt").also { it.writeText("x") }
        journal.writeText(listOf(saved, mine.absolutePath, legacy.absolutePath).joinToString("\n"))

        TempFiles.init(journal)
        val fresh = TempFiles.create(tmp.root).also { it.writeText("sürüyor") } // temizlik bitmeden başlayan yeni iş
        assertEquals(3, TempFiles.sweep())
        assertFalse(oldPart.exists())
        assertFalse(oldStage.exists())
        assertFalse(legacy.exists())
        assertTrue("başka uygulamanın süren işine dokunulmaz", other.exists())
        assertTrue("yalnızca bizim adlandırdıklarımız silinir", mine.exists())
        assertTrue("süren işin dosyası silinmez", fresh.exists())
        TempFiles.settle()
        assertTrue("iş sürerken günlük durur", journal.exists())
        TempFiles.release(fresh)
        TempFiles.settle()
        assertFalse(journal.exists())
    }
}

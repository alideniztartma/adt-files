package com.alideniz.adtfiles.core

import com.alideniz.adtfiles.names
import com.alideniz.adtfiles.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class BatchRenameTest {
    @get:Rule val tmp = TemporaryFolder()
    private fun plan(rule: RenameRule, vararg names: String) = BatchRename.plan(names.map { it to false }, rule)

    @Test fun kurallar() {
        assertEquals(listOf("Tatil 09.jpg", "Tatil 10.jpg"), plan(RenameRule(base = "Tatil", number = true, start = 9), "IMG_1.jpg", "IMG_2.jpg"))
        assertEquals(listOf("yeni a.txt"), plan(RenameRule(find = "eski", replace = "yeni"), "ESKİ a.txt".replace("İ", "I")))
        assertEquals(listOf("ISPARTA İL.pdf"), plan(RenameRule(case = RenameRule.Case.UPPER), "ısparta il.pdf"))
        assertEquals(listOf("2026 not - son.tar.gz"), plan(RenameRule(prefix = "2026 ", suffix = " - son"), "not.tar.gz"))
        assertEquals("klasörde nokta uzantı değildir", listOf("v1.2 x"), BatchRename.plan(listOf("v1.2" to true), RenameRule(suffix = " x")))
    }

    @Test fun sorunlar() {
        assertNull(BatchRename.problem(listOf("a", "b"), listOf("c")))
        assertNotNull("ikisi aynı ad", BatchRename.problem(listOf("a", "A"), emptyList()))
        assertNotNull("başkası var", BatchRename.problem(listOf("a"), listOf("A")))
        assertNotNull(BatchRename.problem(listOf(""), emptyList()))
        assertNotNull(BatchRename.problem(listOf("a/b"), emptyList()))
    }

    @Test fun yerDegistirmeVeKaydirma() {
        val r = tmp.root
        for (n in listOf("1", "2", "3", "x")) r.put(n, "içerik $n")
        BatchRename.apply(listOf(File(r, "1") to "2", File(r, "2") to "3", File(r, "3") to "1", File(r, "x") to "X"))
        assertEquals(listOf("1", "2", "3", "X"), r.names())
        assertEquals(listOf("içerik 3", "içerik 1", "içerik 2", "içerik x"), listOf("1", "2", "3", "X").map { File(r, it).readText() })
    }

    @Test fun birAdimOlmazsaHepsiGeriAlinir() {
        val r = tmp.root
        for (n in listOf("a", "b", "c")) r.put(n)
        assertThrows(IOException::class.java) {
            BatchRename.apply(listOf(File(r, "a") to "a2", File(r, "b") to "b2", File(r, "c") to "c2")) { f, t -> t.name != "c2" && f.renameTo(t) }
        }
        assertEquals(listOf("a", "b", "c"), r.names())
    }

    @Test fun baskaDosyaninUzerineYazilmaz() {
        val r = tmp.root
        r.put("a"); r.put("dolu", "başkasının")
        assertThrows(IOException::class.java) { BatchRename.apply(listOf(File(r, "a") to "dolu")) }
        assertEquals("başkasının", File(r, "dolu").readText())
        assertEquals(listOf("a", "dolu"), r.names())
    }
}

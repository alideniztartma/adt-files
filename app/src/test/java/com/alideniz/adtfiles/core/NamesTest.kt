package com.alideniz.adtfiles.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NamesTest {
    @Test fun uzanti() {
        assertEquals("tar.gz", Names.extOf("yedek.TAR.GZ"))
        assertEquals("txt", Names.extOf("b.TXT"))
        assertEquals("", Names.extOf(".bashrc"))
        assertEquals("", Names.extOf("dosya"))
        assertEquals("", Names.extOf("nokta."))
        assertEquals("gz", Names.extOf(".tar.gz").substringAfterLast('.'))
    }

    private fun unique(name: String, isDir: Boolean = false, vararg taken: String) = Names.unique(name, isDir) { it in taken }

    @Test fun benzersizAd() {
        assertEquals("a.txt", unique("a.txt"))
        assertEquals("a (1).txt", unique("a.txt", false, "a.txt"))
        assertEquals("a (2).txt", unique("a.txt", false, "a.txt", "a (1).txt"))
        assertEquals("a (3).txt", unique("a (2).txt", false, "a (2).txt"))
        assertEquals("x (1).tar.gz", unique("x.tar.gz", false, "x.tar.gz"))
        assertEquals("v1.2 (1)", unique("v1.2", true, "v1.2"))
        assertEquals("b (99999999999999999999) (1)", unique("b (99999999999999999999)", true, "b (99999999999999999999)"))
    }

    @Test fun benzersizAdSiniriAsmaz() {
        val long = "ş".repeat(125) + ".txt" // 254 bayt
        val u = unique(long, false, long)
        assertTrue(u.toByteArray().size <= 255)
        assertTrue(u.endsWith(" (1).txt"))
    }

    @Test fun utf8KirpmaKarakterBolmez() {
        assertEquals("ş", Names.truncateUtf8("şş", 3))
        assertEquals("a", Names.truncateUtf8("a😀", 4))
        assertEquals("a😀", Names.truncateUtf8("a😀", 5))
        assertEquals("", Names.truncateUtf8("abc", 0))
    }

    @Test fun uzunAdUzantisiniKorur() {
        val f = Names.fit("x".repeat(400) + ".tar.gz")
        assertEquals(255, f.length)
        assertTrue(f.endsWith(".tar.gz"))
    }

    @Test fun gecersizAdlar() {
        for (bad in listOf("", "  ", ".", "..", "a/b", "a\u0000b", "x".repeat(256))) assertNotNull(bad, Names.problem(bad))
        assertNull(Names.problem("Yeni klasör (1)"))
    }

    @Test fun boyutBicimi() {
        assertEquals("0 B", formatBytes(0, true))
        assertEquals("1023 B", formatBytes(1023, true))
        assertEquals("1 KB", formatBytes(1024, true))
        assertEquals("1,5 KB", formatBytes(1536, true))
        assertEquals("10,0 KB", formatBytes(10240, true))
        assertEquals("1 MB", formatBytes(1024L * 1024 - 1, true))
        assertEquals("1 MB", formatBytes(999_999, false))
        assertEquals("—", formatBytes(-1, true))
        assertEquals("8 EB", formatBytes(Long.MAX_VALUE, true))
    }

    @Test fun dogalSiralama() {
        val c = NameKey.collator()
        val sorted = listOf("a10", "a2", "Çilek", "cam", "dağ", "a1", "ısı", "iki", "a02", "2", "10").sortedBy { NameKey.of(it, c) }
        assertEquals(listOf("2", "10", "a1", "a2", "a02", "a10", "cam", "Çilek", "dağ", "ısı", "iki"), sorted)
    }

    @Test fun siralamaTutarli() {
        // Tutarsız karşılaştırma TimSort'u çökertir: her üçlüde geçişlilik.
        val c = NameKey.collator()
        val keys = listOf("a", "A", "á", "a1", "1a", "a 1", "a01", "", "-", "_1", "٣", "3", "a\u0301", "🙂1", "🙂").map { NameKey.of(it, c) }
        for (x in keys) for (y in keys) {
            assertEquals(Integer.signum(x.compareTo(y)), -Integer.signum(y.compareTo(x)))
            for (z in keys) if (x <= y && y <= z) assertTrue(x <= z)
        }
    }
}

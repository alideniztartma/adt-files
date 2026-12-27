package com.alideniz.adtfiles.ops

import com.alideniz.adtfiles.FakeCtx
import com.alideniz.adtfiles.names
import com.alideniz.adtfiles.putRandom
import com.alideniz.adtfiles.tree
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class SplitJoinTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun bolVeBirlestir() {
        val f = tmp.root.putRandom("film.mkv", 1_000_001)
        val first = SplitJoin.split(f, 400_000, FakeCtx())
        assertEquals("film.mkv.001", first.name)
        assertEquals(listOf(400_000L, 400_000L, 200_001L), (1..3).map { File(tmp.root, "film.mkv.00$it").length() })
        val joined = SplitJoin.join(File(tmp.root, "film.mkv.002"), FakeCtx())
        assertEquals("aslı duruyorsa üzerine yazmaz", "film (1).mkv", joined.name)
        assertArrayEquals(f.readBytes(), joined.readBytes())
    }

    @Test fun eksikVeYarimParca() {
        val f = tmp.root.putRandom("a.bin", 1_000_000)
        SplitJoin.split(f, 300_000, FakeCtx())
        val two = File(tmp.root, "a.bin.002")
        val bytes = two.readBytes()
        two.writeBytes(bytes.copyOf(1000))
        assertTrue(assertThrows(IOException::class.java) { SplitJoin.join(two, FakeCtx()) }.message!!.contains("yarım"))
        two.delete()
        assertTrue(assertThrows(IOException::class.java) { SplitJoin.join(File(tmp.root, "a.bin.001"), FakeCtx()) }.message!!.contains("a.bin.002"))
    }

    @Test fun iptalIzBirakmaz() {
        val f = tmp.root.putRandom("a.bin", 2_000_000)
        val before = tmp.root.tree()
        assertThrows(CancellationException::class.java) { SplitJoin.split(f, 700_000, FakeCtx(cancelAfter = 1_000_000)) }
        assertEquals(before, tmp.root.tree())
        assertThrows(IOException::class.java) { SplitJoin.split(f, 1, FakeCtx()) }
        assertEquals(listOf("a.bin"), tmp.root.names())
    }
}

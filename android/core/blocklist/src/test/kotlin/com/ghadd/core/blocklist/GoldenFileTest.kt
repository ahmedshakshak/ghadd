package com.ghadd.core.blocklist

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import java.io.File
import java.nio.ByteBuffer

class GoldenFileTest {
    @Test
    fun `Go compiled file contains every source domain`() {
        val ghbl = File(System.getProperty("blocklist.goldenGhbl"))
        val txt = File(System.getProperty("blocklist.goldenTxt"))
        assumeTrue(ghbl.exists() && txt.exists())
        val domains =
            txt.readLines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }
        assertTrue(domains.isNotEmpty())
        val set = HashedDomainSet.read(ByteBuffer.wrap(ghbl.readBytes()))
        val matcher = DomainMatcher(listOf(BlockList("golden", "golden", set)))
        for (d in domains) {
            val normalized = DomainHash.normalize(d)!!
            assertTrue(set.contains(DomainHash.fnv1a64(normalized)), d)
            assertEquals(MatchResult.Blocked("golden", "golden"), matcher.match("sub.$d"), d)
        }
        assertEquals(domains.map { DomainHash.normalize(it) }.toSet().size, set.size)
    }
}

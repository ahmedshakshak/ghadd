package com.ghadd.core.blocklist

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.nio.ByteBuffer

class HashedDomainSetTest {
    private fun fails(
        buffer: ByteBuffer,
        fragment: String,
    ) {
        val e = assertThrows(GhblFormatException::class.java) { HashedDomainSet.read(buffer) }
        assertTrue(e.message!!.contains(fragment), e.message)
    }

    @Test
    fun `finds present and misses absent hashes`() {
        val set = HashedDomainSet.read(GhblWriter.sorted(1, 5, 9))
        assertEquals(3, set.size)
        assertTrue(set.contains(5))
        assertFalse(set.contains(6))
        assertFalse(set.contains(0))
    }

    @Test
    fun `empty set is valid`() = assertFalse(HashedDomainSet.read(GhblWriter.sorted()).contains(1))

    @Test
    fun `orders values above Long MAX_VALUE as unsigned`() {
        val big = -5L // 0xfffffffffffffffb
        val set = HashedDomainSet.read(GhblWriter.write(listOf(1L, Long.MAX_VALUE, Long.MIN_VALUE, big)))
        assertTrue(set.contains(big))
        assertTrue(set.contains(Long.MIN_VALUE))
        assertFalse(set.contains(-6L))
    }

    @Test
    fun `reads at a non-zero buffer offset`() {
        val file = GhblWriter.sorted(3, 4)
        val padded = ByteBuffer.allocate(file.remaining() + 5)
        padded.position(5)
        padded.put(file)
        padded.position(5)
        assertTrue(HashedDomainSet.read(padded).contains(4))
    }

    @Test
    fun `rejects bad magic`() = fails(GhblWriter.write(listOf(1), magic = "NOPE"), "magic")

    @Test
    fun `rejects bad version`() = fails(GhblWriter.write(listOf(1), version = 2), "version")

    @Test
    fun `rejects short header`() = fails(ByteBuffer.allocate(8), "short")

    @Test
    fun `rejects truncated data`() = fails(GhblWriter.write(listOf(1, 2), count = 3), "Truncated")

    @Test
    fun `rejects trailing bytes`() = fails(GhblWriter.write(listOf(1, 2), extraBytes = 8), "trailing")

    @Test
    fun `rejects unsorted data`() = fails(GhblWriter.write(listOf(5, 2)), "not sorted")

    @Test
    fun `rejects signed-sorted data`() = fails(GhblWriter.write(listOf(-5L, 1L)), "not sorted")

    @Test
    fun `rejects duplicates`() = fails(GhblWriter.write(listOf(2, 2)), "Duplicate")

    @Test
    fun `a domains text builds the same set as the compiler`() {
        val text = "\uFEFF# Draft\nFacebook.com\n\n  fbcdn.net  # shared CDN\nfacebook.com\n10.0.0.1\nfb.me extra\n"
        val set = HashedDomainSet.fromDomainsText(text)
        assertEquals(3, set.size)
        val matcher = DomainMatcher(listOf(BlockList("app-facebook", "apps", set)))
        assertEquals(MatchResult.Blocked("app-facebook", "apps"), matcher.match("graph.facebook.com"))
        assertEquals(MatchResult.Blocked("app-facebook", "apps"), matcher.match("scontent.xx.fbcdn.net"))
        assertEquals(MatchResult.Blocked("app-facebook", "apps"), matcher.match("fb.me"))
        assertEquals(MatchResult.NotListed, matcher.match("example.com"))
    }

    @Test
    fun `every curated app list builds as many entries as it lists`() {
        val dir = java.io.File("../../../blocklists/curated/apps")
        val files = dir.listFiles { f -> f.name.endsWith(".txt") }.orEmpty()
        assertTrue(files.isNotEmpty(), dir.absolutePath)
        for (file in files) {
            val names = file.readLines().map { it.substringBefore('#').trim() }.filter { it.isNotEmpty() }
            assertEquals(names.toSet().size, HashedDomainSet.fromDomainsText(file.readText()).size, file.name)
        }
    }
}

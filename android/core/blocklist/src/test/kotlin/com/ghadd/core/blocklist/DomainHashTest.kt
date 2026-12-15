package com.ghadd.core.blocklist

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.io.File

class DomainHashTest {
    @Serializable
    private class Vector(
        val domain: String,
        val fnv1a64: String,
        val hex: String,
    )

    @Serializable
    private class Vectors(
        val vectors: List<Vector>,
    )

    @Test
    fun `matches every spec vector`() {
        val text = File(System.getProperty("blocklist.testVectors")).readText()
        val vectors = Json { ignoreUnknownKeys = true }.decodeFromString<Vectors>(text).vectors
        assertEquals(7, vectors.size)
        for (v in vectors) {
            val hash = DomainHash.fnv1a64(v.domain)
            assertEquals(v.fnv1a64, hash.toULong().toString(), v.domain)
            assertEquals(v.hex, "%016x".format(hash), v.domain)
        }
    }

    @Test
    fun `trims and strips one trailing dot`() {
        assertEquals("example.com", DomainHash.normalize("  example.com.  "))
        assertEquals("example.com.", DomainHash.normalize("example.com.."))
    }

    @Test
    fun `lowercases ASCII`() = assertEquals("www.example.com", DomainHash.normalize("WWW.Example.COM"))

    @Test
    fun `strips wildcard and adblock syntax`() {
        assertEquals("ads.example.com", DomainHash.normalize("||ads.example.com^"))
        assertEquals("example.com", DomainHash.normalize("*.example.com"))
    }

    @Test
    fun `converts non-ASCII names to punycode`() {
        assertEquals("xn--mgbh0fb.xn--kgbechtv", DomainHash.normalize("مثال.إختبار"))
        assertEquals("xn--bcher-kva.example", DomainHash.normalize("Bücher.example"))
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "", "   ", ".", "bad name.com", "1.2.3.4", "0.0.0.0", "::1", "2001:db8::1",
            "localhost", "localhost.localdomain", "local", "broadcasthost", "LOCALHOST.", "||^",
        ],
    )
    fun `rejects`(name: String) = assertNull(DomainHash.normalize(name))
}

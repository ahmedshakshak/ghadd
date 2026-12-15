package com.ghadd.core.data

import com.ghadd.core.blocklist.GhblWriter
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Test list spec. [domains] are hashed into real `.ghbl` bytes. */
class TestList(
    val id: String,
    val domains: List<String>,
    val kind: String = "block",
    val category: String = "adult",
    val allowedIn: List<String> = listOf("play", "apk"),
    val defaultOn: List<String> = listOf("play", "apk"),
) {
    val file = "$id.ghbl"
    val bytes: ByteArray = GhblWriter.bytesOf(domains)
}

fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

fun manifestJson(
    lists: List<TestList>,
    generatedAt: String = "2026-12-15T00:00:00Z",
    shaFor: (TestList) -> String = { sha256(it.bytes) },
): String {
    val items =
        lists.joinToString(",") { l ->
            val on = l.defaultOn.joinToString(",") { "\"$it\":true" }
            val allowed = l.allowedIn.joinToString(",") { "\"$it\"" }
            """{"id":"${l.id}","category":"${l.category}","file":"${l.file}","count":${l.domains.size},""" +
                """"sha256":"${shaFor(l)}","license":"GPL-3.0","attribution":"x","kind":"${l.kind}",""" +
                """"defaultOn":{$on},"allowedIn":[$allowed]}"""
        }
    return """{"formatVersion":1,"generatedAt":"$generatedAt","lists":[$items]}"""
}

fun zipOf(entries: Map<String, ByteArray>): ByteArray {
    val out = ByteArrayOutputStream()
    ZipOutputStream(out).use { zip ->
        for ((name, bytes) in entries) {
            zip.putNextEntry(ZipEntry(name))
            zip.write(bytes)
            zip.closeEntry()
        }
    }
    return out.toByteArray()
}

fun buildZip(
    lists: List<TestList>,
    generatedAt: String = "2026-12-15T00:00:00Z",
    shaFor: (TestList) -> String = { sha256(it.bytes) },
    extra: Map<String, ByteArray> = emptyMap(),
): ByteArray {
    val entries = LinkedHashMap<String, ByteArray>()
    entries["manifest.json"] = manifestJson(lists, generatedAt, shaFor).toByteArray()
    entries["safesearch.json"] = """{"google.com":"forcesafesearch.google.com"}""".toByteArray()
    lists.forEach { entries[it.file] = it.bytes }
    entries.putAll(extra)
    return zipOf(entries)
}

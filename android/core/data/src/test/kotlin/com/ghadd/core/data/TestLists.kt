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

/** An extra file of the manifest (decision 0034). */
class TestExtra(
    val id: String,
    val file: String,
    val bytes: ByteArray,
    val sha256: String = sha256(bytes),
)

val SAFE_SEARCH_BYTES = """{"version":1,"rules":[]}""".toByteArray()

fun standardExtras(adRules: String = """{"version":7,"minAppVersion":1}""") =
    listOf(
        TestExtra("safesearch", "safesearch.json", SAFE_SEARCH_BYTES),
        TestExtra("ad-rules", "ad_rules.json", adRules.toByteArray()),
    )

fun manifestJson(
    lists: List<TestList>,
    generatedAt: String = "2026-12-15T00:00:00Z",
    shaFor: (TestList) -> String = { sha256(it.bytes) },
    extras: List<TestExtra>? = null,
): String {
    val extrasJson =
        extras?.let { e ->
            ""","extras":[""" + e.joinToString(",") { """{"id":"${it.id}","file":"${it.file}","sha256":"${it.sha256}"}""" } + "]"
        } ?: ""
    val items =
        lists.joinToString(",") { l ->
            val on = l.defaultOn.joinToString(",") { "\"$it\":true" }
            val allowed = l.allowedIn.joinToString(",") { "\"$it\"" }
            """{"id":"${l.id}","category":"${l.category}","file":"${l.file}","count":${l.domains.size},""" +
                """"sha256":"${shaFor(l)}","license":"GPL-3.0","attribution":"x","kind":"${l.kind}",""" +
                """"defaultOn":{$on},"allowedIn":[$allowed]}"""
        }
    return """{"formatVersion":1,"generatedAt":"$generatedAt","lists":[$items]$extrasJson}"""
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

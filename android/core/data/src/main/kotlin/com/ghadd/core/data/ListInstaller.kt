package com.ghadd.core.data

import com.ghadd.core.blocklist.GhblFormatException
import com.ghadd.core.blocklist.HashedDomainSet
import com.ghadd.core.blocklist.Manifest
import com.ghadd.core.model.Distribution
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.channels.FileChannel
import java.security.DigestOutputStream
import java.security.MessageDigest
import java.util.zip.ZipInputStream

/** Downloads a build zip and unpacks it into a staging directory, after checking every file. */
internal class ListInstaller(
    private val client: OkHttpClient,
    private val distribution: Distribution,
) {
    /**
     * Fills [staging] from [url]. Throws on any problem: HTTP error, bad zip, unsafe name, wrong sha256,
     * a list not allowed in [distribution], or a malformed `.ghbl`. The caller discards [staging] then.
     */
    fun install(
        url: HttpUrl,
        staging: File,
    ): Manifest {
        client.newCall(Request.Builder().url(url).build()).execute().use { response ->
            if (!response.isSuccessful) throw IOException("Download failed: HTTP ${response.code}")
            val body = response.body
            val hashes = unzip(body.byteStream(), staging)
            return verify(staging, hashes)
        }
    }

    private fun unzip(
        input: InputStream,
        dir: File,
    ): Map<String, String> {
        val hashes = HashMap<String, String>()
        var total = 0L
        ZipInputStream(input).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (entry.isDirectory) continue
                val name = entry.name
                if (name.isEmpty() || name == ".." || name == "." || '/' in name || '\\' in name) {
                    throw GhblFormatException("Unsafe zip entry name: $name")
                }
                if (hashes.containsKey(name)) throw GhblFormatException("Duplicate zip entry: $name")
                val digest = MessageDigest.getInstance("SHA-256")
                DigestOutputStream(FileOutputStream(File(dir, name)), digest).use { out ->
                    val buffer = ByteArray(BUFFER_SIZE)
                    while (true) {
                        val n = zip.read(buffer)
                        if (n < 0) break
                        total += n
                        if (total > MAX_UNPACKED_BYTES) throw GhblFormatException("Zip is too large")
                        out.write(buffer, 0, n)
                    }
                }
                hashes[name] = digest.digest().toHex()
            }
        }
        return hashes
    }

    private fun verify(
        dir: File,
        hashes: Map<String, String>,
    ): Manifest {
        if (MANIFEST !in hashes) throw GhblFormatException("Zip has no $MANIFEST")
        if (SAFE_SEARCH !in hashes) throw GhblFormatException("Zip has no $SAFE_SEARCH")
        val manifest = Manifest.parse(File(dir, MANIFEST).readText())
        val expected = mutableSetOf(MANIFEST, SAFE_SEARCH)
        for (list in manifest.lists) {
            manifest.requireAllowed(list.id, distribution)
            val actual = hashes[list.file] ?: throw GhblFormatException("Zip has no file ${list.file} for ${list.id}")
            if (!actual.equals(list.sha256, ignoreCase = true)) {
                throw GhblFormatException("sha256 mismatch for ${list.id}")
            }
            val set = FileChannel.open(File(dir, list.file).toPath()).use { HashedDomainSet.read(it.mapReadOnly()) }
            if (set.size.toLong() != list.count) throw GhblFormatException("Count mismatch for ${list.id}")
            expected += list.file
        }
        dir
            .listFiles()
            .orEmpty()
            .filter { it.name !in expected }
            .forEach { it.delete() }
        return manifest
    }

    companion object {
        const val MANIFEST = "manifest.json"
        const val SAFE_SEARCH = "safesearch.json"
        private const val BUFFER_SIZE = 64 * 1024
        private const val MAX_UNPACKED_BYTES = 256L * 1024 * 1024
    }
}

private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

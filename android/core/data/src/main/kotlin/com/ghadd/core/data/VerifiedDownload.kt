package com.ghadd.core.data

import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

/**
 * Downloads one large release file (decision 0057, amended), as the list downloads do (decisions
 * 0023, 0034): check the bytes, then move them into place in one step.
 *
 * The bytes grow in a part file. A break keeps the part, and the next try asks only for the rest.
 * The finished part must have the expected size and sha256. Only then it is renamed to the target.
 * So the target is complete and checked, or absent.
 */
class VerifiedDownload(
    private val client: OkHttpClient,
) {
    /** The bytes do not match. The part is deleted, so the next try starts from zero. */
    class CheckFailed(
        message: String,
    ) : IOException(message)

    /** HTTP 404: the release has no such file. Trying again does not help. */
    class NotFound(
        message: String,
    ) : IOException(message)

    /**
     * Downloads [url] into [target] through [partial]. [onProgress] gets the bytes on disk so far.
     * It may throw to stop the download; the part then stays for the next try. Throws
     * [CheckFailed], [NotFound] or another [IOException]. Blocking: call it off the main thread.
     */
    fun fetch(
        url: HttpUrl,
        target: File,
        partial: File,
        sha256: String,
        size: Long,
        onProgress: (Long) -> Unit = {},
    ) {
        require(size > 0L) { "size must be positive" }
        partial.parentFile?.mkdirs()
        if (partial.isFile && partial.length() > size) partial.delete()
        var have = if (partial.isFile) partial.length() else 0L
        if (have < size) have = download(url, partial, have, size, onProgress)
        if (have < size) throw IOException("${target.name}: the download ended after $have of $size bytes")
        val actual = sha256Of(partial)
        if (partial.length() != size || !actual.equals(sha256, ignoreCase = true)) {
            partial.delete()
            throw CheckFailed("${target.name}: sha256 mismatch")
        }
        target.parentFile?.mkdirs()
        Files.move(partial.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    }

    /** Fills [partial] from [have] on. Returns the bytes on disk after the response ends. */
    private fun download(
        url: HttpUrl,
        partial: File,
        have: Long,
        size: Long,
        onProgress: (Long) -> Unit,
    ): Long {
        val request = Request.Builder().url(url)
        if (have > 0L) request.header("Range", "bytes=$have-")
        client.newCall(request.build()).execute().use { response ->
            if (response.code == HTTP_NOT_FOUND) throw NotFound("${partial.name}: HTTP 404 for $url")
            if (response.code == HTTP_RANGE_NOT_SATISFIABLE) {
                partial.delete()
                throw IOException("HTTP 416: the part cannot resume, the next try starts again")
            }
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            val resumed = have > 0L && response.code == HTTP_PARTIAL
            if (resumed && rangeStart(response.header("Content-Range")) != have) {
                partial.delete()
                throw IOException("the server resumed at another byte, the next try starts again")
            }
            // A plain 200 answer is the whole file: start again from zero.
            var total = if (resumed) have else 0L
            FileOutputStream(partial, resumed).use { out ->
                val input = response.body.byteStream()
                val buffer = ByteArray(BUFFER_SIZE)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    total += n
                    if (total > size) {
                        out.close()
                        partial.delete()
                        throw CheckFailed("${partial.name}: more than $size bytes")
                    }
                    out.write(buffer, 0, n)
                    onProgress(total)
                }
                out.fd.sync()
            }
            return total
        }
    }

    private fun rangeStart(contentRange: String?): Long? =
        contentRange
            ?.removePrefix("bytes ")
            ?.substringBefore('-')
            ?.trim()
            ?.toLongOrNull()

    private fun sha256Of(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(BUFFER_SIZE)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private companion object {
        const val BUFFER_SIZE = 64 * 1024
        const val HTTP_PARTIAL = 206
        const val HTTP_NOT_FOUND = 404
        const val HTTP_RANGE_NOT_SATISFIABLE = 416
    }
}

package com.ghadd.core.data

import com.ghadd.core.blocklist.GhblFormatException
import com.ghadd.core.blocklist.HashedDomainSet
import com.ghadd.core.blocklist.ManifestList
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.nio.channels.FileChannel
import java.security.DigestOutputStream
import java.security.MessageDigest

/** Checks shared by the zip and the per-file installers. */
internal object FileChecks {
    private const val BUFFER_SIZE = 64 * 1024

    /** Throws unless [file] parses as a `.ghbl` with the manifest's count. */
    fun requireGhbl(
        file: File,
        list: ManifestList,
    ) {
        val set = FileChannel.open(file.toPath()).use { HashedDomainSet.read(it.mapReadOnly()) }
        if (set.size.toLong() != list.count) throw GhblFormatException("Count mismatch for ${list.id}")
    }

    /**
     * Copies [input] into [target] and returns its sha256 in lowercase hex.
     * Throws [GhblFormatException] once more than [maxBytes] arrive. [onBytes] gets each chunk's size.
     */
    fun copyHashed(
        input: InputStream,
        target: File,
        maxBytes: Long,
        onBytes: (Int) -> Unit = {},
    ): String {
        val digest = MessageDigest.getInstance("SHA-256")
        var total = 0L
        DigestOutputStream(FileOutputStream(target), digest).use { out ->
            val buffer = ByteArray(BUFFER_SIZE)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                total += n
                if (total > maxBytes) throw GhblFormatException("${target.name} is too large")
                onBytes(n)
                out.write(buffer, 0, n)
            }
        }
        return digest.digest().toHex()
    }

    fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
}

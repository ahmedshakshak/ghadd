package com.ghadd.core.data

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.util.UUID

/**
 * Holds list sets under [root]. Each set is a directory `set-<id>`. The file `CURRENT` names the active set.
 * A new set becomes active by one atomic rename of `CURRENT`, so readers see the old or the new set, never a mix.
 */
internal class ListSetDirectory(
    private val root: File,
) {
    private val pointer = File(root, POINTER)

    /** The active set, or null on first run or when the pointer is stale. */
    fun current(): File? {
        val name = runCatching { pointer.readText().trim() }.getOrNull() ?: return null
        if (!name.startsWith(PREFIX) || '/' in name) return null
        return File(root, name).takeIf { it.isDirectory }
    }

    /** Time the active set was installed, in epoch milliseconds, or null on first run. */
    fun installedAt(): Long? = pointer.takeIf { it.isFile }?.lastModified()

    /** Creates an empty directory for a set that is not active yet. */
    fun newStaging(): File {
        root.mkdirs()
        prune(keep = current())
        return File(root, PREFIX + UUID.randomUUID()).also { it.mkdirs() }
    }

    /** Syncs the files of [staging] to disk, then makes it the active set. Older sets are deleted. */
    fun activate(staging: File) {
        staging.listFiles().orEmpty().forEach { sync(it) }
        syncDirectory(staging)
        val temp = File(root, "$POINTER.tmp")
        FileOutputStream(temp).use {
            it.write(staging.name.toByteArray())
            it.fd.sync()
        }
        Files.move(temp.toPath(), pointer.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        syncDirectory(root)
        prune(keep = staging)
    }

    /** Deletes [staging] after a failed install. */
    fun discard(staging: File) {
        staging.deleteRecursively()
    }

    private fun prune(keep: File?) {
        root
            .listFiles()
            .orEmpty()
            .filter { it.name.startsWith(PREFIX) && it != keep }
            .forEach { it.deleteRecursively() }
    }

    private fun sync(file: File) {
        FileChannel.open(file.toPath(), StandardOpenOption.WRITE).use { it.force(true) }
    }

    private fun syncDirectory(dir: File) {
        // Opening a directory is not supported everywhere. The rename is still atomic without this.
        try {
            FileChannel.open(dir.toPath(), StandardOpenOption.READ).use { it.force(true) }
        } catch (_: IOException) {
        }
    }

    private companion object {
        const val POINTER = "CURRENT"
        const val PREFIX = "set-"
    }
}

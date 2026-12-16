package com.ghadd.core.data

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class ListSetDirectoryTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val sets by lazy { ListSetDirectory(tmp.root.resolve("lists")) }

    private fun install(content: ByteArray): File {
        val staging = sets.newStaging()
        staging.resolve("a.ghbl").writeBytes(content)
        sets.activate(staging)
        return staging
    }

    @Test
    fun aNewSetWaitsForAReadOfTheOldOne() {
        // Review 2026-12-16: a load could open files of a set that a refresh had just deleted.
        install(byteArrayOf(1))
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        var read: ByteArray? = null
        val reader =
            thread {
                read =
                    sets.withCurrent { dir ->
                        entered.countDown()
                        release.await(5, TimeUnit.SECONDS)
                        File(dir, "a.ghbl").readBytes()
                    }
            }
        assertTrue(entered.await(5, TimeUnit.SECONDS))
        val staging = sets.newStaging().also { it.resolve("a.ghbl").writeBytes(byteArrayOf(2)) }
        val writer = thread { sets.activate(staging) }
        writer.join(200)
        assertTrue("activation must wait for the reader", writer.isAlive)
        release.countDown()
        reader.join(5_000)
        writer.join(5_000)
        assertArrayEquals(byteArrayOf(1), read)
        assertArrayEquals(byteArrayOf(2), sets.withCurrent { File(it, "a.ghbl").readBytes() })
    }
}

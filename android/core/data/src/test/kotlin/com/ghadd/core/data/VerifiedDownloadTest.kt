package com.ghadd.core.data

import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.CopyOnWriteArrayList

/** Decision 0057, amended: the graphics chip model downloads, resumes, is checked, then moves into place. */
class VerifiedDownloadTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val server = MockWebServer()
    private val bytes = ByteArray(300_000) { (it * 31 % 251).toByte() }
    private val sha = sha(bytes)
    private val size = bytes.size.toLong()

    /** Serves [body] as `gender-gpu.tflite`, with ranges when [ranges] is true. */
    private inner class Release : Dispatcher() {
        var body: ByteArray = bytes
        var ranges = true
        var code = 200
        val rangeHeaders = CopyOnWriteArrayList<String?>()

        override fun dispatch(request: RecordedRequest): MockResponse {
            val range = request.headers["Range"]
            rangeHeaders += range
            if (code != 200) return MockResponse.Builder().code(code).build()
            val from = range?.removePrefix("bytes=")?.removeSuffix("-")?.toIntOrNull()
            if (from == null || !ranges) return MockResponse.Builder().body(Buffer().write(body)).build()
            if (from >= body.size) return MockResponse.Builder().code(416).build()
            return MockResponse
                .Builder()
                .code(206)
                .addHeader("Content-Range", "bytes $from-${body.size - 1}/${body.size}")
                .body(Buffer().write(body.copyOfRange(from, body.size)))
                .build()
        }
    }

    private val release = Release()
    private val download = VerifiedDownload(OkHttpClient())
    private val target get() = File(tmp.root, "models/gender-gpu.tflite")
    private val partial get() = File(tmp.root, "models-partial/$sha.part")

    @Before
    fun setUp() {
        server.dispatcher = release
        server.start()
    }

    @After
    fun tearDown() {
        server.close()
    }

    private fun sha(data: ByteArray) = MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) }

    private fun fetch(
        expectedSha: String = sha,
        expectedSize: Long = size,
        onProgress: (Long) -> Unit = {},
    ) = download.fetch(server.url("/models/gender-gpu.tflite"), target, partial, expectedSha, expectedSize, onProgress)

    /** Stands for a lost Wi-Fi: the job stops in the middle. */
    private class Stopped : RuntimeException()

    private fun fetchUntil(bytesOnDisk: Long) {
        try {
            fetch { if (it >= bytesOnDisk) throw Stopped() }
            fail("the download should have stopped")
        } catch (e: Stopped) {
            // The part stays.
        }
    }

    @Test
    fun `a checked file moves into place and the part is gone`() {
        val progress = ArrayList<Long>()
        fetch { progress += it }
        assertTrue(target.readBytes().contentEquals(bytes))
        assertFalse(partial.exists())
        assertEquals(size, progress.last())
        assertNull("the first try asks for the whole file", release.rangeHeaders.single())
    }

    @Test
    fun `a stopped download leaves no target and resumes from its part`() {
        fetchUntil(100_000)
        assertFalse("never a half file where the store looks", target.exists())
        val kept = partial.length()
        assertTrue(kept in 100_000L until size)

        fetch()
        assertEquals("bytes=$kept-", release.rangeHeaders.last())
        assertTrue(target.readBytes().contentEquals(bytes))
        assertFalse(partial.exists())
    }

    @Test
    fun `a server without ranges sends the whole file again`() {
        fetchUntil(100_000)
        release.ranges = false
        fetch()
        assertTrue(target.readBytes().contentEquals(bytes))
    }

    @Test
    fun `wrong bytes delete the part and never reach the target`() {
        release.body = bytes.copyOf().also { it[7] = (it[7] + 1).toByte() }
        try {
            fetch()
            fail("a wrong hash must fail")
        } catch (e: VerifiedDownload.CheckFailed) {
            assertTrue(e.message!!.contains("sha256 mismatch"))
        }
        assertFalse(target.exists())
        assertFalse("the next try starts from zero", partial.exists())
    }

    @Test
    fun `a file larger than models json says is stopped and deleted`() {
        release.body = bytes + bytes
        try {
            fetch()
            fail("a larger file must fail")
        } catch (e: VerifiedDownload.CheckFailed) {
            assertTrue(e.message!!.contains("more than"))
        }
        assertFalse(target.exists())
        assertFalse(partial.exists())
    }

    @Test
    fun `a shorter file keeps its part for the next try`() {
        release.body = bytes.copyOf(1_000)
        try {
            fetch()
            fail("a short file must fail")
        } catch (e: VerifiedDownload.CheckFailed) {
            fail("a short answer is a break, not a bad file")
        } catch (e: IOException) {
            assertTrue(e.message!!.contains("1000 of $size"))
        }
        assertFalse(target.exists())
        assertEquals(1_000L, partial.length())
    }

    @Test
    fun `a part larger than the file is dropped`() {
        partial.parentFile!!.mkdirs()
        partial.writeBytes(bytes + bytes)
        fetch()
        assertNull(release.rangeHeaders.single())
        assertTrue(target.readBytes().contentEquals(bytes))
    }

    @Test
    fun `a missing release file is not found, and other errors are plain failures`() {
        release.code = 404
        try {
            fetch()
            fail("404 must fail")
        } catch (e: VerifiedDownload.NotFound) {
            assertTrue(e.message!!.contains("404"))
        }
        release.code = 503
        try {
            fetch()
            fail("503 must fail")
        } catch (e: VerifiedDownload.NotFound) {
            fail("503 may work later")
        } catch (e: VerifiedDownload.CheckFailed) {
            fail("503 may work later")
        } catch (e: IOException) {
            assertEquals("HTTP 503", e.message)
        }
        assertFalse(target.exists())
    }

    @Test
    fun `a finished part from a break is checked without a request`() {
        partial.parentFile!!.mkdirs()
        partial.writeBytes(bytes)
        fetch()
        assertTrue(release.rangeHeaders.isEmpty())
        assertTrue(target.readBytes().contentEquals(bytes))
    }

    @Test
    fun `an old target is replaced in one step`() {
        target.parentFile!!.mkdirs()
        target.writeText("gpu model of the last release")
        fetch()
        assertTrue(target.readBytes().contentEquals(bytes))
        assertEquals(listOf("gender-gpu.tflite"), target.parentFile!!.list()!!.toList())
    }
}

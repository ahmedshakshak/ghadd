package com.ghadd.feature.shield

import com.ghadd.core.data.VerifiedDownload
import com.ghadd.core.detection.GpuCrashGuard
import com.ghadd.core.detection.GpuVerdictStore
import com.ghadd.core.detection.ModelSource
import com.ghadd.core.detection.ModelStore
import com.ghadd.core.model.GpuDownloadPhase
import com.ghadd.core.model.GpuDownloadStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/**
 * Decision 0057, amended: slow phones download the graphics chip model on Wi-Fi. The shield keeps
 * the verdict and queues the job; the job checks the file; a waiting shield tries it without a restart.
 */
class GpuModelDownloadsTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val gpuBytes = "float16 encoder for the graphics chip".encodeToByteArray()
    private val version = 3L
    private val baseUrl = "https://github.com/ahmedshakshak/ghadd/releases/download/models-20261220-abcdef0/".toHttpUrl()

    private fun sha(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private class Scheduler : GpuModelScheduler {
        var requests = 0
        var cancels = 0

        override fun request() {
            requests++
        }

        override fun cancel() {
            cancels++
        }
    }

    /** Writes the file the way [VerifiedDownload] does: the part, then the target. */
    private inner class Fetcher(
        val body: () -> ByteArray = { gpuBytes },
        val error: IOException? = null,
    ) : GpuFileFetcher {
        val urls = ArrayList<HttpUrl>()
        val progress = ArrayList<Long>()

        override suspend fun fetch(
            url: HttpUrl,
            target: File,
            partial: File,
            sha256: String,
            size: Long,
            onProgress: (Long) -> Unit,
        ) {
            urls += url
            error?.let { throw it }
            val data = body()
            partial.parentFile!!.mkdirs()
            partial.writeBytes(data)
            onProgress(data.size.toLong())
            progress += data.size.toLong()
            if (sha(data) != sha256) {
                partial.delete()
                throw VerifiedDownload.CheckFailed("${target.name}: sha256 mismatch")
            }
            target.parentFile!!.mkdirs()
            check(partial.renameTo(target))
        }
    }

    private inner class Phone(
        manifest: String? = modelsJson(gpu = gpuSection(sha(gpuBytes), gpuBytes.size.toLong())),
        bundledGpu: ByteArray? = null,
    ) {
        private val root = tmp.newFolder()
        val dl = File(root, "files/models")
        val partial = File(root, "files/models-partial")
        val noBackup = File(root, "no-backup")
        val assets = HashMap<String, ByteArray>()
        val scheduler = Scheduler()
        val status = MutableStateFlow<GpuDownloadStatus?>(null)
        val published = ArrayList<GpuDownloadStatus>()
        val landed = MutableStateFlow(0)
        val guard = GpuCrashGuard(File(noBackup, "gpu-gender-attempt"))
        val verdicts = GpuVerdictStore(File(noBackup, "gpu-gender-verdict"))
        val store = ModelStore(dl, ModelSource { assets[it]?.inputStream() }, File(noBackup, "models-bundled"), partial)

        init {
            manifest?.let { assets["models.json"] = it.encodeToByteArray() }
            bundledGpu?.let { assets[GPU_FILE] = it }
        }

        val downloads =
            GpuModelDownloads(
                store = store,
                verdicts = verdicts,
                guard = guard,
                versionCode = version,
                baseUrl = baseUrl,
                scheduler = scheduler,
                status = status,
                publish = {
                    published += it
                    status.value = it
                },
                landedCount = landed,
                landed = { landed.value++ },
            )

        val file get() = File(dl, GPU_FILE)
    }

    @Test
    fun `a fast phone keeps its verdict, never queues and drops a queued download`() {
        val phone = Phone()
        assertNull(phone.downloads.onShieldStart(39L))
        assertEquals(39L, phone.verdicts.read())
        assertEquals(0, phone.scheduler.requests)
        assertEquals(1, phone.scheduler.cancels)
        assertEquals(
            GpuDownloadStatus(GpuDownloadPhase.NOT_NEEDED, size = gpuBytes.size.toLong(), reason = "fast phone"),
            phone.status.value,
        )
    }

    @Test
    fun `a slow phone with no file queues the job and waits for wifi`() {
        val phone = Phone()
        val seen = phone.downloads.onShieldStart(1217L)
        assertEquals(0, seen)
        assertEquals(1217L, phone.verdicts.read())
        assertEquals(1, phone.scheduler.requests)
        assertEquals(GpuDownloadPhase.WAITING_FOR_WIFI, phone.status.value!!.phase)
    }

    @Test
    fun `no queue without a usable gpu section, with the file there, or with a tripped guard`() {
        val plain = Phone(manifest = modelsJson(gpu = null))
        assertNull(plain.downloads.onShieldStart(1217L))
        assertEquals("no gpu section", plain.status.value!!.reason)

        val noSize = Phone(manifest = modelsJson(gpu = gpuSection(sha(gpuBytes), size = null)))
        assertNull(noSize.downloads.onShieldStart(1217L))
        assertEquals("no gpu section", noSize.status.value!!.reason)

        val there = Phone().apply { file.apply { parentFile!!.mkdirs() }.writeBytes(gpuBytes) }
        assertNull(there.downloads.onShieldStart(1217L))
        assertEquals(GpuDownloadPhase.DOWNLOADED, there.status.value!!.phase)

        val bundled = Phone(bundledGpu = gpuBytes)
        assertNull(bundled.downloads.onShieldStart(1217L))

        val crashed = Phone().apply { guard.arm(sha(gpuBytes), version) }
        assertNull(crashed.downloads.onShieldStart(1217L))
        assertEquals("crash guard", crashed.status.value!!.reason)

        for (phone in listOf(plain, noSize, there, bundled, crashed)) assertEquals(0, phone.scheduler.requests)
    }

    @Test
    fun `the job downloads only on a slow phone, on an unmetered network`() =
        runTest {
            // Never measured: nothing to do.
            val fresh = Phone()
            val fetcher = Fetcher()
            assertEquals(GpuDownloadOutcome.DONE, fresh.downloads.run(unmetered = true, fetcher))
            assertEquals("not measured", fresh.status.value!!.reason)

            val fast = Phone().apply { verdicts.write(39L) }
            assertEquals(GpuDownloadOutcome.DONE, fast.downloads.run(unmetered = true, fetcher))
            assertEquals("fast phone", fast.status.value!!.reason)

            val metered = Phone().apply { verdicts.write(1217L) }
            assertEquals(GpuDownloadOutcome.RETRY, metered.downloads.run(unmetered = false, fetcher))
            assertEquals(GpuDownloadPhase.WAITING_FOR_WIFI, metered.status.value!!.phase)

            val crashed =
                Phone().apply {
                    verdicts.write(1217L)
                    guard.arm(sha(gpuBytes), version)
                }
            assertEquals(GpuDownloadOutcome.DONE, crashed.downloads.run(unmetered = true, fetcher))
            assertEquals("crash guard", crashed.status.value!!.reason)

            val plain = Phone(manifest = modelsJson(gpu = null)).apply { verdicts.write(1217L) }
            assertEquals(GpuDownloadOutcome.DONE, plain.downloads.run(unmetered = true, fetcher))

            assertTrue("no byte moved", fetcher.urls.isEmpty())
            for (phone in listOf(fresh, fast, metered, crashed, plain)) assertFalse(phone.file.exists())
        }

    @Test
    fun `a downloaded file lands, and a waiting shield tries it without a restart`() =
        runTest {
            val phone = Phone()
            val seen = phone.downloads.onShieldStart(1217L)!!
            val shield = async { phone.downloads.awaitFile(seen) }
            yield()
            assertFalse("the shield waits on the default model", shield.isCompleted)

            val fetcher = Fetcher()
            assertEquals(GpuDownloadOutcome.DONE, phone.downloads.run(unmetered = true, fetcher))
            assertEquals(baseUrl.resolve(GPU_FILE), fetcher.urls.single())
            assertTrue(phone.file.readBytes().contentEquals(gpuBytes))
            assertEquals(GpuDownloadStatus(GpuDownloadPhase.DOWNLOADED, size = gpuBytes.size.toLong()), phone.status.value)
            assertTrue(phone.published.any { it.phase == GpuDownloadPhase.DOWNLOADING })
            shield.await()
            assertEquals(1, phone.landed.value)

            // The next run finds it checked and in place: no second download, no second landing.
            assertEquals(GpuDownloadOutcome.DONE, phone.downloads.run(unmetered = true, fetcher))
            assertEquals(1, fetcher.urls.size)
            assertEquals(1, phone.landed.value)
            assertNull("the next shield start does not wait", phone.downloads.onShieldStart(1217L))
        }

    @Test
    fun `wrong bytes fail without a retry, a network error retries`() =
        runTest {
            val bad = Phone().apply { verdicts.write(1217L) }
            val wrong = Fetcher(body = { "something else".encodeToByteArray() })
            assertEquals(GpuDownloadOutcome.FAILED, bad.downloads.run(unmetered = true, wrong))
            assertEquals(GpuDownloadPhase.FAILED, bad.status.value!!.phase)
            assertEquals("gender-gpu.tflite: sha256 mismatch", bad.status.value!!.reason)
            assertFalse(bad.file.exists())
            assertEquals(0, bad.landed.value)

            val gone = Phone().apply { verdicts.write(1217L) }
            assertEquals(
                GpuDownloadOutcome.FAILED,
                gone.downloads.run(unmetered = true, Fetcher(error = VerifiedDownload.NotFound("HTTP 404"))),
            )

            val flaky = Phone().apply { verdicts.write(1217L) }
            assertEquals(GpuDownloadOutcome.RETRY, flaky.downloads.run(unmetered = true, Fetcher(error = IOException("timeout"))))
            assertEquals(GpuDownloadStatus(GpuDownloadPhase.FAILED, size = gpuBytes.size.toLong(), reason = "timeout"), flaky.status.value)
        }

    @Test
    fun `a stopped job waits for wifi again and keeps its part`() =
        runTest {
            val phone = Phone().apply { verdicts.write(1217L) }
            val stopped =
                object : GpuFileFetcher {
                    override suspend fun fetch(
                        url: HttpUrl,
                        target: File,
                        partial: File,
                        sha256: String,
                        size: Long,
                        onProgress: (Long) -> Unit,
                    ) {
                        partial.parentFile!!.mkdirs()
                        partial.writeBytes(gpuBytes.copyOf(10))
                        throw CancellationException("the wifi went away")
                    }
                }
            try {
                phone.downloads.run(unmetered = true, stopped)
            } catch (e: CancellationException) {
                // WorkManager runs the job again on the next unmetered network.
            }
            assertEquals(GpuDownloadPhase.WAITING_FOR_WIFI, phone.status.value!!.phase)
            assertEquals(10L, File(phone.partial, "${sha(gpuBytes)}.part").length())
            assertFalse(phone.file.exists())
        }

    @Test
    fun `a new models release deletes the old file and downloads the new one`() =
        runTest {
            val oldBytes = "gpu model of the last release".encodeToByteArray()
            val phone = Phone().apply { verdicts.write(1217L) }
            phone.file.apply { parentFile!!.mkdirs() }.writeBytes(oldBytes)
            File(phone.partial, "${sha(oldBytes)}.part").apply { parentFile!!.mkdirs() }.writeBytes(oldBytes.copyOf(4))

            assertEquals(GpuDownloadOutcome.DONE, phone.downloads.run(unmetered = true, Fetcher()))
            assertTrue(phone.file.readBytes().contentEquals(gpuBytes))
            assertEquals("only the new file is left", listOf(GPU_FILE), phone.dl.list()!!.toList())
            assertTrue(phone.partial.list()!!.isEmpty())
        }

    @Test
    fun `a running download keeps its progress when the shield starts again`() {
        val phone = Phone()
        phone.status.value = GpuDownloadStatus(GpuDownloadPhase.DOWNLOADING, bytes = 1_000L, size = gpuBytes.size.toLong())
        assertEquals(0, phone.downloads.onShieldStart(1217L))
        assertEquals(1_000L, phone.status.value!!.bytes)
    }

    private companion object {
        const val GPU_FILE = "gender-gpu.tflite"

        fun classifier(
            file: String,
            sha: String,
            size: Long?,
            face: Boolean,
        ): String =
            """
            {
              "file": "$file", "sha256": "$sha", ${size?.let { "\"size\": $it," } ?: ""} "license": "MIT", "source": "x",
              "inputSize": 224, "inputType": "float32", "layout": "NHWC",
              "resize": {"mode": "letterbox", "padColor": [114, 114, 114]},
              "normalize": {"mean": [0.48, 0.46, 0.41], "std": [0.27, 0.26, 0.28]},
              "output": {"format": "embedding", "dim": 3},
              "head": {"weights": [1, -1, 0], "bias": 0.5}
              ${if (face) """, "crop": {"expand": 0.25}, "fusion": {"minFaceScore": 0.5, "minFaceSize": 24, "faceSure": 0.9, "bodySure": 0.8}""" else ""}
            }
            """.trimIndent()

        fun gpuSection(
            sha: String,
            size: Long?,
        ): String =
            """{"genderClassifier": ${classifier(
                GPU_FILE,
                sha,
                size,
                face = false,
            )}, "faceGender": ${classifier(GPU_FILE, sha, size, face = true)}}"""

        fun modelsJson(gpu: String?): String {
            val detector =
                """
                {
                  "file": "detector.tflite", "sha256": "${"1".repeat(64)}", "license": "AGPL-3.0", "source": "x",
                  "inputSize": 384, "inputType": "float32", "layout": "NHWC",
                  "normalize": {"mean": [0, 0, 0], "std": [1, 1, 1]},
                  "output": {"format": "yolo", "shape": [1, 84, 3024], "personClass": 0, "boxFormat": "cxcywh", "coordinates": "normalized"},
                  "scoreThreshold": 0.25, "iouThreshold": 0.7
                }
                """.trimIndent()
            val faceDetector =
                """
                {
                  "file": "face_detector.tflite", "sha256": "${"3".repeat(64)}", "license": "Apache-2.0", "source": "x",
                  "inputSize": 16, "inputType": "float32", "layout": "NHWC",
                  "normalize": {"mean": [0.5, 0.5, 0.5], "std": [0.5, 0.5, 0.5]},
                  "region": {"mode": "topSquare"},
                  "output": {"format": "blazeface", "boxesShape": [1, 16, 16], "scoresShape": [1, 16, 1], "anchors": [{"stride": 4, "perCell": 1}]},
                  "scoreThreshold": 0.5, "iouThreshold": 0.3
                }
                """.trimIndent()
            val body = classifier("gender.tflite", "2".repeat(64), 40_200_000L, face = false)
            val face = classifier("gender.tflite", "2".repeat(64), 40_200_000L, face = true)
            return buildString {
                append(
                    """{"version": 1, "detector": $detector, "genderClassifier": $body, "faceDetector": $faceDetector, "faceGender": $face""",
                )
                gpu?.let { append(""", "gpu": $it""") }
                append("}")
            }
        }
    }
}

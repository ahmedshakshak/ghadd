package com.ghadd.core.detection

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.MessageDigest

class ModelStoreTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val detectorBytes = "detector weights".encodeToByteArray()
    private val classifierBytes = "classifier weights".encodeToByteArray()

    private fun sha(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun manifest(
        detectorSha: String = sha(detectorBytes),
        classifierSha: String = sha(classifierBytes),
    ) = modelsJson(detector = detectorJson(sha = detectorSha), classifier = embeddingClassifierJson(sha = classifierSha))

    private class MapSource(
        val files: MutableMap<String, ByteArray>,
    ) : ModelSource {
        var opened = 0

        override fun open(name: String) = files[name]?.also { opened++ }?.inputStream()
    }

    private fun bundled(manifest: String? = manifest()) =
        MapSource(
            buildMap {
                manifest?.let { put("models.json", it.encodeToByteArray()) }
                put("yolo11n.tflite", detectorBytes)
                put("gender.tflite", classifierBytes)
            }.toMutableMap(),
        )

    private fun writeDownloaded(
        dir: File,
        manifest: String = manifest(),
    ) {
        dir.mkdirs()
        File(dir, "models.json").writeText(manifest)
        File(dir, "yolo11n.tflite").writeBytes(detectorBytes)
        File(dir, "gender.tflite").writeBytes(classifierBytes)
    }

    @Test
    fun `nothing anywhere reports models missing`() {
        val store = ModelStore(tmp.newFolder("dl"), MapSource(mutableMapOf()), tmp.newFolder("cache"))
        val result = store.load()
        assertTrue(result is ModelAvailability.Missing)
        assertTrue((result as ModelAvailability.Missing).reason.contains("no models.json"))
    }

    @Test
    fun `downloaded models win over bundled ones`() {
        val dl = tmp.newFolder("dl")
        writeDownloaded(dl)
        val source = bundled()
        val result = ModelStore(dl, source, tmp.newFolder("cache")).load() as ModelAvailability.Ready
        assertEquals(ModelAvailability.Origin.DOWNLOADED, result.origin)
        assertEquals(File(dl, "yolo11n.tflite"), result.detectorFile)
        assertEquals(File(dl, "gender.tflite"), result.classifierFile)
        assertEquals(0, source.opened)
    }

    @Test
    fun `a corrupt download falls back to bundled models`() {
        val dl = tmp.newFolder("dl")
        writeDownloaded(dl)
        File(dl, "gender.tflite").writeText("tampered")
        val cache = tmp.newFolder("cache")
        val result = ModelStore(dl, bundled(), cache).load() as ModelAvailability.Ready
        assertEquals(ModelAvailability.Origin.BUNDLED, result.origin)
        assertEquals(File(cache, "gender.tflite"), result.classifierFile)
        assertTrue(result.classifierFile.readBytes().contentEquals(classifierBytes))
    }

    @Test
    fun `bundled models are copied once, then reused`() {
        val cache = tmp.newFolder("cache")
        val source = bundled()
        val store = ModelStore(tmp.newFolder("dl"), source, cache)
        assertTrue(store.load() is ModelAvailability.Ready)
        val firstOpens = source.opened
        assertTrue(store.load() is ModelAvailability.Ready)
        assertEquals(firstOpens + 1, source.opened)
        assertFalse(File(cache, "yolo11n.tflite.part").exists())
    }

    @Test
    fun `stale cached files are removed`() {
        val cache = tmp.newFolder("cache")
        File(cache, "old-model.tflite").writeText("old")
        ModelStore(tmp.newFolder("dl"), bundled(), cache).load()
        assertEquals(setOf("yolo11n.tflite", "gender.tflite"), cache.list()!!.toSet())
    }

    @Test
    fun `a bundled file with the wrong hash is rejected`() {
        val cache = tmp.newFolder("cache")
        val result = ModelStore(tmp.newFolder("dl"), bundled(manifest(detectorSha = DETECTOR_SHA)), cache).load()
        assertTrue((result as ModelAvailability.Missing).reason.contains("sha256 mismatch"))
        assertFalse(File(cache, "yolo11n.tflite").exists())
    }

    @Test
    fun `an invalid manifest is reported, not thrown`() {
        val result = ModelStore(tmp.newFolder("dl"), bundled("{\"version\": 1}"), tmp.newFolder("cache")).load()
        assertTrue((result as ModelAvailability.Missing).reason.contains("malformed"))
    }

    @Test
    fun `a missing bundled model file is reported`() {
        val source = bundled()
        source.files.remove("gender.tflite")
        val result = ModelStore(tmp.newFolder("dl"), source, tmp.newFolder("cache")).load()
        assertTrue((result as ModelAvailability.Missing).reason.contains("gender.tflite is absent"))
    }

    private val faceDetectorBytes = "face detector weights".encodeToByteArray()
    private val faceGenderBytes = "face gender weights".encodeToByteArray()

    private fun faceManifest(faceGenderSha: String = sha(faceGenderBytes)) =
        modelsJson(
            detector = detectorJson(sha = sha(detectorBytes)),
            classifier = embeddingClassifierJson(sha = sha(classifierBytes)),
            faceDetector = faceDetectorJson(sha = sha(faceDetectorBytes)),
            faceGender = faceGenderJson(sha = faceGenderSha),
        )

    private fun bundledWithFaces(manifest: String = faceManifest()) =
        bundled(manifest).apply {
            files["face_detector.tflite"] = faceDetectorBytes
            files["face_gender.tflite"] = faceGenderBytes
        }

    @Test
    fun `face models load with the rest`() {
        val dl = tmp.newFolder("dl")
        writeDownloaded(dl, faceManifest())
        File(dl, "face_detector.tflite").writeBytes(faceDetectorBytes)
        File(dl, "face_gender.tflite").writeBytes(faceGenderBytes)
        val result = ModelStore(dl, bundled(), tmp.newFolder("cache")).load() as ModelAvailability.Ready
        assertTrue(result.spec.hasFacePath)
        assertEquals(File(dl, "face_detector.tflite"), result.faceDetectorFile)
        assertEquals(File(dl, "face_gender.tflite"), result.faceGenderFile)
    }

    @Test
    fun `a bad face model turns only the face path off`() {
        val dl = tmp.newFolder("dl")
        writeDownloaded(dl, faceManifest())
        File(dl, "face_detector.tflite").writeBytes(faceDetectorBytes)
        File(dl, "face_gender.tflite").writeText("tampered")
        val result = ModelStore(dl, bundled(), tmp.newFolder("cache")).load() as ModelAvailability.Ready
        assertEquals(ModelAvailability.Origin.DOWNLOADED, result.origin)
        assertFalse(result.spec.hasFacePath)
        assertEquals(null, result.faceDetectorFile)
        assertTrue(result.spec.faceProblem!!.contains("face_gender.tflite: sha256 mismatch"))
    }

    @Test
    fun `bundled face models are cached next to the others`() {
        val cache = tmp.newFolder("cache")
        val result = ModelStore(tmp.newFolder("dl"), bundledWithFaces(), cache).load() as ModelAvailability.Ready
        assertTrue(result.spec.hasFacePath)
        assertEquals(setOf("yolo11n.tflite", "gender.tflite", "face_detector.tflite", "face_gender.tflite"), cache.list()!!.toSet())
    }

    @Test
    fun `a missing bundled face model is dropped and not cached`() {
        val cache = tmp.newFolder("cache")
        File(cache, "face_detector.tflite").writeText("left from an older version")
        val source = bundledWithFaces()
        source.files.remove("face_gender.tflite")
        val result = ModelStore(tmp.newFolder("dl"), source, cache).load() as ModelAvailability.Ready
        assertFalse(result.spec.hasFacePath)
        assertTrue(result.spec.faceProblem!!.contains("face_gender.tflite is absent"))
        assertEquals(setOf("yolo11n.tflite", "gender.tflite"), cache.list()!!.toSet())
    }

    @Test
    fun `a face head on the body encoder needs only the face detector file`() {
        val manifest =
            modelsJson(
                detector = detectorJson(sha = sha(detectorBytes)),
                classifier = headClassifierJson(sha = sha(classifierBytes)),
                faceDetector = faceDetectorJson(sha = sha(faceDetectorBytes)),
                faceGender = headClassifierJson(sha = sha(classifierBytes), weights = "[-1, 1, 0]", face = true),
            )
        val source = bundled(manifest).apply { files["face_detector.tflite"] = faceDetectorBytes }
        val cache = tmp.newFolder("cache")
        val result = ModelStore(tmp.newFolder("dl"), source, cache).load() as ModelAvailability.Ready
        assertTrue(result.spec.faceSharesEncoder)
        assertEquals(result.classifierFile, result.faceGenderFile)
        assertEquals(setOf("yolo11n.tflite", "gender.tflite", "face_detector.tflite"), cache.list()!!.toSet())
    }

    // Decision 0057: the gender model for the graphics chip.

    private val gpuBytes = "float16 encoder for the graphics chip".encodeToByteArray()

    private fun gpuManifest(gpuSha: String = sha(gpuBytes)) =
        modelsJson(
            detector = detectorJson(sha = sha(detectorBytes)),
            classifier = headClassifierJson(sha = sha(classifierBytes)),
            gpu = gpuJson(sha = gpuSha),
        )

    private fun GpuModelAvailability.reason() = (this as GpuModelAvailability.Missing).reason

    @Test
    fun `loading the models never reads the gpu file`() {
        val source = bundled(gpuManifest()).apply { files[GPU_FILE] = gpuBytes }
        val cache = tmp.newFolder("cache")
        val result = ModelStore(tmp.newFolder("dl"), source, cache).load() as ModelAvailability.Ready
        assertEquals(GPU_FILE, result.spec.gpu!!.file)
        // A fast phone pays nothing: no copy, no hash.
        assertEquals(setOf("yolo11n.tflite", "gender.tflite"), cache.list()!!.toSet())
    }

    @Test
    fun `a downloaded gpu file is found and checked`() {
        val dl = tmp.newFolder("dl")
        writeDownloaded(dl, gpuManifest())
        File(dl, GPU_FILE).writeBytes(gpuBytes)
        val source = bundled()
        val store = ModelStore(dl, source, tmp.newFolder("cache"))
        val ready = store.load() as ModelAvailability.Ready
        val found = store.findGpuModel(ready.spec) as GpuModelAvailability.Ready
        assertEquals(File(dl, GPU_FILE), found.file)
        assertEquals(sha(gpuBytes), found.gpu.sha256)
        assertEquals(0, source.opened)
    }

    @Test
    fun `a bundled gpu file is copied once and survives the next load`() {
        val source = bundled(gpuManifest()).apply { files[GPU_FILE] = gpuBytes }
        val cache = tmp.newFolder("cache")
        val store = ModelStore(tmp.newFolder("dl"), source, cache)
        val ready = store.load() as ModelAvailability.Ready
        val found = store.findGpuModel(ready.spec) as GpuModelAvailability.Ready
        assertEquals(File(cache, GPU_FILE), found.file)
        assertTrue(found.file.readBytes().contentEquals(gpuBytes))
        // The next start keeps the copy and does not copy again.
        val opened = source.opened
        val again = store.load() as ModelAvailability.Ready
        assertTrue(File(cache, GPU_FILE).isFile)
        assertTrue(store.findGpuModel(again.spec) is GpuModelAvailability.Ready)
        assertEquals("only models.json is read again", opened + 1, source.opened)
    }

    @Test
    fun `a downloaded gpu file serves bundled models, and the other way round`() {
        // Bundled models.json and default models; the gpu file came later, into the downloaded folder.
        val dl = tmp.newFolder("dl")
        File(dl, GPU_FILE).writeBytes(gpuBytes)
        val store = ModelStore(dl, bundled(gpuManifest()), tmp.newFolder("cache"))
        val ready = store.load() as ModelAvailability.Ready
        assertEquals(ModelAvailability.Origin.BUNDLED, ready.origin)
        assertEquals(File(dl, GPU_FILE), (store.findGpuModel(ready.spec) as GpuModelAvailability.Ready).file)

        // Downloaded models; the gpu file is only in the app.
        val dl2 = tmp.newFolder("dl2")
        writeDownloaded(dl2, gpuManifest())
        val cache2 = tmp.newFolder("cache2")
        val store2 = ModelStore(dl2, bundled(gpuManifest()).apply { files[GPU_FILE] = gpuBytes }, cache2)
        val ready2 = store2.load() as ModelAvailability.Ready
        assertEquals(ModelAvailability.Origin.DOWNLOADED, ready2.origin)
        assertEquals(File(cache2, GPU_FILE), (store2.findGpuModel(ready2.spec) as GpuModelAvailability.Ready).file)
    }

    @Test
    fun `an absent gpu file never makes the models missing`() {
        val cache = tmp.newFolder("cache")
        val store = ModelStore(tmp.newFolder("dl"), bundled(gpuManifest()), cache)
        val ready = store.load() as ModelAvailability.Ready
        assertEquals(ModelAvailability.Origin.BUNDLED, ready.origin)
        val reason = store.findGpuModel(ready.spec).reason()
        assertTrue(reason, reason.contains("downloaded: $GPU_FILE is absent") && reason.contains("bundled: $GPU_FILE is absent"))
        assertFalse(File(cache, GPU_FILE).exists())
    }

    @Test
    fun `a gpu file with the wrong hash is rejected in both places`() {
        val dl = tmp.newFolder("dl")
        File(dl, GPU_FILE).writeText("tampered download")
        val source = bundled(gpuManifest()).apply { files[GPU_FILE] = "tampered asset".encodeToByteArray() }
        val cache = tmp.newFolder("cache")
        val store = ModelStore(dl, source, cache)
        val ready = store.load() as ModelAvailability.Ready
        val reason = store.findGpuModel(ready.spec).reason()
        assertTrue(
            reason,
            reason.contains("downloaded: $GPU_FILE: sha256 mismatch") && reason.contains("bundled: $GPU_FILE: sha256 mismatch"),
        )
        assertFalse(File(cache, GPU_FILE).exists())
        assertFalse(File(cache, "$GPU_FILE.part").exists())
        // The default models are untouched.
        assertTrue(store.load() is ModelAvailability.Ready)
    }

    @Test
    fun `an old cached gpu copy with another hash is replaced or removed`() {
        val cache = tmp.newFolder("cache")
        File(cache, GPU_FILE).writeText("gpu model of an older release")
        val source = bundled(gpuManifest()).apply { files[GPU_FILE] = gpuBytes }
        val store = ModelStore(tmp.newFolder("dl"), source, cache)
        val ready = store.load() as ModelAvailability.Ready
        assertTrue((store.findGpuModel(ready.spec) as GpuModelAvailability.Ready).file.readBytes().contentEquals(gpuBytes))
        // The new release no longer ships the file: the old copy goes.
        File(cache, GPU_FILE).writeText("gpu model of an older release")
        source.files.remove(GPU_FILE)
        assertTrue(store.findGpuModel(ready.spec) is GpuModelAvailability.Missing)
        assertFalse(File(cache, GPU_FILE).exists())
    }

    @Test
    fun `no gpu section and a bad one both say why`() {
        val store = ModelStore(tmp.newFolder("dl"), bundled(), tmp.newFolder("cache"))
        val plain = store.load() as ModelAvailability.Ready
        assertEquals("models.json has no gpu section", store.findGpuModel(plain.spec).reason())
        val bad = ModelSpec.parse(gpuManifest(gpuSha = "abc"))
        assertTrue(store.findGpuModel(bad).reason().contains("sha256"))
    }

    @Test
    fun `a models release without gpu removes the cached gpu copy`() {
        val cache = tmp.newFolder("cache")
        File(cache, GPU_FILE).writeBytes(gpuBytes)
        ModelStore(tmp.newFolder("dl"), bundled(), cache).load()
        assertEquals(setOf("yolo11n.tflite", "gender.tflite"), cache.list()!!.toSet())
    }
}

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
}

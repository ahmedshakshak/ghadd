package com.ghadd.feature.shield.report

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipFile

/** Decision 0046: the rolling buffer and the saved reports. */
class DebugReportStoreTest {
    @get:Rule
    val temp = TemporaryFolder()

    private var now = 1_800_000_000_000L
    private val root: File by lazy { File(temp.root, "files/debug") }
    private val share: File by lazy { File(temp.root, "cache/reports") }

    private fun store(maxBytes: Long = DebugReportStore.MAX_BUFFER_BYTES) =
        DebugReportStore(root, share, clock = { now }, maxBufferBytes = maxBytes).apply { setEnabled(true) }

    private fun capture(
        app: String = "com.android.chrome",
        bytes: Int = 1_000,
        text: String? = "Marie Curie",
    ) = CaptureFiles(now, app, """{"app":"$app","t":$now}""", ByteArray(bytes) { 1 }, ByteArray(bytes) { 2 }, text)

    @Test
    fun `the buffer keeps about the last minute`() {
        val store = store()
        repeat(80) {
            store.add(capture())
            now += 1_000
        }
        now -= 1_000
        // Captures at 19 s to 79 s are within 60 s of the newest.
        assertEquals(61, store.bufferedCaptures())
        assertEquals(61, File(root, "buffer").listFiles()!!.size)
    }

    @Test
    fun `recent captures are those a report made now would hold`() {
        val store = store()
        assertFalse(store.hasRecentCaptures())
        store.add(capture())
        now += 60_000
        assertTrue(store.hasRecentCaptures())
        now += 1
        assertFalse(store.hasRecentCaptures())
        assertEquals(0, store.freeze(null)!!.captures)
        store.add(capture())
        store.setEnabled(false)
        assertFalse(store.hasRecentCaptures())
    }

    @Test
    fun `the buffer stays under its size cap, oldest first`() {
        val store = store(maxBytes = 25_000)
        repeat(30) {
            store.add(capture(bytes = 4_000))
            now += 100
        }
        assertTrue(store.bufferedBytes() <= 25_000)
        assertEquals(3, store.bufferedCaptures())
        val kept = File(root, "buffer").listFiles()!!.map { it.name }.sorted()
        assertTrue("the newest stay", kept.last().startsWith((now - 100).toString()))
    }

    @Test
    fun `nothing is kept while off`() {
        val store = DebugReportStore(root, share, clock = { now })
        store.add(capture())
        assertNull(store.freeze("note"))
        assertFalse(root.exists())
    }

    @Test
    fun `switching off wipes the buffer, the reports and the shared zips`() {
        val store = store()
        store.add(capture())
        val report = store.freeze("missed a woman")!!
        assertNotNull(store.zip(report.id))
        assertTrue(share.listFiles()!!.isNotEmpty())

        store.setEnabled(false)
        assertFalse(root.exists())
        assertFalse(share.exists())
        assertTrue(store.reports.value.isEmpty())
        store.add(capture())
        assertFalse("nothing is written while off", root.exists())
    }

    @Test
    fun `a report freezes the buffer with its note, and the buffer goes on`() {
        val store = store()
        repeat(3) {
            store.add(capture())
            now += 300
        }
        val report = store.freeze("  Obama stayed covered  ", meta = mapOf("appVersion" to "1.0.0"))!!
        assertEquals("Obama stayed covered", report.note)
        assertEquals(3, report.captures)
        assertEquals("com.android.chrome", report.packageName)
        assertEquals(listOf(report), store.reports.value)
        val dir = File(root, "reports/${report.id}")
        assertEquals(3, File(dir, "captures").listFiles()!!.size)
        assertEquals(3, File(dir, "log.jsonl").readLines().size)
        val info = Json.parseToJsonElement(File(dir, "report.json").readText()).jsonObject
        assertEquals("1.0.0", info["appVersion"]!!.jsonPrimitive.content)
        store.add(capture())
        assertEquals(4, store.bufferedCaptures())

        store.setNote(report.id, "new note")
        assertEquals(
            "new note",
            store.reports.value
                .single()
                .note,
        )
    }

    @Test
    fun `reports are deleted after 24 hours`() {
        val store = store()
        store.add(capture())
        val old = store.freeze(null)!!
        now += DebugReportStore.KEEP_REPORTS_MILLIS - 1
        val young = store.freeze(null)!!
        assertEquals(2, store.reports.value.size)
        now += 2
        store.prune()
        assertEquals(listOf(young.id), store.reports.value.map { it.id })
        assertFalse(File(root, "reports/${old.id}").exists())
    }

    @Test
    fun `at most 20 reports are kept, the newest`() {
        val store = store()
        store.add(capture())
        val ids =
            (1..22).map {
                now += 1_000
                store.freeze("report $it")!!.id
            }
        assertEquals(DebugReportStore.MAX_REPORTS, store.reports.value.size)
        assertEquals(ids.takeLast(20).reversed(), store.reports.value.map { it.id })
        assertEquals(20, File(root, "reports").listFiles()!!.size)
    }

    @Test
    fun `the zip holds the report, the note, the log and each capture`() {
        val store = store()
        store.add(capture())
        now += 500
        store.add(capture(text = null))
        val report = store.freeze("note")!!
        val zip = store.zip(report.id)!!
        assertEquals("ghadd-report-${report.id}.zip", zip.name)
        assertEquals(share, zip.parentFile)
        val names = ZipFile(zip).use { z -> z.entries().toList().map { it.name } }
        val top = "ghadd-report-${report.id}"
        val first = "%013d-000".format(now - 500)
        val second = "%013d-001".format(now)
        assertEquals(
            listOf(
                "$top/captures/$first/app.txt",
                "$top/captures/$first/boxes.jpg",
                "$top/captures/$first/frame.jpg",
                "$top/captures/$first/log.json",
                "$top/captures/$first/screen.txt",
                "$top/captures/$second/app.txt",
                "$top/captures/$second/boxes.jpg",
                "$top/captures/$second/frame.jpg",
                "$top/captures/$second/log.json",
                "$top/log.jsonl",
                "$top/note.txt",
                "$top/report.json",
            ),
            names,
        )
        ZipFile(zip).use { z -> assertEquals("note", z.getInputStream(z.getEntry("$top/note.txt")).reader().readText()) }
    }

    @Test
    fun `ids that leave the reports folder are refused`() {
        val store = store()
        File(root, "secret").apply { mkdirs() }
        assertNull(store.zip("../secret"))
        store.delete("..")
        assertTrue(File(root, "secret").exists())
    }

    @Test
    fun `a new store reads the buffer and reports it finds on disk`() {
        val first = store()
        first.add(capture())
        first.freeze("kept")
        val second = DebugReportStore(root, share, clock = { now })
        second.setEnabled(true)
        assertEquals(1, second.bufferedCaptures())
        assertEquals(
            "kept",
            second.reports.value
                .single()
                .note,
        )
    }
}

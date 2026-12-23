package com.ghadd.feature.shield.report

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.io.File
import java.io.FileOutputStream
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** One saved report (decision 0046). [packageName] is the app in front at the last capture. */
data class DebugReport(
    val id: String,
    val createdMillis: Long,
    val packageName: String?,
    val note: String,
    val captures: Int,
    val bytes: Long,
)

/** One capture for the buffer: the detection log line, the two pictures, and the screen text if it was read. */
class CaptureFiles(
    val timeMillis: Long,
    val packageName: String?,
    /** One JSON object on one line. */
    val log: String,
    /** The frame as the model saw it, scaled down. */
    val frameJpeg: ByteArray?,
    /** The same frame with boxes and labels drawn. */
    val boxesJpeg: ByteArray?,
    val screenText: String?,
)

/**
 * The rolling buffer and the saved reports of "Help improve detection" (decision 0046), in the app's
 * private storage.
 *
 * - While [enabled], each capture adds a folder under `buffer/`. Folders older than [windowMillis]
 *   go, and the oldest go while the buffer is over [maxBufferBytes].
 * - [freeze] copies the buffer into `reports/<id>/` with a note. At most [maxReports] reports are
 *   kept; each is deleted [keepReportsMillis] after it was made.
 * - [setEnabled] false deletes the buffer, every report and every shared zip.
 *
 * Thread-safe. File work happens on the caller's thread: call it off the main thread.
 */
class DebugReportStore(
    private val root: File,
    /** Zips for the share sheet. A FileProvider serves this folder. */
    private val shareDir: File,
    private val clock: () -> Long = System::currentTimeMillis,
    private val windowMillis: Long = WINDOW_MILLIS,
    private val maxBufferBytes: Long = MAX_BUFFER_BYTES,
    private val maxReports: Int = MAX_REPORTS,
    private val keepReportsMillis: Long = KEEP_REPORTS_MILLIS,
) {
    private class Entry(
        val name: String,
        val timeMillis: Long,
        val bytes: Long,
        val packageName: String?,
    )

    private val bufferDir = File(root, BUFFER)
    private val reportsDir = File(root, REPORTS)
    private val lock = Any()
    private var entries: ArrayDeque<Entry>? = null
    private var bufferBytes = 0L
    private var sequence = 0
    private val prunes = Throttle(PRUNE_EVERY_MILLIS)

    /** When the buffer last went on, on [clock]. */
    private var enabledAt = 0L

    private val mutableEnabled = MutableStateFlow(false)
    private val mutableReports = MutableStateFlow<List<DebugReport>>(emptyList())

    /** True while the user keeps the last minute for reports. */
    val enabled: StateFlow<Boolean> = mutableEnabled.asStateFlow()

    /** Saved reports, newest first. */
    val reports: StateFlow<List<DebugReport>> = mutableReports.asStateFlow()

    /** Turns the buffer on or off. Off wipes the buffer, every report and every shared zip. */
    fun setEnabled(on: Boolean) {
        synchronized(lock) {
            if (on && !mutableEnabled.value) enabledAt = clock()
            mutableEnabled.value = on
            if (on) prune(force = true) else wipe()
        }
    }

    /** Adds one capture to the buffer. Does nothing while off. */
    fun add(capture: CaptureFiles) {
        synchronized(lock) {
            if (!mutableEnabled.value) return
            val index = index()
            val name = String.format(Locale.ROOT, "%013d-%03d", capture.timeMillis, sequence++ % 1000)
            val dir = File(bufferDir, name)
            if (!dir.mkdirs()) return
            write(File(dir, LOG), capture.log.toByteArray())
            capture.frameJpeg?.let { write(File(dir, FRAME), it) }
            capture.boxesJpeg?.let { write(File(dir, BOXES), it) }
            capture.screenText?.let { write(File(dir, SCREEN_TEXT), it.toByteArray()) }
            if (capture.packageName != null) write(File(dir, APP), capture.packageName.toByteArray())
            val bytes = sizeOf(dir)
            index.addLast(Entry(name, capture.timeMillis, bytes, capture.packageName))
            bufferBytes += bytes
            trim(index)
            prune(force = false)
        }
    }

    /**
     * Freezes the buffer into a new report with [note] (may be blank). [meta] adds fields to
     * `report.json`, such as the app version. [shield] is the shield's state ([ShieldReportState]).
     * Null while off.
     */
    fun freeze(
        note: String?,
        meta: Map<String, String> = emptyMap(),
        shield: JsonObject? = null,
    ): DebugReport? {
        synchronized(lock) {
            if (!mutableEnabled.value) return null
            val index = index()
            trim(index)
            val now = clock()
            val id = newId(now)
            val dir = File(reportsDir, id)
            val captures = File(dir, CAPTURES)
            if (!captures.mkdirs()) return null
            val lines = StringBuilder()
            for (entry in index) {
                val from = File(bufferDir, entry.name)
                from.copyRecursively(File(captures, entry.name), overwrite = true)
                File(from, LOG).takeIf { it.isFile }?.let { lines.append(it.readText().trim()).append('\n') }
            }
            write(File(dir, LOG_LINES), lines.toString().toByteArray())
            val app = index.lastOrNull { it.packageName != null }?.packageName
            val info =
                buildJsonObject {
                    put("id", id)
                    put("createdMillis", now)
                    put("created", Instant.ofEpochMilli(now).toString())
                    put("app", app)
                    put("captures", index.size)
                    put("windowSeconds", windowMillis / 1_000)
                    // An empty buffer right after the switch went on is no sign of a fault.
                    put("recordingSeconds", (now - enabledAt).coerceAtLeast(0) / 1_000)
                    for ((key, value) in meta) put(key, value)
                    if (shield != null) put("shield", shield)
                }
            write(File(dir, INFO), info.toString().toByteArray())
            write(File(dir, NOTE), note.orEmpty().trim().toByteArray())
            prune(force = true)
            return mutableReports.value.firstOrNull { it.id == id }
        }
    }

    /** Replaces the note of report [id]. */
    fun setNote(
        id: String,
        note: String,
    ) {
        synchronized(lock) {
            val dir = reportDir(id) ?: return
            write(File(dir, NOTE), note.trim().toByteArray())
            File(shareDir, zipName(id)).delete()
            refresh()
        }
    }

    fun delete(id: String) {
        synchronized(lock) {
            reportDir(id)?.deleteRecursively()
            File(shareDir, zipName(id)).delete()
            refresh()
        }
    }

    /**
     * Zips report [id] for the share sheet: `report.json`, `note.txt`, `log.jsonl` and one folder per
     * capture with `frame.jpg`, `boxes.jpg`, `screen.txt` and `log.json`. Null if the report is gone.
     */
    fun zip(id: String): File? {
        synchronized(lock) {
            val dir = reportDir(id) ?: return null
            shareDir.mkdirs()
            val out = File(shareDir, zipName(id))
            val top = "ghadd-report-$id"
            ZipOutputStream(FileOutputStream(out)).use { zip ->
                dir
                    .walkTopDown()
                    .filter { it.isFile }
                    .sortedBy { it.relativeTo(dir).invariantSeparatorsPath }
                    .forEach { file ->
                        zip.putNextEntry(ZipEntry("$top/${file.relativeTo(dir).invariantSeparatorsPath}"))
                        file.inputStream().use { it.copyTo(zip) }
                        zip.closeEntry()
                    }
            }
            return out
        }
    }

    /** Deletes reports older than [keepReportsMillis] and all but the newest [maxReports]. */
    fun prune() {
        synchronized(lock) { prune(force = true) }
    }

    /** Deletes the buffer, every report and every shared zip. */
    fun wipe() {
        synchronized(lock) {
            bufferDir.deleteRecursively()
            reportsDir.deleteRecursively()
            shareDir.deleteRecursively()
            root.deleteRecursively()
            entries = ArrayDeque()
            bufferBytes = 0L
            mutableReports.value = emptyList()
        }
    }

    /** Captures in the buffer now, oldest first. For tests and the logs. */
    fun bufferedCaptures(): Int = synchronized(lock) { index().size }

    /** True while a report made now would hold at least one capture. */
    fun hasRecentCaptures(): Boolean =
        synchronized(lock) {
            val oldest = clock() - windowMillis
            mutableEnabled.value && index().any { it.timeMillis >= oldest }
        }

    fun bufferedBytes(): Long = synchronized(lock) { bufferBytes }

    private fun index(): ArrayDeque<Entry> {
        entries?.let { return it }
        val loaded = ArrayDeque<Entry>()
        bufferBytes = 0L
        bufferDir
            .listFiles { f -> f.isDirectory }
            .orEmpty()
            .sortedBy { it.name }
            .forEach { dir ->
                val time = dir.name.substringBefore('-').toLongOrNull()
                if (time == null) {
                    dir.deleteRecursively()
                } else {
                    val bytes = sizeOf(dir)
                    val app = File(dir, APP).takeIf { it.isFile }?.readText()
                    loaded.addLast(Entry(dir.name, time, bytes, app))
                    bufferBytes += bytes
                }
            }
        entries = loaded
        return loaded
    }

    private fun trim(index: ArrayDeque<Entry>) {
        val oldest = clock() - windowMillis
        while (index.isNotEmpty() && (index.first().timeMillis < oldest || bufferBytes > maxBufferBytes)) {
            val gone = index.removeFirst()
            File(bufferDir, gone.name).deleteRecursively()
            bufferBytes -= gone.bytes
        }
    }

    /** At most once a minute unless [force]: listing reports on every capture would cost too much. */
    private fun prune(force: Boolean) {
        val now = clock()
        if (!prunes.due(now) && !force) return
        val all = readReports()
        val keep = all.filter { now - it.createdMillis < keepReportsMillis }.take(maxReports)
        val kept = keep.mapTo(HashSet()) { it.id }
        for (report in all) {
            if (report.id !in kept) {
                File(reportsDir, report.id).deleteRecursively()
                File(shareDir, zipName(report.id)).delete()
            }
        }
        mutableReports.value = keep
    }

    private fun refresh() {
        mutableReports.value = readReports()
    }

    /** Reports on disk, newest first. A folder without a readable `report.json` uses its file time. */
    private fun readReports(): List<DebugReport> =
        reportsDir
            .listFiles { f -> f.isDirectory }
            .orEmpty()
            .map { dir ->
                val info = File(dir, INFO).takeIf { it.isFile }?.let { parse(it.readText()) }
                DebugReport(
                    id = dir.name,
                    createdMillis = info?.get("createdMillis")?.jsonPrimitive?.longOrNull ?: dir.lastModified(),
                    packageName = info?.get("app")?.jsonPrimitive?.contentOrNull,
                    note = File(dir, NOTE).takeIf { it.isFile }?.readText().orEmpty(),
                    captures = info?.get("captures")?.jsonPrimitive?.intOrNull ?: 0,
                    bytes = sizeOf(dir),
                )
            }.sortedWith(compareByDescending<DebugReport> { it.createdMillis }.thenByDescending { it.id })

    private fun reportDir(id: String): File? {
        // Ids are our own folder names; never follow a path out of the reports folder.
        if (id.isEmpty() || id.any { !(it.isLetterOrDigit() || it == '-') }) return null
        return File(reportsDir, id).takeIf { it.isDirectory }
    }

    private fun newId(now: Long): String {
        val base = ID_FORMAT.format(Instant.ofEpochMilli(now))
        var id = base
        var n = 2
        while (File(reportsDir, id).exists()) id = "$base-${n++}"
        return id
    }

    private fun parse(text: String): JsonObject? =
        try {
            Json.parseToJsonElement(text) as? JsonObject
        } catch (e: IllegalArgumentException) {
            null
        }

    private fun write(
        file: File,
        bytes: ByteArray,
    ) {
        file.writeBytes(bytes)
    }

    private fun sizeOf(dir: File): Long = dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    companion object {
        /** The buffer keeps about the last minute. */
        const val WINDOW_MILLIS = 60_000L

        /** And at most this many bytes, about 200 captures of two small JPEGs. */
        const val MAX_BUFFER_BYTES = 16L * 1024 * 1024

        const val MAX_REPORTS = 20
        const val KEEP_REPORTS_MILLIS = 24L * 60 * 60 * 1_000
        private const val PRUNE_EVERY_MILLIS = 60_000L

        const val BUFFER = "buffer"
        const val REPORTS = "reports"
        const val CAPTURES = "captures"
        const val LOG = "log.json"
        const val FRAME = "frame.jpg"
        const val BOXES = "boxes.jpg"
        const val SCREEN_TEXT = "screen.txt"
        const val APP = "app.txt"
        const val INFO = "report.json"
        const val NOTE = "note.txt"
        const val LOG_LINES = "log.jsonl"

        fun zipName(id: String): String = "ghadd-report-$id.zip"

        private val ID_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(ZoneOffset.UTC)
    }
}

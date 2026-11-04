package com.leekleak.batteryarcheologist.tracking

import com.leekleak.batteryarcheologist.core.continuous.ContinuousCodec
import com.leekleak.batteryarcheologist.core.continuous.ContinuousCountersSnapshot
import com.leekleak.batteryarcheologist.core.continuous.ContinuousLog
import com.leekleak.batteryarcheologist.core.continuous.ContinuousRecord
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Properties

/** On-disk identity of one continuous session. */
data class ContinuousSessionFiles(
    val name: String,
    val directory: File,
    val metadataFile: File,
    val samplesFile: File,
    val countersFile: File,
    val latestRawFile: File,
    val summaryFile: File,
)

/** Metadata used by the reports list and the tracking card. */
data class ContinuousSessionMetadata(
    val name: String,
    val startedAt: Instant,
    val endedAt: Instant?,
    val active: Boolean,
    val intervalMs: Long,
    val sampleCount: Int,
    val resetCount: Int,
    val lastSampleAt: Instant?,
    val batteryLevel: Int?,
    val lastError: String?,
    val sizeBytes: Long,
)

/**
 * Stores continuous sessions beside ordinary reports.
 *
 * Every session lives in its own directory under `reports/`, so deleting a
 * session cannot accidentally delete a snapshot and vice versa. The log is
 * append-only; metadata is replaced atomically.
 */
class ContinuousSessionStore(
    private val reportsDir: File,
) {
    init {
        reportsDir.mkdirs()
    }

    fun create(startedAt: Instant, intervalMs: Long): ContinuousSessionFiles {
        val base = FILE_STAMP.format(startedAt)
        var name = "$base$SUFFIX"
        var counter = 2
        while (File(reportsDir, name).exists()) {
            name = "$base-$counter$SUFFIX"
            counter++
        }

        val directory = File(reportsDir, name)
        if (!directory.mkdirs()) error("Could not create continuous session directory")
        val files = files(name) ?: error("Could not create continuous session files")
        files.samplesFile.writeText(ContinuousCodec.LOG_HEADER + "\n", Charsets.UTF_8)

        val metadata = ContinuousSessionMetadata(
            name = name,
            startedAt = startedAt,
            endedAt = null,
            active = true,
            intervalMs = intervalMs,
            sampleCount = 0,
            resetCount = 0,
            lastSampleAt = null,
            batteryLevel = null,
            lastError = null,
            sizeBytes = 0L,
        )
        writeMetadata(files, metadata)
        return files
    }

    fun listSessions(): List<ContinuousSessionMetadata> = reportsDir.listFiles()
        .orEmpty()
        .asSequence()
        .filter { it.isDirectory }
        .mapNotNull { metadata(it.name) }
        .sortedWith(
            compareByDescending<ContinuousSessionMetadata> { it.active }
                .thenByDescending { it.startedAt },
        )
        .toList()

    fun activeSession(): ContinuousSessionMetadata? =
        listSessions().firstOrNull { it.active }

    fun metadata(name: String): ContinuousSessionMetadata? {
        val files = files(name) ?: return null
        if (!files.metadataFile.isFile) return null
        val properties = readProperties(files.metadataFile) ?: return null
        if (properties.getProperty(KEY_KIND) != KIND_CONTINUOUS) return null
        val startedAt = properties.getProperty(KEY_STARTED_AT)
            ?.let { runCatching { Instant.parse(it) }.getOrNull() }
            ?: return null
        val endedAt = properties.getProperty(KEY_ENDED_AT)
            ?.takeIf { it.isNotBlank() }
            ?.let { runCatching { Instant.parse(it) }.getOrNull() }
        return ContinuousSessionMetadata(
            name = name,
            startedAt = startedAt,
            endedAt = endedAt,
            active = properties.getProperty(KEY_ACTIVE).toBoolean(),
            intervalMs = properties.getProperty(KEY_INTERVAL_MS)?.toLongOrNull() ?: DEFAULT_INTERVAL_MS,
            sampleCount = properties.getProperty(KEY_SAMPLE_COUNT)?.toIntOrNull() ?: 0,
            resetCount = properties.getProperty(KEY_RESET_COUNT)?.toIntOrNull() ?: 0,
            lastSampleAt = properties.getProperty(KEY_LAST_SAMPLE_AT)
                ?.takeIf { it.isNotBlank() }
                ?.let { runCatching { Instant.parse(it) }.getOrNull() },
            batteryLevel = properties.getProperty(KEY_BATTERY_LEVEL)?.toIntOrNull(),
            lastError = properties.getProperty(KEY_LAST_ERROR)?.takeIf { it.isNotBlank() },
            sizeBytes = sizeBytes(name),
        )
    }

    fun isSession(name: String): Boolean = metadata(name) != null

    fun readLog(name: String): ContinuousLog? {
        val metadata = metadata(name) ?: return null
        val files = files(name) ?: return null
        val text = if (files.samplesFile.isFile) {
            runCatching { files.samplesFile.readText(Charsets.UTF_8) }.getOrNull()
        } else {
            null
        }
        val decoded = ContinuousCodec.decodeRecords(text.orEmpty())
        // v1 logs did not store the stats start per record. Without a reset,
        // the last counter snapshot still describes the session's stats period,
        // so first-seen apps can be counted correctly.
        val fallbackStatsStart = if (decoded.records.none { it.resetDetected }) {
            readCounters(name)?.startClockMs
        } else {
            null
        }
        return ContinuousLog(
            startedAtMs = metadata.startedAt.toEpochMilli(),
            endedAtMs = metadata.endedAt?.toEpochMilli(),
            intervalMs = metadata.intervalMs,
            records = decoded.records,
            decodeWarnings = decoded.warnings,
            statsStartClockMs = fallbackStatsStart,
        )
    }

    fun appendRecord(name: String, record: ContinuousRecord) {
        val files = files(name) ?: error("Unknown continuous session $name")
        FileOutputStream(files.samplesFile, true).use { stream ->
            stream.write(ContinuousCodec.encodeRecord(record).toByteArray(Charsets.UTF_8))
            stream.flush()
        }
    }

    fun writeLatestRaw(name: String, raw: String) {
        val files = files(name) ?: return
        writeAtomically(files.latestRawFile, raw)
    }

    fun readLatestRaw(name: String): String? {
        val files = files(name) ?: return null
        if (!files.latestRawFile.isFile) return null
        return runCatching { files.latestRawFile.readText(Charsets.UTF_8) }.getOrNull()
    }

    fun writeCounters(name: String, snapshot: ContinuousCountersSnapshot) {
        val files = files(name) ?: return
        writeAtomically(files.countersFile, ContinuousCodec.encodeSnapshot(snapshot))
    }

    fun readCounters(name: String): ContinuousCountersSnapshot? {
        val files = files(name) ?: return null
        if (!files.countersFile.isFile) return null
        val text = runCatching { files.countersFile.readText(Charsets.UTF_8) }.getOrNull()
            ?: return null
        return ContinuousCodec.decodeSnapshot(text)
    }

    fun updateAfterSample(
        name: String,
        sampleCount: Int,
        resetCount: Int,
        lastSampleAt: Instant,
        batteryLevel: Int?,
        lastError: String?,
    ) {
        val current = metadata(name) ?: return
        writeMetadata(
            files(name) ?: return,
            current.copy(
                sampleCount = sampleCount,
                resetCount = resetCount,
                lastSampleAt = lastSampleAt,
                batteryLevel = batteryLevel ?: current.batteryLevel,
                lastError = lastError,
                sizeBytes = sizeBytes(name),
            ),
        )
    }

    fun markEnded(
        name: String,
        endedAt: Instant,
        sampleCount: Int,
        resetCount: Int,
        lastError: String? = null,
    ) {
        val current = metadata(name) ?: return
        writeMetadata(
            files(name) ?: return,
            current.copy(
                endedAt = endedAt,
                active = false,
                sampleCount = sampleCount,
                resetCount = resetCount,
                lastError = lastError ?: current.lastError,
                sizeBytes = sizeBytes(name),
            ),
        )
    }

    fun writeSummary(name: String, csv: String): File? {
        val files = files(name) ?: return null
        writeAtomically(files.summaryFile, csv)
        return files.summaryFile
    }

    fun summaryFile(name: String): File? {
        val files = files(name) ?: return null
        return files.summaryFile.takeIf { it.isFile }
    }

    fun delete(name: String): Boolean {
        val files = files(name) ?: return false
        return runCatching { files.directory.deleteRecursively() }.getOrDefault(false)
    }

    fun sizeBytes(name: String): Long {
        val directory = files(name)?.directory ?: return 0L
        return directory.walkTopDown()
            .filter { it.isFile }
            .sumOf { it.length() }
    }

    private fun files(name: String): ContinuousSessionFiles? {
        val directory = File(reportsDir, name)
        if (!directory.isDirectory || directory.parentFile?.canonicalFile != reportsDir.canonicalFile) {
            return null
        }
        return ContinuousSessionFiles(
            name = name,
            directory = directory,
            metadataFile = File(directory, METADATA_FILE),
            samplesFile = File(directory, SAMPLES_FILE),
            countersFile = File(directory, COUNTERS_FILE),
            latestRawFile = File(directory, LATEST_RAW_FILE),
            summaryFile = File(directory, SUMMARY_FILE),
        )
    }

    private fun writeMetadata(files: ContinuousSessionFiles, metadata: ContinuousSessionMetadata) {
        val properties = Properties().apply {
            setProperty(KEY_SCHEMA, SCHEMA_VERSION.toString())
            setProperty(KEY_KIND, KIND_CONTINUOUS)
            setProperty(KEY_STARTED_AT, metadata.startedAt.toString())
            setProperty(KEY_ENDED_AT, metadata.endedAt?.toString().orEmpty())
            setProperty(KEY_ACTIVE, metadata.active.toString())
            setProperty(KEY_INTERVAL_MS, metadata.intervalMs.toString())
            setProperty(KEY_SAMPLE_COUNT, metadata.sampleCount.toString())
            setProperty(KEY_RESET_COUNT, metadata.resetCount.toString())
            setProperty(KEY_LAST_SAMPLE_AT, metadata.lastSampleAt?.toString().orEmpty())
            setProperty(KEY_BATTERY_LEVEL, metadata.batteryLevel?.toString().orEmpty())
            setProperty(KEY_LAST_ERROR, metadata.lastError.orEmpty())
        }
        val writer = java.io.StringWriter()
        properties.store(writer, "Battery Archeologist continuous session")
        writeAtomically(files.metadataFile, writer.toString())
    }

    private fun readProperties(file: File): Properties? = runCatching {
        Properties().apply { file.inputStream().use { load(it) } }
    }.getOrNull()

    private fun writeAtomically(target: File, text: String) {
        val temp = File(target.parentFile, "${target.name}.tmp")
        temp.writeText(text, Charsets.UTF_8)
        runCatching {
            Files.move(
                temp.toPath(),
                target.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE,
            )
        }.onFailure {
            if (!temp.renameTo(target)) {
                target.writeText(text, Charsets.UTF_8)
                temp.delete()
            }
        }
    }

    private companion object {
        const val SCHEMA_VERSION = 1
        const val KIND_CONTINUOUS = "continuous"
        const val SUFFIX = "-continuous"
        const val METADATA_FILE = "session.properties"
        const val SAMPLES_FILE = "samples.tsv"
        const val COUNTERS_FILE = "last-counters.tsv"
        const val LATEST_RAW_FILE = "latest-checkin.txt"
        const val SUMMARY_FILE = "summary.csv"
        const val KEY_SCHEMA = "schema"
        const val KEY_KIND = "kind"
        const val KEY_STARTED_AT = "startedAt"
        const val KEY_ENDED_AT = "endedAt"
        const val KEY_ACTIVE = "active"
        const val KEY_INTERVAL_MS = "intervalMs"
        const val KEY_SAMPLE_COUNT = "sampleCount"
        const val KEY_RESET_COUNT = "resetCount"
        const val KEY_LAST_SAMPLE_AT = "lastSampleAt"
        const val KEY_BATTERY_LEVEL = "batteryLevel"
        const val KEY_LAST_ERROR = "lastError"
        const val DEFAULT_INTERVAL_MS = 60_000L

        val FILE_STAMP: DateTimeFormatter =
            DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(ZoneOffset.UTC)
    }
}

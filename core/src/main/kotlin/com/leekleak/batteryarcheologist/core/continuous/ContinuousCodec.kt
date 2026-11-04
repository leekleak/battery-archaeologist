package com.leekleak.batteryarcheologist.core.continuous

import java.net.URLDecoder
import java.net.URLEncoder

/** Result of reading a session log that may end in a partially written line. */
data class ContinuousDecodeResult(
    val records: List<ContinuousRecord>,
    val warnings: List<String> = emptyList(),
)

/**
 * Versioned, line-oriented codec for continuous session files.
 *
 * The format is deliberately small and tolerant:
 *
 * ```
 * #battery-archeologist continuous log v1
 * R  timestamp  battery  charging  reset  reason  error  changedCount  statsStartClock
 * A  uid  package  powerMah  cpuUser  cpuSys  foreground  wakeups
 * ```
 *
 * `A` rows hold the current cumulative counters for apps that changed in that
 * sample, not interval deltas. This makes a crash between writes harmless: the
 * next record's values still span the gap, and deltas are recomputed on load.
 *
 * The same `A` row is used by the resume snapshot file.
 */
object ContinuousCodec {
    const val LOG_HEADER = "#battery-archeologist continuous log v2"
    const val COUNTERS_HEADER = "#battery-archeologist continuous counters v1"

    private const val RECORD = "R"
    private const val APP = "A"
    private const val SNAPSHOT = "L"
    private const val NULL = "-"

    fun encodeRecord(record: ContinuousRecord): String {
        val rows = buildString {
            append(RECORD)
            append('\t').append(record.timestampMs)
            append('\t').append(record.batteryLevel?.toString() ?: NULL)
            append('\t').append(record.charging.toCode())
            append('\t').append(if (record.resetDetected) "1" else "0")
            append('\t').append(record.resetReason?.name ?: NULL)
            append('\t').append(record.error?.let(::encodeText) ?: NULL)
            append('\t').append(record.appCounters.size)
            append('\t').append(record.statsStartClockMs?.toString() ?: NULL)
            append('\n')
            for ((key, counters) in record.appCounters.toSortedMap()) {
                appendAppRow(key, counters)
            }
        }
        return rows
    }

    /**
     * Decodes every complete record. A malformed line is skipped and reported
     * as a warning; a truncated final app row does not invalidate the rest of
     * the session.
     */
    fun decodeRecords(text: String): ContinuousDecodeResult {
        val records = ArrayList<ContinuousRecord>()
        val warnings = ArrayList<String>()
        var pending: RecordBuilder? = null

        fun flush() {
            pending?.let { builder ->
                records.add(
                    ContinuousRecord(
                        timestampMs = builder.timestampMs,
                        batteryLevel = builder.batteryLevel,
                        charging = builder.charging,
                        resetDetected = builder.resetDetected,
                        resetReason = builder.resetReason,
                        error = builder.error,
                        appCounters = builder.counters,
                        statsStartClockMs = builder.statsStartClockMs,
                    ),
                )
            }
            pending = null
        }

        text.lineSequence().forEachIndexed { index, line ->
            if (line.isBlank() || line.startsWith("#")) return@forEachIndexed
            val fields = line.split('\t')
            when (fields.firstOrNull()) {
                RECORD -> {
                    flush()
                    val parsed = parseRecord(fields)
                    if (parsed == null) {
                        warnings.add("line ${index + 1}: malformed record header")
                    } else {
                        pending = parsed
                    }
                }

                APP -> {
                    val builder = pending
                    if (builder == null) {
                        warnings.add("line ${index + 1}: app row outside a record")
                        return@forEachIndexed
                    }
                    val parsed = parseApp(fields)
                    if (parsed == null) {
                        warnings.add("line ${index + 1}: malformed app row")
                    } else {
                        builder.counters[parsed.first] = parsed.second
                    }
                }

                else -> warnings.add("line ${index + 1}: unknown row")
            }
        }
        flush()
        return ContinuousDecodeResult(records = records, warnings = warnings)
    }

    fun encodeSnapshot(snapshot: ContinuousCountersSnapshot): String = buildString {
        append(COUNTERS_HEADER)
        append('\n')
        append(SNAPSHOT)
        append('\t').append(snapshot.timestampMs)
        append('\t').append(snapshot.startClockMs?.toString() ?: NULL)
        append('\t').append(snapshot.counters.size)
        append('\n')
        for ((key, counters) in snapshot.counters.toSortedMap()) {
            appendAppRow(key, counters)
        }
    }

    /** Returns null when the file has no usable snapshot header. */
    fun decodeSnapshot(text: String): ContinuousCountersSnapshot? {
        var timestampMs: Long? = null
        var startClockMs: Long? = null
        val counters = LinkedHashMap<ContinuousAppKey, ContinuousCounters>()

        for (line in text.lineSequence()) {
            if (line.isBlank() || line.startsWith("#")) continue
            val fields = line.split('\t')
            when (fields.firstOrNull()) {
                SNAPSHOT -> {
                    timestampMs = fields.getOrNull(1)?.toLongOrNull()
                    startClockMs = fields.getOrNull(2)?.takeUnless { it == NULL }?.toLongOrNull()
                }

                APP -> {
                    val parsed = parseApp(fields) ?: continue
                    counters[parsed.first] = parsed.second
                }
            }
        }

        val timestamp = timestampMs ?: return null
        return ContinuousCountersSnapshot(
            timestampMs = timestamp,
            startClockMs = startClockMs,
            counters = counters,
        )
    }

    private fun StringBuilder.appendAppRow(
        key: ContinuousAppKey,
        counters: ContinuousCounters,
    ) {
        append(APP)
        append('\t').append(key.uid)
        append('\t').append(encodeText(key.packageName))
        append('\t').append(counters.powerMah?.toString() ?: NULL)
        append('\t').append(counters.cpuUserMs?.toString() ?: NULL)
        append('\t').append(counters.cpuSystemMs?.toString() ?: NULL)
        append('\t').append(counters.foregroundMs?.toString() ?: NULL)
        append('\t').append(counters.wakeups?.toString() ?: NULL)
        append('\n')
    }

    private fun parseRecord(fields: List<String>): RecordBuilder? {
        // v1 records have eight fields; v2 appends the stats start clock.
        if (fields.size !in 8..9) return null
        val timestamp = fields[1].toLongOrNull() ?: return null
        val battery = fields[2].takeUnless { it == NULL }?.toIntOrNull()
        val charging = when (fields[3]) {
            "1" -> true
            "0" -> false
            NULL -> null
            else -> return null
        }
        val reset = when (fields[4]) {
            "1" -> true
            "0" -> false
            else -> return null
        }
        val reason = fields[5]
            .takeUnless { it == NULL }
            ?.let { runCatching { ContinuousResetReason.valueOf(it) }.getOrNull() }
        val error = fields[6].takeUnless { it == NULL }?.let(::decodeText)
        val statsStartClockMs = fields.getOrNull(8)
            ?.takeUnless { it == NULL }
            ?.toLongOrNull()
        return RecordBuilder(
            timestampMs = timestamp,
            batteryLevel = battery,
            charging = charging,
            resetDetected = reset,
            resetReason = reason,
            error = error,
            statsStartClockMs = statsStartClockMs,
        )
    }

    private fun parseApp(fields: List<String>): Pair<ContinuousAppKey, ContinuousCounters>? {
        if (fields.size != 8) return null
        val uid = fields[1].toIntOrNull() ?: return null
        val packageName = decodeText(fields[2])
        if (packageName.isBlank()) return null
        val counters = ContinuousCounters(
            powerMah = fields[3].floatOrNull(),
            cpuUserMs = fields[4].floatOrNull(),
            cpuSystemMs = fields[5].floatOrNull(),
            foregroundMs = fields[6].floatOrNull(),
            wakeups = fields[7].floatOrNull(),
        )
        if (!counters.hasAnyValue) return null
        return ContinuousAppKey(uid, packageName) to counters
    }

    private fun String.floatOrNull(): Float? =
        takeUnless { it == NULL }?.toFloatOrNull()?.takeIf { it.isFinite() }

    private fun Boolean?.toCode(): String = when (this) {
        true -> "1"
        false -> "0"
        null -> NULL
    }

    private fun encodeText(value: String): String =
        URLEncoder.encode(value, Charsets.UTF_8.name())

    private fun decodeText(value: String): String =
        runCatching { URLDecoder.decode(value, Charsets.UTF_8.name()) }.getOrDefault(value)

    private class RecordBuilder(
        val timestampMs: Long,
        val batteryLevel: Int?,
        val charging: Boolean?,
        val resetDetected: Boolean,
        val resetReason: ContinuousResetReason?,
        val error: String?,
        val statsStartClockMs: Long?,
        val counters: MutableMap<ContinuousAppKey, ContinuousCounters> = LinkedHashMap(),
    )
}

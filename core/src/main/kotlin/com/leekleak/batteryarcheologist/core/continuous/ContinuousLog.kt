package com.leekleak.batteryarcheologist.core.continuous

import com.leekleak.batteryarcheologist.core.history.parseutils.ActivitySummary
import com.leekleak.batteryarcheologist.core.history.parseutils.HistoryResult
import com.leekleak.batteryarcheologist.core.history.parseutils.HistorySummaryFormat
import com.leekleak.batteryarcheologist.core.model.TimelineEntry

/**
 * A parsed continuous session.
 *
 * Records store current cumulative counters for changed apps. Deltas are
 * recomputed here by replaying the records, which means a gap or a partially
 * written record still contributes its usage to the next complete record.
 */
data class ContinuousLog(
    val startedAtMs: Long,
    val endedAtMs: Long?,
    val intervalMs: Long,
    val records: List<ContinuousRecord>,
    val decodeWarnings: List<String> = emptyList(),
    /**
     * Fallback stats start for v1 logs that did not persist it per record.
     *
     * Only safe when the session has no reset; [ContinuousSessionStore] passes
     * `last-counters.tsv` here in that case.
     */
    val statsStartClockMs: Long? = null,
) {
    val sampleCount: Int get() = records.size
    val successfulSampleCount: Int get() = records.count { it.error == null }
    val failedSampleCount: Int get() = records.count { it.error != null }
    val resetCount: Int get() = resetPoints().size

    val firstSampleAtMs: Long? get() = records.minOfOrNull { it.timestampMs }
    val lastSampleAtMs: Long? get() = records.maxOfOrNull { it.timestampMs }

    val durationMs: Long
        get() {
            val last = lastSampleAtMs ?: startedAtMs
            return ((endedAtMs ?: last) - startedAtMs).coerceAtLeast(0L)
        }

    val expectedSampleCount: Int
        get() {
            val first = firstSampleAtMs ?: return 0
            val last = lastSampleAtMs ?: return 0
            if (intervalMs <= 0L) return records.size
            val span = (last - first).coerceAtLeast(0L)
            val intervals = (span + intervalMs - 1L) / intervalMs
            // The service takes an immediate baseline and then aligns to the
            // next wall-clock minute, so a short session can legitimately have
            // one more sample than the span/interval formula alone suggests.
            return maxOf(records.size, (intervals + 1L).toInt()).coerceAtLeast(1)
        }

    val gapCount: Int
        get() = (expectedSampleCount - records.size).coerceAtLeast(0) + failedSampleCount

    val lastBatteryLevel: Int? get() = batteryPoints().lastOrNull()?.levelPercent
    val firstBatteryLevel: Int? get() = batteryPoints().firstOrNull()?.levelPercent

    /** All battery observations, oldest first. */
    fun batteryPoints(): List<ContinuousBatteryPoint> = records
        .asSequence()
        .filter { it.batteryLevel != null }
        .map { ContinuousBatteryPoint(it.timestampMs, it.batteryLevel!!.coerceIn(0, 100)) }
        .sortedBy { it.timestampMs }
        .toList()

    /** Detected reset boundaries, oldest first. */
    fun resetPoints(): List<ContinuousResetPoint> = records
        .asSequence()
        .filter { it.resetDetected }
        .map { ContinuousResetPoint(it.timestampMs, it.resetReason) }
        .distinctBy { it.timestampMs }
        .sortedBy { it.timestampMs }
        .toList()

    /**
     * Session totals for every app with measurable usage.
     *
     * Power decreases are signed corrections unless they happen during a
     * global/app reset. A global reset contributes the new counter value, so
     * usage from before the reset is preserved.
     */
    fun totals(): Map<ContinuousAppKey, ContinuousAppTotals> {
        val totals = LinkedHashMap<ContinuousAppKey, MutableTotals>()

        for (point in collectDeltas()) {
            val accumulator = totals.getOrPut(point.key) { MutableTotals() }
            if (point.current.powerMah != null) accumulator.powerObserved = true
            accumulator.add(point.delta)
        }

        return totals
            .filterValues { it.hasUsage }
            .mapValues { (key, value) ->
                ContinuousAppTotals(
                    key = key,
                    powerMah = value.powerMah,
                    powerObserved = value.powerObserved,
                    cpuUserMs = value.cpuUserMs,
                    cpuSystemMs = value.cpuSystemMs,
                    foregroundMs = value.foregroundMs,
                    wakeups = value.wakeups,
                )
            }
            .toSortedMap()
    }

    /**
     * Cumulative power series for [packages], grouped by package name.
     *
     * Multiple UIDs for the same package are summed into one line. The series
     * can dip when the system corrects a heuristic power estimate; it only
     * jumps by the full counter at a real reset boundary.
     */
    fun seriesFor(packages: Set<String>): Map<String, List<ContinuousSeriesPoint>> {
        if (packages.isEmpty()) return emptyMap()
        val byRecord = collectDeltas().groupBy { it.recordIndex }
        val cumulative = LinkedHashMap<String, Float>()
        val series = LinkedHashMap<String, MutableList<ContinuousSeriesPoint>>()
        val activePackages = LinkedHashSet<String>()

        records.forEachIndexed { index, record ->
            for (point in byRecord[index].orEmpty()) {
                val packageName = point.key.packageName
                activePackages.add(packageName)
                val powerDelta = point.delta.powerMah
                if (powerDelta != null) {
                    cumulative[packageName] =
                        ((cumulative[packageName] ?: 0f) + powerDelta).coerceAtLeast(0f)
                }
                series.getOrPut(packageName) { ArrayList() }
            }

            for (packageName in activePackages) {
                if (packageName !in packages) continue
                val points = series.getOrPut(packageName) { ArrayList() }
                points.add(
                    ContinuousSeriesPoint(
                        timestampMs = record.timestampMs,
                        value = cumulative[packageName] ?: 0f,
                    ),
                )
            }
        }

        return series
            .filterKeys { it in packages }
            .mapValues { (_, points) -> points }
    }

    /** Synthetic timeline rows that let the existing Timeline tab render a session. */
    fun historyEntries(): List<TimelineEntry> {
        val entries = ArrayList<TimelineEntry>()
        for (point in batteryPoints()) {
            entries.add(
                TimelineEntry(
                    metric = "Battery Level",
                    type = "battery_level",
                    startMs = point.timestampMs,
                    endMs = point.timestampMs,
                    value = point.levelPercent.toString(),
                ),
            )
        }

        var chargingStartMs: Long? = null
        for (record in records.sortedBy { it.timestampMs }) {
            if (record.charging == true && chargingStartMs == null) {
                chargingStartMs = record.timestampMs
            } else if (record.charging != true && chargingStartMs != null) {
                val start = chargingStartMs
                if (record.timestampMs > start) {
                    entries.add(
                        TimelineEntry(
                            metric = "Charging on",
                            type = "charging",
                            startMs = start,
                            endMs = record.timestampMs,
                            value = "true",
                        ),
                    )
                }
                chargingStartMs = null
            }
        }
        chargingStartMs?.let { start ->
            val end = (lastSampleAtMs ?: start) + intervalMs
            if (end > start) {
                entries.add(
                    TimelineEntry(
                        metric = "Charging on",
                        type = "charging",
                        startMs = start,
                        endMs = end,
                        value = "true",
                    ),
                )
            }
        }

        for (reset in resetPoints()) {
            entries.add(
                TimelineEntry(
                    metric = "Reset",
                    type = "reset",
                    startMs = reset.timestampMs,
                    endMs = reset.timestampMs,
                    value = reset.reason?.name?.lowercase() ?: "reset",
                ),
            )
        }

        return entries.sortedWith(
            compareBy<TimelineEntry> { it.startMs }
                .thenBy { it.metric },
        )
    }

    /** Builds a [HistoryResult] compatible with the existing Timeline tab. */
    fun historyResult(): HistoryResult {
        val battery = batteryPoints()
        val start = battery.firstOrNull()?.timestampMs ?: firstSampleAtMs ?: startedAtMs
        val end = battery.lastOrNull()?.timestampMs ?: lastSampleAtMs ?: (endedAtMs ?: startedAtMs)
        val summary = ActivitySummary(HistorySummaryFormat.BATTERY_LEVEL).apply {
            reason = "CONTINUOUS"
            active = endedAtMs == null
            startTimeMs = start
            endTimeMs = end
            initialBatteryLevel = battery.firstOrNull()?.levelPercent ?: -1
            finalBatteryLevel = battery.lastOrNull()?.levelPercent ?: 0
        }
        return HistoryResult(
            entries = historyEntries(),
            summaries = listOf(summary),
            csv = "",
            levelCsv = null,
            reportVersion = 0,
        )
    }

    /**
     * Replays the cumulative records into per-app interval deltas.
     *
     * The same deltas feed totals, charts and CSV export, so all views agree.
     */
    private fun collectDeltas(): List<ReplayDelta> {
        val last = LinkedHashMap<ContinuousAppKey, ContinuousCounters>()
        val result = ArrayList<ReplayDelta>()

        records.forEachIndexed { index, record ->
            val countFirstSeen = index > 0 && firstSeenCountsAsUsage(record)
            for ((key, current) in record.appCounters) {
                val previous = last[key]
                val appReset = previous != null &&
                    current.stableCounterDecreasedFrom(previous)
                val preserveOnDecrease = record.resetDetected || appReset
                val delta = if (previous == null) {
                    if (countFirstSeen) current else ContinuousCounters()
                } else {
                    ContinuousCounters(
                        powerMah = fieldDelta(
                            previous.powerMah,
                            current.powerMah,
                            preserveOnDecrease,
                        ),
                        cpuUserMs = fieldDelta(
                            previous.cpuUserMs,
                            current.cpuUserMs,
                            preserveOnDecrease = true,
                        ),
                        cpuSystemMs = fieldDelta(
                            previous.cpuSystemMs,
                            current.cpuSystemMs,
                            preserveOnDecrease = true,
                        ),
                        foregroundMs = fieldDelta(
                            previous.foregroundMs,
                            current.foregroundMs,
                            preserveOnDecrease = true,
                        ),
                        wakeups = fieldDelta(
                            previous.wakeups,
                            current.wakeups,
                            preserveOnDecrease = true,
                        ),
                    )
                }
                last[key] = current.mergedWith(previous)
                result.add(
                    ReplayDelta(
                        recordIndex = index,
                        timestampMs = record.timestampMs,
                        key = key,
                        current = current,
                        delta = delta,
                    ),
                )
            }
        }
        return result
    }

    private fun firstSeenCountsAsUsage(record: ContinuousRecord): Boolean {
        val statsStart = record.statsStartClockMs ?: statsStartClockMs ?: return false
        return statsStart >= startedAtMs - FIRST_SEEN_TOLERANCE_MS
    }

    private data class ReplayDelta(
        val recordIndex: Int,
        val timestampMs: Long,
        val key: ContinuousAppKey,
        val current: ContinuousCounters,
        val delta: ContinuousCounters,
    )

    private class MutableTotals {
        var powerMah: Float = 0f
        var powerObserved: Boolean = false
        var cpuUserMs: Float = 0f
        var cpuSystemMs: Float = 0f
        var foregroundMs: Float = 0f
        var wakeups: Float = 0f

        val hasUsage: Boolean
            get() = powerMah > 0f || cpuUserMs > 0f || cpuSystemMs > 0f ||
                foregroundMs > 0f || wakeups > 0f

        fun add(delta: ContinuousCounters) {
            powerMah = (powerMah + (delta.powerMah ?: 0f)).coerceAtLeast(0f)
            cpuUserMs = (cpuUserMs + (delta.cpuUserMs ?: 0f)).coerceAtLeast(0f)
            cpuSystemMs = (cpuSystemMs + (delta.cpuSystemMs ?: 0f)).coerceAtLeast(0f)
            foregroundMs = (foregroundMs + (delta.foregroundMs ?: 0f)).coerceAtLeast(0f)
            wakeups = (wakeups + (delta.wakeups ?: 0f)).coerceAtLeast(0f)
        }
    }
}

package com.leekleak.batteryarcheologist.core.continuous

/**
 * Identity of one app in a continuous session.
 *
 * The UID is part of the key because Android attributes battery counters to
 * UIDs, not package names. A package that is reinstalled with a new UID becomes
 * a separate key, while chart series merge keys by [packageName].
 */
data class ContinuousAppKey(
    val uid: Int,
    val packageName: String,
) : Comparable<ContinuousAppKey> {
    val displayKey: String get() = "$uid:$packageName"

    override fun compareTo(other: ContinuousAppKey): Int =
        compareValuesBy(this, other, { it.packageName }, { it.uid })
}

/**
 * One app's cumulative counters at a point in time.
 *
 * Every field is nullable because newer Android builds omit individual fields
 * for some apps. A missing field means "not reported", never zero: treating it
 * as zero would fabricate a reset and double-count the next real value.
 */
data class ContinuousCounters(
    val powerMah: Float? = null,
    val cpuUserMs: Float? = null,
    val cpuSystemMs: Float? = null,
    val foregroundMs: Float? = null,
    val wakeups: Float? = null,
) {
    val hasAnyValue: Boolean
        get() = powerMah != null ||
            cpuUserMs != null ||
            cpuSystemMs != null ||
            foregroundMs != null ||
            wakeups != null

    val hasPositiveValue: Boolean
        get() = listOfNotNull(powerMah, cpuUserMs, cpuSystemMs, foregroundMs, wakeups)
            .any { it > 0f }

    /** Sums two counter snapshots or deltas field by field. */
    operator fun plus(other: ContinuousCounters): ContinuousCounters = ContinuousCounters(
        powerMah = add(powerMah, other.powerMah),
        cpuUserMs = add(cpuUserMs, other.cpuUserMs),
        cpuSystemMs = add(cpuSystemMs, other.cpuSystemMs),
        foregroundMs = add(foregroundMs, other.foregroundMs),
        wakeups = add(wakeups, other.wakeups),
    )

    private fun add(first: Float?, second: Float?): Float? = when {
        first == null -> second
        second == null -> first
        else -> first + second
    }
}

/** A raw sample read from the system. Counters are cumulative since reset. */
data class ContinuousSample(
    val timestampMs: Long,
    val batteryLevel: Int?,
    val charging: Boolean?,
    val startClockMs: Long? = null,
    val resetMarkers: Int? = null,
    val apps: Map<ContinuousAppKey, ContinuousCounters> = emptyMap(),
)

/** Why a sample was considered a reset boundary. */
enum class ContinuousResetReason {
    HISTORY_MARKER,
    START_CLOCK,
    COUNTER_REBASE,
}

/** The cumulative counters that must be persisted to resume sampling. */
data class ContinuousCountersSnapshot(
    val timestampMs: Long,
    val startClockMs: Long?,
    val counters: Map<ContinuousAppKey, ContinuousCounters>,
)

/**
 * Result of stitching one [ContinuousSample] against the previous sample.
 *
 * [deltas] contains only fields that were observed in both samples; null fields
 * are carried forward instead of being interpreted as zero. [changedCounters]
 * holds the current cumulative values for apps whose counters changed and is
 * what the session log persists. Recomputing deltas from those values on load
 * makes the log robust against a crash between writes.
 */
data class ContinuousStitchResult(
    val timestampMs: Long,
    val batteryLevel: Int?,
    val charging: Boolean?,
    val resetDetected: Boolean,
    val resetReason: ContinuousResetReason?,
    val deltas: Map<ContinuousAppKey, ContinuousCounters>,
    val changedCounters: Map<ContinuousAppKey, ContinuousCounters>,
    val snapshot: ContinuousCountersSnapshot,
)

/**
 * One persisted sample: either a successful record or a gap.
 *
 * [appCounters] are current cumulative counters for the apps that changed in
 * this sample, not interval deltas. Deltas are recomputed on load by comparing
 * successive records; this survives a process death between two writes.
 */
data class ContinuousRecord(
    val timestampMs: Long,
    val batteryLevel: Int?,
    val charging: Boolean?,
    val resetDetected: Boolean = false,
    val resetReason: ContinuousResetReason? = null,
    /** Non-null for a failed capture/parse; app counters are then empty. */
    val error: String? = null,
    val appCounters: Map<ContinuousAppKey, ContinuousCounters> = emptyMap(),
    /**
     * `System.Battery.start_clock_time_msec` for this sample.
     *
     * Used on replay to decide whether an app first seen later was already
     * accumulating before tracking started. Null in v1 logs.
     */
    val statsStartClockMs: Long? = null,
)

/** Aggregated battery usage for one app over a whole session. */
data class ContinuousAppTotals(
    val key: ContinuousAppKey,
    val powerMah: Float,
    val powerObserved: Boolean,
    val cpuUserMs: Float,
    val cpuSystemMs: Float,
    val foregroundMs: Float,
    val wakeups: Float,
)

/** One point in a chart series. */
data class ContinuousSeriesPoint(
    val timestampMs: Long,
    val value: Float,
)

/** One battery-level observation. */
data class ContinuousBatteryPoint(
    val timestampMs: Long,
    val levelPercent: Int,
)

/** Reset boundary recorded during a session. */
data class ContinuousResetPoint(
    val timestampMs: Long,
    val reason: ContinuousResetReason?,
)

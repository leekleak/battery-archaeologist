package com.leekleak.batteryarcheologist.core.continuous

/**
 * Turns cumulative system counters into per-interval usage deltas.
 *
 * Battery stats reset globally, not per app. A reset is detected from the
 * system start clock, history markers, or a majority drop in the stable CPU
 * counters. `computed_power_mah` is a heuristic estimate and fluctuates
 * downwards during normal operation; those decreases are corrections, not
 * resets.
 *
 * The first sample is a baseline. An app first seen later is counted as usage
 * when the stats period began at/around the session start; otherwise its first
 * value is treated conservatively as a baseline.
 */
class ContinuousStitcher(
    private var lastCounters: MutableMap<ContinuousAppKey, ContinuousCounters> = linkedMapOf(),
    private var lastStartClockMs: Long? = null,
    private var lastResetMarkers: Int? = null,
    private var initialized: Boolean = false,
    private var sessionStartedAtMs: Long? = null,
) {
    /** Feeds one raw sample and returns its deltas plus the new resume snapshot. */
    fun next(sample: ContinuousSample): ContinuousStitchResult {
        val currentApps = LinkedHashMap<ContinuousAppKey, ContinuousCounters>()
        for ((key, raw) in sample.apps) {
            val current = raw.sanitized()
            if (current.hasAnyValue) currentApps[key] = current
        }

        if (!initialized) {
            sessionStartedAtMs = sample.timestampMs
            lastCounters = LinkedHashMap(currentApps)
            lastStartClockMs = sample.startClockMs
            lastResetMarkers = sample.resetMarkers
            initialized = true
            return ContinuousStitchResult(
                timestampMs = sample.timestampMs,
                batteryLevel = sample.batteryLevel?.takeIf { it in 0..100 },
                charging = sample.charging,
                resetDetected = false,
                resetReason = null,
                deltas = emptyMap(),
                changedCounters = currentApps,
                snapshot = snapshot(sample.timestampMs),
            )
        }

        val startClockChanged = lastStartClockMs != null &&
            sample.startClockMs != null &&
            sample.startClockMs != lastStartClockMs
        val markerChanged = lastResetMarkers != null &&
            sample.resetMarkers != null &&
            sample.resetMarkers != lastResetMarkers
        val cpuReset = cpuCountersReset(currentApps)
        val reason = when {
            startClockChanged -> ContinuousResetReason.START_CLOCK
            markerChanged -> ContinuousResetReason.HISTORY_MARKER
            cpuReset -> ContinuousResetReason.COUNTER_REBASE
            else -> null
        }
        val globalReset = reason != null
        val countFirstSeen = firstSeenCountsAsUsage(sample.startClockMs)

        val deltas = LinkedHashMap<ContinuousAppKey, ContinuousCounters>()
        val changedCounters = LinkedHashMap<ContinuousAppKey, ContinuousCounters>()

        for ((key, current) in currentApps) {
            val previous = lastCounters[key]
            if (previous == null) {
                lastCounters[key] = current
                changedCounters[key] = current
                if (countFirstSeen) deltas[key] = current
                continue
            }

            val appReset = current.stableCounterDecreasedFrom(previous)
            val merged = current.mergedWith(previous)
            lastCounters[key] = merged
            if (current.differsFrom(previous)) {
                changedCounters[key] = merged
            }

            val preserveOnDecrease = globalReset || appReset
            val delta = ContinuousCounters(
                powerMah = fieldDelta(previous.powerMah, current.powerMah, preserveOnDecrease),
                // Stable counters have no heuristic jitter. Any decrease is an
                // app/global reset, so the new value is usage since that reset.
                cpuUserMs = fieldDelta(previous.cpuUserMs, current.cpuUserMs, preserveOnDecrease = true),
                cpuSystemMs = fieldDelta(previous.cpuSystemMs, current.cpuSystemMs, preserveOnDecrease = true),
                foregroundMs = fieldDelta(previous.foregroundMs, current.foregroundMs, preserveOnDecrease = true),
                wakeups = fieldDelta(previous.wakeups, current.wakeups, preserveOnDecrease = true),
            )
            if (delta.hasAnyNonZeroValue()) {
                deltas[key] = delta
            }
        }

        lastStartClockMs = sample.startClockMs ?: lastStartClockMs
        lastResetMarkers = sample.resetMarkers ?: lastResetMarkers

        return ContinuousStitchResult(
            timestampMs = sample.timestampMs,
            batteryLevel = sample.batteryLevel?.takeIf { it in 0..100 },
            charging = sample.charging,
            resetDetected = globalReset,
            resetReason = reason,
            deltas = deltas,
            changedCounters = changedCounters,
            snapshot = snapshot(sample.timestampMs),
        )
    }

    /** Cumulative counters for the next sample; safe to persist between runs. */
    fun snapshot(timestampMs: Long): ContinuousCountersSnapshot =
        ContinuousCountersSnapshot(
            timestampMs = timestampMs,
            startClockMs = lastStartClockMs,
            counters = LinkedHashMap(lastCounters),
        )

    /**
     * A stats period reset resets CPU counters for most apps. Power changes are
     * deliberately ignored here because they fluctuate during normal use.
     */
    private fun cpuCountersReset(currentApps: Map<ContinuousAppKey, ContinuousCounters>): Boolean {
        var previousTotal = 0.0
        var currentTotal = 0.0
        var seen = 0
        var dropped = 0

        for (key in lastCounters.keys + currentApps.keys) {
            val previous = lastCounters[key]
            val current = currentApps[key]
            previousTotal += previous?.cpuTotal() ?: 0.0
            currentTotal += (current?.mergedWith(previous) ?: previous)?.cpuTotal() ?: 0.0

            if (previous == null || current == null) continue
            val previousHasCpu = previous.cpuUserMs != null || previous.cpuSystemMs != null
            val currentHasCpu = current.cpuUserMs != null || current.cpuSystemMs != null
            if (!previousHasCpu || !currentHasCpu) continue
            seen++
            if ((current.cpuUserMs != null && previous.cpuUserMs != null &&
                    current.cpuUserMs < previous.cpuUserMs) ||
                (current.cpuSystemMs != null && previous.cpuSystemMs != null &&
                    current.cpuSystemMs < previous.cpuSystemMs)
            ) {
                dropped++
            }
        }

        if (seen == 0) return false
        val aggregateDropped = previousTotal > 0.0 && currentTotal < previousTotal * 0.5
        val allDropped = dropped == seen
        if (seen < RESET_CPU_APP_MIN) {
            return allDropped && aggregateDropped
        }
        val majorityDropped = dropped * 2 >= seen
        return majorityDropped || aggregateDropped
    }

    private fun firstSeenCountsAsUsage(statsStartClockMs: Long?): Boolean {
        val sessionStart = sessionStartedAtMs ?: return false
        val statsStart = statsStartClockMs ?: return false
        return statsStart >= sessionStart - FIRST_SEEN_TOLERANCE_MS
    }

    private fun ContinuousCounters.sanitized(): ContinuousCounters = ContinuousCounters(
        powerMah = powerMah?.takeIf { it.isFinite() && it >= 0f },
        cpuUserMs = cpuUserMs?.takeIf { it.isFinite() && it >= 0f },
        cpuSystemMs = cpuSystemMs?.takeIf { it.isFinite() && it >= 0f },
        foregroundMs = foregroundMs?.takeIf { it.isFinite() && it >= 0f },
        wakeups = wakeups?.takeIf { it.isFinite() && it >= 0f },
    )

    /**
     * True when at least one field is present in [current] and differs from the
     * previous value. Null fields mean "not reported" and are carried forward,
     * so they never count as a change.
     */
    private fun ContinuousCounters.differsFrom(previous: ContinuousCounters): Boolean =
        (powerMah != null && powerMah != previous.powerMah) ||
            (cpuUserMs != null && cpuUserMs != previous.cpuUserMs) ||
            (cpuSystemMs != null && cpuSystemMs != previous.cpuSystemMs) ||
            (foregroundMs != null && foregroundMs != previous.foregroundMs) ||
            (wakeups != null && wakeups != previous.wakeups)
}

package com.leekleak.batteryarcheologist.core.continuous

/**
 * Practical threshold for treating a CPU counter drop as a global battery
 * stats reset rather than app-level noise. CPU counters are real cumulative
 * counters and stayed monotonic in long device captures; a real reset drops
 * most of them.
 */
internal const val RESET_CPU_APP_MIN = 3

/** A first-seen app is counted only when the stats period began near the session. */
internal const val FIRST_SEEN_TOLERANCE_MS = 5L * 60_000L

/** Merges a current observation over the previous one, carrying absent fields. */
internal fun ContinuousCounters.mergedWith(previous: ContinuousCounters?): ContinuousCounters {
    if (previous == null) return this
    return ContinuousCounters(
        powerMah = powerMah ?: previous.powerMah,
        cpuUserMs = cpuUserMs ?: previous.cpuUserMs,
        cpuSystemMs = cpuSystemMs ?: previous.cpuSystemMs,
        foregroundMs = foregroundMs ?: previous.foregroundMs,
        wakeups = wakeups ?: previous.wakeups,
    )
}

/**
 * Stable counters are cumulative Android counters, not the heuristic power
 * estimate. A decrease here means the stats period (or that app's stats) was
 * reset; small power fluctuations must not be classified this way.
 */
internal fun ContinuousCounters.stableCounterDecreasedFrom(
    previous: ContinuousCounters,
): Boolean =
    (cpuUserMs != null && previous.cpuUserMs != null && cpuUserMs < previous.cpuUserMs) ||
        (cpuSystemMs != null && previous.cpuSystemMs != null && cpuSystemMs < previous.cpuSystemMs) ||
        (foregroundMs != null && previous.foregroundMs != null && foregroundMs < previous.foregroundMs) ||
        (wakeups != null && previous.wakeups != null && wakeups < previous.wakeups)

internal fun ContinuousCounters.hasAnyNonZeroValue(): Boolean =
    listOfNotNull(powerMah, cpuUserMs, cpuSystemMs, foregroundMs, wakeups).any { it != 0f }

internal fun ContinuousCounters.cpuTotal(): Double =
    (cpuUserMs?.toDouble() ?: 0.0) + (cpuSystemMs?.toDouble() ?: 0.0)

/**
 * One field's interval delta.
 *
 * @param preserveOnDecrease true for a global stats reset or an app-level
 *   counter reset: the current counter is usage since the reset and is added to
 *   the running total. False for a heuristic power correction: use the signed
 *   difference so the total follows the corrected counter instead of inflating.
 */
internal fun fieldDelta(
    previous: Float?,
    current: Float?,
    preserveOnDecrease: Boolean,
): Float? = when {
    current == null -> null
    previous == null -> null
    current >= previous -> current - previous
    preserveOnDecrease -> current
    else -> current - previous
}

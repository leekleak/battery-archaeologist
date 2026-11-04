package com.leekleak.batteryarcheologist.ui.apps

import com.leekleak.batteryarcheologist.core.continuous.ContinuousAppKey
import com.leekleak.batteryarcheologist.core.continuous.ContinuousAppTotals
import com.leekleak.batteryarcheologist.core.continuous.ContinuousSeriesPoint

/**
 * How the pinned-usage chart turns cumulative counters into line values.
 *
 * [CUMULATIVE] uses the stitched `ContinuousLog.seriesFor` values as-is.
 * [INTERVAL] derives a per-minute rate from consecutive points, which makes
 * bursts visible even when the cumulative total is dominated by one app.
 */
internal enum class PinnedUsageMode { CUMULATIVE, INTERVAL }

/**
 * Converts cumulative series points into mAh per minute.
 *
 * Each output point keeps the later timestamp and holds the power delta
 * divided by the minutes between the two samples. A counter decrease means the
 * system rebased its counters, so the new cumulative value is used as the
 * delta, matching `ContinuousLog.totals()`. A rate needs two observations, so
 * empty and single-point series produce no points.
 *
 * Non-positive time steps and non-finite values are clamped to zero instead of
 * producing infinities: logs can contain duplicate timestamps after a clock
 * change or a partially written record.
 */
internal fun intervalSeries(points: List<ContinuousSeriesPoint>): List<ContinuousSeriesPoint> {
    if (points.size < 2) return emptyList()
    return points.zipWithNext().map { (previous, current) ->
        // A downward move is a heuristic power correction, not interval
        // usage. The cumulative chart shows the dip; the per-minute view
        // cannot attribute a positive amount to that interval.
        val delta = (current.value - previous.value).coerceAtLeast(0f)
        val minutes = (current.timestampMs - previous.timestampMs) / 60_000f
        val rate = when {
            minutes <= 0f -> 0f
            delta <= 0f -> 0f
            else -> delta / minutes
        }
        ContinuousSeriesPoint(
            timestampMs = current.timestampMs,
            value = if (rate.isFinite()) rate else 0f,
        )
    }
}

/** Applies [mode] to every series while keeping package keys and order intact. */
internal fun seriesForMode(
    series: Map<String, List<ContinuousSeriesPoint>>,
    mode: PinnedUsageMode,
): Map<String, List<ContinuousSeriesPoint>> = when (mode) {
    PinnedUsageMode.CUMULATIVE -> series
    PinnedUsageMode.INTERVAL -> series.mapValues { (_, points) -> intervalSeries(points) }
}

/**
 * Session power totals grouped by package name.
 *
 * A package that was reinstalled during a session has multiple UID keys; the
 * legend shows one row per package, so those totals are summed here just like
 * `ContinuousLog.seriesFor` sums their chart lines.
 */
internal fun powerTotalsByPackage(
    totals: Map<ContinuousAppKey, ContinuousAppTotals>,
): Map<String, Float> = totals.entries
    .groupBy { (key, _) -> key.packageName }
    .mapValues { (_, entries) ->
        entries.sumOf { (_, total) -> total.powerMah.toDouble() }.toFloat()
    }

/**
 * Last known value at or before [timestampMs], or null before the series starts.
 *
 * Cumulative counters are step functions between samples, so the nearest earlier
 * point is the value the app had at the cursor.
 */
internal fun valueAt(
    points: List<ContinuousSeriesPoint>,
    timestampMs: Long,
): Float? {
    if (points.isEmpty() || timestampMs < points.first().timestampMs) return null
    var value = points.first().value
    for (point in points) {
        if (point.timestampMs > timestampMs) break
        value = point.value
    }
    return value
}

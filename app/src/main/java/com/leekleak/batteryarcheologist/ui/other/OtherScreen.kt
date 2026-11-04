package com.leekleak.batteryarcheologist.ui.other

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.leekleak.batteryarcheologist.R
import com.leekleak.batteryarcheologist.data.ContinuousReport
import com.leekleak.batteryarcheologist.data.ReportData
import com.leekleak.batteryarcheologist.ui.components.FancySectionCard
import com.leekleak.batteryarcheologist.ui.components.ParserNoticeCard
import com.leekleak.batteryarcheologist.ui.components.SummaryRow
import com.leekleak.batteryarcheologist.ui.components.formatBytes
import com.leekleak.batteryarcheologist.ui.components.formatTimestamp

/**
 * Other tab: one battery card plus the parser/file internals that do not fit
 * elsewhere. The report details are always expanded.
 */
@Composable
fun OtherScreen(
    report: ReportData,
    contentPadding: PaddingValues,
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("other_screen"),
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item { BatteryCard(report) }

        val continuous = report.continuous
        if (continuous != null) {
            item { ContinuousDetailsCard(continuous) }
        }

        val hasFailures =
            report.historyFailure != null || report.checkinFailure != null
        if (hasFailures) {
            item {
                val failures = listOfNotNull(
                    report.historyFailure?.let {
                        stringResource(R.string.system_history_failure, it)
                    },
                    report.checkinFailure?.let {
                        stringResource(R.string.system_checkin_failure, it)
                    },
                )
                ParserNoticeCard(
                    title = stringResource(R.string.system_parsing_failed),
                    message = failures.joinToString("\n"),
                    isError = true,
                )
            }
        }

        item { ReportDetailsCard(report, latestSnapshotOnly = continuous != null) }
    }
}

/**
 * Session-level metadata that the synthetic timeline cannot show: sampling
 * cadence, coverage and storage. The cards below it describe only the latest
 * system snapshot captured inside this session.
 */
@Composable
private fun ContinuousDetailsCard(continuous: ContinuousReport) {
    val log = continuous.log
    val unknownTime = stringResource(R.string.label_unknown_time)

    FancySectionCard(
        modifier = Modifier.testTag("continuous_details"),
        title = stringResource(R.string.tracking_other_title),
    ) {
        SummaryRow(
            stringResource(R.string.tracking_label_session),
            continuous.sessionName,
        )
        SummaryRow(
            stringResource(R.string.tracking_label_started),
            formatTimestamp(continuous.startedAt, unknownTime),
        )
        SummaryRow(
            stringResource(R.string.tracking_label_ended),
            continuous.endedAt
                ?.let { formatTimestamp(it, unknownTime) }
                ?: stringResource(R.string.tracking_session_open),
        )
        SummaryRow(
            stringResource(R.string.tracking_label_interval),
            formatInterval(log.intervalMs),
        )
        SummaryRow(
            stringResource(R.string.tracking_label_samples),
            "%,d".format(log.sampleCount),
        )
        SummaryRow(
            stringResource(R.string.tracking_label_expected),
            "%,d".format(log.expectedSampleCount),
        )
        SummaryRow(
            stringResource(R.string.tracking_label_gaps),
            log.gapCount.toString(),
        )
        SummaryRow(
            stringResource(R.string.tracking_label_resets),
            log.resetCount.toString(),
        )
        SummaryRow(
            stringResource(R.string.tracking_label_storage),
            formatBytes(continuous.storageBytes),
        )
        continuous.lastError?.let { message ->
            Text(
                text = stringResource(R.string.tracking_last_error_value, message),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}

/** Sampling cadence as minutes when it divides evenly, otherwise seconds. */
@Composable
private fun formatInterval(intervalMs: Long): String {
    val seconds = (intervalMs / 1_000L).coerceAtLeast(0L)
    return if (seconds >= 60L && seconds % 60L == 0L) {
        stringResource(R.string.tracking_interval_minutes, seconds / 60L)
    } else {
        stringResource(R.string.tracking_interval_seconds, seconds)
    }
}

/** The single authority for battery capacity in the app. */
@Composable
private fun BatteryCard(report: ReportData) {
    val stats = report.checkin?.stats
    val battery = stats?.system?.battery
    val powerCapacity = report.power?.capacityMah?.takeIf { it > 0f }
    val estimatedCapacity = battery?.estimated_battery_capacity_mah ?: 0L

    val capacityText = when {
        powerCapacity != null -> {
            val capacity = "%.0f mAh".format(powerCapacity)
            if (report.capacityEstimated) {
                stringResource(R.string.system_capacity_estimated, capacity)
            } else {
                capacity
            }
        }
        estimatedCapacity > 0L -> stringResource(
            R.string.system_capacity_estimated,
            "$estimatedCapacity mAh",
        )
        else -> stringResource(R.string.label_unknown)
    }

    FancySectionCard(
        modifier = Modifier.testTag("system_summary"),
        title = stringResource(R.string.system_battery),
    ) {
        SummaryRow(stringResource(R.string.system_capacity), capacityText)
        if (battery != null) {
            SummaryRow(
                stringResource(R.string.system_battery_realtime),
                formatRealtimeHours(battery.battery_realtime_msec),
            )
            SummaryRow(
                stringResource(R.string.system_total_realtime),
                formatRealtimeHours(battery.total_realtime_msec),
            )
        }
    }
}

/** Always-expanded parser and file metadata for the current report. */
@Composable
private fun ReportDetailsCard(
    report: ReportData,
    latestSnapshotOnly: Boolean = false,
) {
    val snapshot = report.snapshot
    val warnings = (report.checkin?.warnings?.size ?: 0) +
        (report.history?.warnings?.size ?: 0)
    val errors = (report.checkin?.errors?.size ?: 0) +
        (report.history?.errors?.size ?: 0) +
        (if (report.checkinFailure != null) 1 else 0) +
        (if (report.historyFailure != null) 1 else 0)
    val unsupported = report.history?.unsupportedKeys.orEmpty()
    val unsupportedOccurrences = unsupported.values.sum()
    val warningMessages = buildList {
        addAll(report.history?.warnings.orEmpty())
        addAll(report.checkin?.warnings.orEmpty())
    }
    val checkinVersion = snapshot.checkinVersion
        ?: report.checkin?.stats?.report_version

    FancySectionCard(
        title = stringResource(R.string.system_report_details),
    ) {
        if (latestSnapshotOnly) {
            Text(
                text = stringResource(R.string.tracking_other_snapshot_note),
                modifier = Modifier.testTag("continuous_snapshot_note"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        SummaryRow(
            stringResource(R.string.system_checkin_version),
            checkinVersion?.toString() ?: stringResource(R.string.label_unknown),
        )
        SummaryRow(
            stringResource(R.string.system_total_lines),
            "%,d".format(snapshot.totalLines),
        )
        SummaryRow(
            stringResource(R.string.system_history_lines),
            "%,d".format(snapshot.historyLines),
        )
        SummaryRow(
            stringResource(R.string.system_history_string_pool),
            "%,d".format(snapshot.historyStringPoolLines),
        )
        SummaryRow(
            stringResource(R.string.system_resets),
            snapshot.resetEvents.toString(),
        )
        SummaryRow(
            stringResource(R.string.system_size),
            formatBytes(report.sizeBytes.toLong()),
        )
        report.savedName?.let {
            SummaryRow(stringResource(R.string.system_saved_as), it)
        }
        SummaryRow(
            stringResource(R.string.system_unsupported_fields),
            if (unsupported.isEmpty()) {
                stringResource(R.string.system_unsupported_none)
            } else {
                stringResource(
                    R.string.system_unsupported_fields_value,
                    unsupported.size,
                    unsupportedOccurrences,
                )
            },
        )
        if (unsupported.isNotEmpty()) {
            Text(
                text = unsupported.entries
                    .sortedByDescending { it.value }
                    .take(5)
                    .joinToString(" · ") { "${it.key} ×${it.value}" },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        SummaryRow(
            stringResource(R.string.system_parser_warnings),
            warnings.toString(),
        )
        SummaryRow(
            stringResource(R.string.system_parser_errors),
            errors.toString(),
        )
        if (warningMessages.isNotEmpty()) {
            Text(
                text = stringResource(R.string.system_warning_details),
                style = MaterialTheme.typography.labelMedium,
            )
            warningMessages.take(3).forEach { message ->
                Text(
                    text = "• $message",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

private fun formatRealtimeHours(millis: Float?): String =
    "%.1f h".format((millis ?: 0f) / 3_600_000.0)

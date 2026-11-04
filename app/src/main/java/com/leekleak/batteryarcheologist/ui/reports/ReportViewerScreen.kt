package com.leekleak.batteryarcheologist.ui.reports

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Button
import androidx.compose.material3.CircularWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.leekleak.batteryarcheologist.R
import com.leekleak.batteryarcheologist.data.ContinuousReport
import com.leekleak.batteryarcheologist.data.SharedPreferencesTimelineFilterStore
import com.leekleak.batteryarcheologist.tracking.TrackingStatus
import com.leekleak.batteryarcheologist.ui.apps.AppLabelResolver
import com.leekleak.batteryarcheologist.ui.apps.AppsScreen
import com.leekleak.batteryarcheologist.ui.components.AppScaffold
import com.leekleak.batteryarcheologist.ui.components.BottomBar
import com.leekleak.batteryarcheologist.ui.components.FancySectionCard
import com.leekleak.batteryarcheologist.ui.components.SectionCard
import com.leekleak.batteryarcheologist.ui.components.SummaryRow
import com.leekleak.batteryarcheologist.ui.components.formatBytes
import com.leekleak.batteryarcheologist.ui.components.formatTimestamp
import com.leekleak.batteryarcheologist.ui.navigation.ContentTab
import com.leekleak.batteryarcheologist.ui.other.OtherScreen
import com.leekleak.batteryarcheologist.ui.state.AppUiState
import com.leekleak.batteryarcheologist.ui.timeline.TimelineFilterButton
import com.leekleak.batteryarcheologist.ui.timeline.TimelineTab
import dev.chrisbanes.haze.rememberHazeState
import java.time.Duration

/**
 * Report viewer destination.
 *
 * Owns the title bar, the tab bar and the three report-backed tabs. Capture and
 * import actions deliberately stay on the reports home behind this screen.
 */
@Composable
fun ReportViewerScreen(
    state: AppUiState,
    onSelectTab: (ContentTab) -> Unit,
    onTogglePin: (String) -> Unit,
    onOpenPinnedUsage: () -> Unit,
    appLabelResolver: AppLabelResolver,
    onBack: () -> Unit,
    onRetry: () -> Unit,
) {
    val report = state.report
    // Apps owns a combined title + search blur band, so the scaffold must not
    // stack its usual title blur over the same area.
    val appsOwnTopBlur = state.selectedTab == ContentTab.APPS && report != null
    val viewerHazeState = rememberHazeState()

    val context = LocalContext.current
    val timelineFilterStore = remember(context) {
        SharedPreferencesTimelineFilterStore(context)
    }
    var timelineFilter by remember(timelineFilterStore) {
        mutableStateOf(timelineFilterStore.load())
    }
    var timelineFilterSheetOpen by remember { mutableStateOf(false) }
    val timelineFilterAvailable = report?.history != null

    // The timeline owns the filter sheet, so close it when its tab leaves.
    LaunchedEffect(state.selectedTab) {
        if (state.selectedTab != ContentTab.TIMELINE) {
            timelineFilterSheetOpen = false
        }
    }

    AppScaffold(
        title = stringResource(state.selectedTab.titleRes),
        modifier = Modifier.testTag("content_screen"),
        scrollState = null,
        hazeState = if (appsOwnTopBlur) null else viewerHazeState,
        titleBlurEnabled = !appsOwnTopBlur,
        onBack = onBack,
        actions = {
            if (state.selectedTab == ContentTab.TIMELINE && timelineFilterAvailable) {
                TimelineFilterButton(
                    active = timelineFilter.active,
                    onClick = { timelineFilterSheetOpen = true },
                )
            }
        },
        bottomBar = if (report != null) {
            {
                BottomBar(
                    selected = state.selectedTab,
                    onSelect = onSelectTab,
                )
            }
        } else {
            null
        },
    ) { contentPadding ->
        if (report == null) {
            ViewerPlaceholder(
                loading = state.reportLoading || state.reportError == null,
                error = state.reportError,
                contentPadding = contentPadding,
                onRetry = onRetry,
            )
        } else {
            val continuous = report.continuous
            val tracking = state.tracking
            val liveSession = continuous != null && continuous.active && when (tracking) {
                is TrackingStatus.Active -> tracking.sessionName == continuous.sessionName
                is TrackingStatus.Starting -> tracking.sessionName == continuous.sessionName
                is TrackingStatus.Stopping -> tracking.sessionName == continuous.sessionName
                else -> false
            }
            val continuousSummary: (@Composable () -> Unit)? = if (continuous != null) {
                {
                    ContinuousSummaryCard(
                        continuous = continuous,
                        live = liveSession,
                    )
                }
            } else {
                null
            }

            when (state.selectedTab) {
                ContentTab.TIMELINE -> TimelineTab(
                    report = report,
                    contentPadding = contentPadding,
                    filter = timelineFilter,
                    filterSheetOpen = timelineFilterSheetOpen,
                    onFilterDismiss = { timelineFilterSheetOpen = false },
                    onFilterApply = { applied ->
                        timelineFilter = applied
                        timelineFilterStore.save(applied)
                        timelineFilterSheetOpen = false
                    },
                    summary = continuousSummary,
                )
                ContentTab.APPS -> AppsScreen(
                    report = report,
                    contentPadding = contentPadding,
                    pinnedApps = state.pinnedApps,
                    onTogglePin = onTogglePin,
                    appLabelResolver = appLabelResolver,
                    onOpenPinnedUsage = onOpenPinnedUsage,
                )
                ContentTab.OTHER -> OtherScreen(report, contentPadding)
            }
        }
    }
}

/** Loading and retry states shown while the viewer has no parsed report yet. */
@Composable
private fun ViewerPlaceholder(
    loading: Boolean,
    error: String?,
    contentPadding: PaddingValues,
    onRetry: () -> Unit,
) {
    if (loading) {
        ViewerLoading(contentPadding = contentPadding)
    } else {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = contentPadding,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item(key = "viewer_state") {
                ViewerError(error = error, onRetry = onRetry)
            }
        }
    }
}

/**
 * Centered hero shown while the report is parsed, using the permission
 * screen's centered title and supporting-line treatment.
 */
@Composable
private fun ViewerLoading(contentPadding: PaddingValues) {
    val stroke = Stroke(
        width = with(LocalDensity.current) { 6.dp.toPx() },
        cap = StrokeCap.Round,
    )
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(contentPadding)
            .testTag("viewer_loading"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        CircularWavyProgressIndicator(
            modifier = Modifier.size(120.dp),
            stroke = stroke,
            trackStroke = stroke,
            wavelength = 24.dp,
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 26.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(R.string.viewer_loading),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
            )
            Text(
                text = stringResource(R.string.viewer_loading_detail),
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun ViewerError(
    error: String?,
    onRetry: () -> Unit,
) {
    SectionCard(title = stringResource(R.string.reports_load_failed_title)) {
        Text(
            text = error.orEmpty(),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Button(
            onClick = onRetry,
            modifier = Modifier.testTag("btn_retry_report"),
        ) {
            Text(stringResource(R.string.action_retry))
        }
    }
}

/**
 * Stitched-session summary pinned above the Timeline chart.
 *
 * The history of a continuous session is synthetic, so the chart alone cannot
 * explain how complete the session is. This card exposes the sampling coverage
 * and the session's own storage/error state.
 */
@Composable
private fun ContinuousSummaryCard(
    continuous: ContinuousReport,
    live: Boolean,
) {
    val log = continuous.log
    val interrupted = continuous.active && !live
    val status = stringResource(
        when {
            live -> R.string.tracking_status_live
            interrupted -> R.string.tracking_status_interrupted
            else -> R.string.tracking_status_finished
        },
    )
    val unknown = stringResource(R.string.label_unknown)
    val unknownTime = stringResource(R.string.label_unknown_time)
    val firstBattery = log.firstBatteryLevel
    val lastBattery = log.lastBatteryLevel
    val battery = when {
        firstBattery != null && lastBattery != null ->
            stringResource(R.string.tracking_battery_range, firstBattery, lastBattery)

        firstBattery != null -> stringResource(R.string.tracking_battery_percent, firstBattery)
        lastBattery != null -> stringResource(R.string.tracking_battery_percent, lastBattery)
        else -> unknown
    }
    val durationMs = continuous.endedAt
        ?.let { Duration.between(continuous.startedAt, it).toMillis() }
        ?: log.durationMs

    FancySectionCard(
        modifier = Modifier.testTag("continuous_summary"),
        title = stringResource(R.string.tracking_summary_title),
        subtitle = status,
    ) {
        SummaryRow(
            stringResource(R.string.tracking_label_started),
            formatTimestamp(continuous.startedAt, unknownTime),
        )
        continuous.endedAt?.let { endedAt ->
            SummaryRow(
                stringResource(R.string.tracking_label_ended),
                formatTimestamp(endedAt, unknownTime),
            )
        }
        SummaryRow(
            stringResource(R.string.tracking_label_duration),
            formatTrackingDuration(durationMs),
        )
        SummaryRow(
            stringResource(R.string.tracking_label_samples),
            stringResource(
                R.string.tracking_samples_of,
                log.successfulSampleCount,
                log.expectedSampleCount,
            ),
        )
        SummaryRow(
            stringResource(R.string.tracking_label_gaps),
            log.gapCount.toString(),
        )
        SummaryRow(
            stringResource(R.string.tracking_label_resets),
            log.resetCount.toString(),
        )
        SummaryRow(stringResource(R.string.tracking_label_battery), battery)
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

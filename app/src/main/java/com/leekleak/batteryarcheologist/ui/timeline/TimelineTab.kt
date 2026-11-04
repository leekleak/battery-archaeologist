package com.leekleak.batteryarcheologist.ui.timeline

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.leekleak.batteryarcheologist.R
import com.leekleak.batteryarcheologist.data.ReportData
import com.leekleak.batteryarcheologist.data.TimelineFilter
import com.leekleak.batteryarcheologist.ui.components.SectionCard

/**
 * Timeline tab.
 *
 * A simple vertical layout: the summary and the chart scroll in one list, and
 * the cursor readout is pinned below it as an ordinary sibling. The chart only
 * claims horizontal drags for its inspection cursor, so vertical drags scroll
 * the list. The list keeps the scaffold's horizontal and top content padding,
 * which lets rows scroll under the blurred page title; its bottom content
 * padding holds the last row clear of the readout. The readout itself uses the
 * scaffold's bottom padding, so it ends where every other tab's content ends,
 * just above the floating toolbar.
 */
@Composable
fun TimelineTab(
    report: ReportData,
    contentPadding: PaddingValues,
    filter: TimelineFilter,
    filterSheetOpen: Boolean,
    onFilterDismiss: () -> Unit,
    onFilterApply: (TimelineFilter) -> Unit,
    summary: (@Composable () -> Unit)? = null,
) {
    val history = report.history
    if (history == null) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = contentPadding,
        ) {
            item {
                SectionCard(title = stringResource(R.string.timeline_unavailable)) {
                    Text(
                        text = report.historyFailure
                            ?: stringResource(R.string.timeline_unavailable_body),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        return
    }

    val reportEndMs = remember(history) {
        history.summaries.maxOfOrNull { it.endTimeMs }
    }
    val data = remember(history.entries, reportEndMs, filter) {
        TimelineData.build(
            entries = history.entries,
            reportTakenMs = reportEndMs,
            visibleMetrics = if (filter.active) filter.metrics else null,
        )
    }
    var cursorMs by remember(history) { mutableStateOf<Long?>(null) }
    val rawCursor = cursorMs ?: data.lastChangeMs ?: data.range.endMs
    val cursor = data.clampCursor(rawCursor) ?: rawCursor
    val palette = rememberTimelinePalette()

    val layoutDirection = LocalLayoutDirection.current
    val horizontalStart = contentPadding.calculateStartPadding(layoutDirection)
    val horizontalEnd = contentPadding.calculateEndPadding(layoutDirection)

    Column(Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(
                start = horizontalStart,
                top = contentPadding.calculateTopPadding(),
                end = horizontalEnd,
                bottom = 8.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (summary != null) {
                item(key = "timeline_summary") {
                    summary()
                }
            }

            item(key = "timeline_chart") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("parsed_timeline"),
                ) {
                    TimelineScreen(
                        data = data,
                        cursorMs = cursor,
                        onCursorMsChange = {
                            cursorMs = data.clampCursor(it) ?: it
                        },
                    )
                }
            }
        }

        TimelineReadout(
            data = data,
            cursorMs = cursor,
            palette = palette,
            onCursorMsChange = {
                cursorMs = data.clampCursor(it) ?: it
            },
            modifier = Modifier.padding(
                start = horizontalStart,
                end = horizontalEnd,
                bottom = contentPadding.calculateBottomPadding(),
            ),
        )
    }

    if (filterSheetOpen) {
        TimelineFilterSheet(
            availableMetrics = data.availableMetrics,
            initialFilter = filter,
            onDismiss = onFilterDismiss,
            onApply = onFilterApply,
        )
    }
}

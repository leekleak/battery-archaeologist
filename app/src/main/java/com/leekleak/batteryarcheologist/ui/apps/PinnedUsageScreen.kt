package com.leekleak.batteryarcheologist.ui.apps

import android.content.res.Configuration
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularWavyProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.leekleak.batteryarcheologist.R
import com.leekleak.batteryarcheologist.core.continuous.ContinuousAppKey
import com.leekleak.batteryarcheologist.core.continuous.ContinuousCounters
import com.leekleak.batteryarcheologist.core.continuous.ContinuousLog
import com.leekleak.batteryarcheologist.core.continuous.ContinuousRecord
import com.leekleak.batteryarcheologist.core.continuous.ContinuousResetPoint
import com.leekleak.batteryarcheologist.core.continuous.ContinuousSeriesPoint
import com.leekleak.batteryarcheologist.ui.components.AppScaffold
import com.leekleak.batteryarcheologist.ui.components.EmptyState
import com.leekleak.batteryarcheologist.ui.components.FancySectionCard
import com.leekleak.batteryarcheologist.ui.theme.BatteryArcheologistTheme
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong

/** Fixed chart height; the screen scrolls when the legend grows. */
private val CHART_HEIGHT = 260.dp

/** Minimum left gutter reserved for the Y-axis labels. */
private val CHART_LABEL_GUTTER = 56.dp

private val CHART_RIGHT_PADDING = 6.dp
private val CHART_TOP_PADDING = 12.dp
private val CHART_AXIS_HEIGHT = 26.dp
private val CHART_PLOT_CORNER = 10.dp
private val CHART_SERIES_STROKE = 2.5.dp
private val CHART_DOT_RADIUS = 4.dp
private val CHART_GRID_STROKE = 1.dp
private val CHART_RESET_STROKE = 1.25.dp
private val CHART_CURSOR_STROKE = 1.5.dp

private val CHART_TIME_FORMAT: DateTimeFormatter =
    DateTimeFormatter.ofPattern("HH:mm", Locale.getDefault()).withZone(ZoneId.systemDefault())
private val CURSOR_TIME_FORMAT: DateTimeFormatter =
    DateTimeFormatter.ofPattern("HH:mm:ss", Locale.getDefault()).withZone(ZoneId.systemDefault())

/**
 * Full screen that compares the continuous-session power of pinned apps.
 *
 * The page title carries the session subtitle while the body scrolls under the
 * scaffold's title bar, so a long pinned list never pushes the chart off screen.
 * Series values come from the persistent [ContinuousLog] instead of the report
 * snapshot, which keeps multiple UIDs of one package on a single line.
 */
@Composable
fun PinnedUsageScreen(
    log: ContinuousLog?,
    pinnedApps: Set<String>,
    appLabelResolver: AppLabelResolver,
    loading: Boolean,
    error: String?,
    onBack: () -> Unit,
) {
    val fallbackLabels = remember(pinnedApps) {
        pinnedApps.associateWith { fallbackAppName(it) }
    }
    val labelsByPackage by produceState(
        initialValue = fallbackLabels,
        appLabelResolver,
        pinnedApps,
    ) {
        value = fallbackLabels + appLabelResolver.resolve(pinnedApps)
    }

    AppScaffold(
        title = stringResource(R.string.pinned_usage_title),
        modifier = Modifier.testTag("pinned_usage_screen"),
        onBack = onBack,
    ) {
        when {
            log != null -> {
                Text(
                    text = pinnedUsageSubtitle(log),
                    modifier = Modifier.padding(horizontal = 2.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                PinnedUsageContent(
                    log = log,
                    pinnedApps = pinnedApps,
                    labelsByPackage = labelsByPackage,
                )
            }

            loading -> PinnedUsageLoading()

            else -> EmptyState(
                title = stringResource(R.string.reports_load_failed_title),
                body = error ?: stringResource(R.string.pinned_usage_no_data_body),
                icon = painterResource(R.drawable.ic_chart),
            )
        }
    }
}

@Composable
private fun PinnedUsageLoading() {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 48.dp)
            .testTag("pinned_usage_loading"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        CircularWavyProgressIndicator(modifier = Modifier.size(72.dp))
        Text(
            text = stringResource(R.string.viewer_loading),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun pinnedUsageSubtitle(log: ContinuousLog): String {
    val duration = formatSessionDuration(log.durationMs)
    return pluralStringResource(
        R.plurals.pinned_usage_subtitle,
        log.sampleCount,
        duration,
        log.sampleCount,
    )
}

@Composable
private fun formatSessionDuration(durationMs: Long): String {
    val totalMinutes = durationMs.coerceAtLeast(0L) / 60_000L
    val hours = totalMinutes / 60L
    val minutes = totalMinutes % 60L
    return when {
        hours > 0L -> stringResource(
            R.string.pinned_usage_duration_hours,
            hours,
            minutes,
        )

        totalMinutes > 0L -> stringResource(
            R.string.pinned_usage_duration_minutes,
            totalMinutes,
        )

        else -> stringResource(
            R.string.pinned_usage_duration_seconds,
            durationMs.coerceAtLeast(0L) / 1_000L,
        )
    }
}

/**
 * Screen body without title chrome, shared by [PinnedUsageScreen] and previews.
 *
 * It handles the empty states, the cumulative/per-minute switch, the chart, the
 * cursor readout and the toggleable legend. Legend colors follow package-name
 * order, not the current line visibility, so hiding one app never recolors the
 * others.
 */
@Composable
internal fun PinnedUsageContent(
    log: ContinuousLog,
    pinnedApps: Set<String>,
    labelsByPackage: Map<String, String>,
    modifier: Modifier = Modifier,
) {
    val pinnedPackages = remember(pinnedApps, labelsByPackage) {
        pinnedApps.filter { it in labelsByPackage }.toSet()
    }
    val cumulativeSeries = remember(log, pinnedPackages) {
        log.seriesFor(pinnedPackages)
    }
    val orderedPackages = remember(cumulativeSeries, labelsByPackage) {
        cumulativeSeries.keys.sortedBy { labelsByPackage[it] ?: fallbackAppName(it) }
    }
    val labels = remember(orderedPackages, labelsByPackage) {
        orderedPackages.associateWith { labelsByPackage[it] ?: fallbackAppName(it) }
    }
    val palette = rememberPinnedUsagePalette()
    val colors = remember(orderedPackages, palette) {
        orderedPackages.mapIndexed { index, packageName ->
            packageName to palette[index % palette.size]
        }.toMap()
    }
    val totalsByPackage = remember(log) { powerTotalsByPackage(log.totals()) }
    val resetPoints = remember(log) { log.resetPoints() }
    var mode by remember(log) { mutableStateOf(PinnedUsageMode.CUMULATIVE) }
    var hiddenPackages by remember(log) { mutableStateOf<Set<String>>(emptySet()) }
    var cursorFraction by remember(log) { mutableStateOf<Float?>(null) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("pinned_usage_content"),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        when {
            pinnedApps.isEmpty() -> EmptyState(
                title = stringResource(R.string.pinned_usage_empty_title),
                body = stringResource(R.string.pinned_usage_empty_body),
                icon = painterResource(R.drawable.ic_chart),
            )

            cumulativeSeries.isEmpty() -> EmptyState(
                title = stringResource(R.string.pinned_usage_no_data_title),
                body = stringResource(R.string.pinned_usage_no_data_body),
                icon = painterResource(R.drawable.ic_chart),
            )

            else -> {
                val displayedSeries = remember(cumulativeSeries, mode) {
                    seriesForMode(cumulativeSeries, mode)
                }
                val lines = remember(displayedSeries, orderedPackages, labels, colors) {
                    orderedPackages.mapNotNull { packageName ->
                        displayedSeries[packageName]?.let { points ->
                            PinnedUsageLine(
                                packageName = packageName,
                                label = labels.getValue(packageName),
                                color = colors.getValue(packageName),
                                points = points,
                            )
                        }
                    }
                }
                val visibleLines = remember(lines, hiddenPackages) {
                    lines.filter { it.packageName !in hiddenPackages }
                }
                val domainStartMs = remember(log, cumulativeSeries) {
                    val seriesStart = cumulativeSeries.values
                        .mapNotNull { it.firstOrNull()?.timestampMs }
                        .minOrNull()
                    minOf(log.startedAtMs, seriesStart ?: log.startedAtMs)
                }
                val domainEndMs = remember(log, cumulativeSeries) {
                    val seriesEnd = cumulativeSeries.values
                        .mapNotNull { it.lastOrNull()?.timestampMs }
                        .maxOrNull()
                    maxOf(
                        log.lastSampleAtMs ?: log.startedAtMs,
                        seriesEnd ?: log.startedAtMs,
                    )
                }
                val spanMs = (domainEndMs - domainStartMs).coerceAtLeast(1L)
                val cursorMs = cursorFraction?.let { fraction ->
                    domainStartMs + (fraction * spanMs).roundToLong()
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilterChip(
                        selected = mode == PinnedUsageMode.CUMULATIVE,
                        onClick = {
                            mode = PinnedUsageMode.CUMULATIVE
                            cursorFraction = null
                        },
                        label = {
                            Text(stringResource(R.string.pinned_usage_toggle_cumulative))
                        },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("pinned_usage_toggle_cumulative"),
                    )
                    FilterChip(
                        selected = mode == PinnedUsageMode.INTERVAL,
                        onClick = {
                            mode = PinnedUsageMode.INTERVAL
                            cursorFraction = null
                        },
                        label = {
                            Text(stringResource(R.string.pinned_usage_toggle_interval))
                        },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("pinned_usage_toggle_interval"),
                    )
                }

                FancySectionCard(
                    title = stringResource(R.string.pinned_usage_chart_title),
                    subtitle = stringResource(
                        if (mode == PinnedUsageMode.CUMULATIVE) {
                            R.string.pinned_usage_chart_subtitle_cumulative
                        } else {
                            R.string.pinned_usage_chart_subtitle_interval
                        },
                    ),
                ) {
                    PinnedUsageChart(
                        lines = visibleLines,
                        resets = resetPoints,
                        domainStartMs = domainStartMs,
                        domainEndMs = domainEndMs,
                        mode = mode,
                        cursorFraction = cursorFraction,
                        onCursorFractionChange = { cursorFraction = it },
                    )
                    if (resetPoints.isNotEmpty()) {
                        Text(
                            text = stringResource(R.string.pinned_usage_reset_note),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                PinnedUsageCursorReadout(
                    cursorMs = cursorMs,
                    lines = visibleLines,
                    mode = mode,
                )

                FancySectionCard(title = stringResource(R.string.pinned_usage_legend_title)) {
                    orderedPackages.forEach { packageName ->
                        val hidden = packageName in hiddenPackages
                        PinnedUsageLegendRow(
                            packageName = packageName,
                            label = labels.getValue(packageName),
                            color = colors.getValue(packageName),
                            totalMah = totalsByPackage[packageName] ?: 0f,
                            hidden = hidden,
                            onToggle = {
                                hiddenPackages = if (hidden) {
                                    hiddenPackages - packageName
                                } else {
                                    hiddenPackages + packageName
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}

private data class PinnedUsageLine(
    val packageName: String,
    val label: String,
    val color: Color,
    val points: List<ContinuousSeriesPoint>,
)

/**
 * Qualitative series colors. Primary and tertiary follow the active Material
 * theme, while the rest are mid-tone accents chosen to stay legible on both
 * light and dark screen backgrounds.
 */
@Composable
private fun rememberPinnedUsagePalette(): List<Color> {
    val scheme = MaterialTheme.colorScheme
    return remember(scheme) {
        listOf(
            scheme.primary,
            Color(0xFFE8710A),
            Color(0xFF2E9E5B),
            scheme.tertiary,
            Color(0xFFD4457A),
            Color(0xFF008C8C),
            Color(0xFFB58900),
            Color(0xFF7B61C9),
        )
    }
}

@Composable
private fun PinnedUsageCursorReadout(
    cursorMs: Long?,
    lines: List<PinnedUsageLine>,
    mode: PinnedUsageMode,
) {
    if (cursorMs == null) {
        Text(
            text = stringResource(R.string.pinned_usage_cursor_hint),
            modifier = Modifier.padding(horizontal = 4.dp),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        return
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("pinned_usage_readout"),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = stringResource(
                R.string.pinned_usage_cursor_time,
                CURSOR_TIME_FORMAT.format(Instant.ofEpochMilli(cursorMs)),
            ),
            modifier = Modifier.padding(horizontal = 4.dp),
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            lines.forEach { line ->
                val value = valueAt(line.points, cursorMs) ?: return@forEach
                Row(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(line.color),
                    )
                    Text(
                        text = line.label,
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                    )
                    Text(
                        text = if (mode == PinnedUsageMode.CUMULATIVE) {
                            formatMah(value)
                        } else {
                            stringResource(
                                R.string.pinned_usage_rate_value,
                                formatMah(value),
                            )
                        },
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }
}

@Composable
private fun PinnedUsageLegendRow(
    packageName: String,
    label: String,
    color: Color,
    totalMah: Float,
    hidden: Boolean,
    onToggle: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.small)
            .clickable(onClick = onToggle)
            .padding(vertical = 6.dp)
            .alpha(if (hidden) 0.45f else 1f)
            .testTag("pinned_usage_legend_$packageName"),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppIcon(
            packageName = packageName,
            label = label,
            size = 28.dp,
        )
        Text(
            text = label,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Box(
            Modifier
                .size(10.dp)
                .clip(CircleShape)
                .background(color),
        )
        Text(
            text = formatMah(totalMah),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * Multi-line power chart with a drag cursor and dashed reset boundaries.
 *
 * Tap places the cursor, a horizontal drag moves it, and vertical drags are
 * left to the screen scroll container. A single point is drawn as a dot, a flat
 * zero series keeps the scale at one instead of dividing by zero, and labels
 * are drawn inside the canvas so the plot matches the pointer math exactly.
 */
@Composable
private fun PinnedUsageChart(
    lines: List<PinnedUsageLine>,
    resets: List<ContinuousResetPoint>,
    domainStartMs: Long,
    domainEndMs: Long,
    mode: PinnedUsageMode,
    cursorFraction: Float?,
    onCursorFractionChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val dark = scheme.background.luminance() < 0.5f
    val axisColor = scheme.onSurfaceVariant
    val axisStyle = MaterialTheme.typography.labelSmall.copy(
        fontSize = 10.sp,
        color = axisColor,
    )
    val textMeasurer = rememberTextMeasurer()
    val maxY = remember(lines) {
        lines.asSequence()
            .flatMap { it.points.asSequence() }
            .map { it.value }
            .filter { it.isFinite() && it > 0f }
            .maxOrNull()
            ?: 0f
    }
    val axisPattern = if (mode == PinnedUsageMode.CUMULATIVE) {
        R.string.pinned_usage_axis_cumulative
    } else {
        R.string.pinned_usage_axis_interval
    }
    val maxLabelText = stringResource(axisPattern, formatAxisValue(maxY))
    val zeroLabelText = stringResource(axisPattern, "0")
    val startLabelText = remember(domainStartMs) { formatChartTime(domainStartMs) }
    val midLabelText = remember(domainStartMs, domainEndMs) {
        if (domainEndMs > domainStartMs) {
            formatChartTime(domainStartMs + (domainEndMs - domainStartMs) / 2L)
        } else {
            null
        }
    }
    val endLabelText = remember(domainEndMs) { formatChartTime(domainEndMs) }
    val chartDescription = stringResource(R.string.pinned_usage_chart_description)
    val latestOnCursorFractionChange by rememberUpdatedState(onCursorFractionChange)

    val maxLabel = remember(maxLabelText, axisStyle, textMeasurer) {
        textMeasurer.measure(maxLabelText, axisStyle)
    }
    val zeroLabel = remember(zeroLabelText, axisStyle, textMeasurer) {
        textMeasurer.measure(zeroLabelText, axisStyle)
    }
    val startLabel = remember(startLabelText, axisStyle, textMeasurer) {
        textMeasurer.measure(startLabelText, axisStyle)
    }
    val midLabel = remember(midLabelText, axisStyle, textMeasurer) {
        midLabelText?.let { textMeasurer.measure(it, axisStyle) }
    }
    val endLabel = remember(endLabelText, axisStyle, textMeasurer) {
        textMeasurer.measure(endLabelText, axisStyle)
    }
    val density = LocalDensity.current
    val axisGutter = remember(maxLabel, zeroLabel, density) {
        val widest = with(density) {
            maxOf(maxLabel.size.width, zeroLabel.size.width).toDp()
        }
        maxOf(CHART_LABEL_GUTTER, widest + 8.dp)
    }
    val hasSpan = domainEndMs > domainStartMs

    val plotBackground = scheme.surfaceContainerLow
    val gridColor = scheme.onSurface.copy(alpha = if (dark) 0.18f else 0.10f)
    val baselineColor = scheme.onSurface.copy(alpha = if (dark) 0.32f else 0.20f)
    val resetColor = scheme.error.copy(alpha = 0.70f)
    val cursorColor = scheme.onSurface.copy(alpha = 0.78f)
    val scaleMax = if (maxY > 0f) maxY else 1f

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(CHART_HEIGHT)
            .testTag("pinned_usage_chart")
            .semantics { contentDescription = chartDescription },
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(lines, domainStartMs, domainEndMs, axisGutter) {
                    val gutter = axisGutter.toPx()
                    val rightPadding = CHART_RIGHT_PADDING.toPx()
                    fun fractionAt(x: Float): Float {
                        val plotWidth = size.width - gutter - rightPadding
                        if (plotWidth <= 1f) return 0.5f
                        return ((x - gutter) / plotWidth).coerceIn(0f, 1f)
                    }

                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        if (down.position.x < gutter) return@awaitEachGesture

                        val startX = down.position.x
                        val startY = down.position.y
                        var horizontal = false
                        var vertical = false

                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes
                                .firstOrNull { it.id == down.id }
                                ?: break
                            val dx = abs(change.position.x - startX)
                            val dy = abs(change.position.y - startY)

                            if (!change.pressed) {
                                // A tap places the cursor; a scroll never does.
                                if (!horizontal && !vertical &&
                                    dx <= viewConfiguration.touchSlop &&
                                    dy <= viewConfiguration.touchSlop
                                ) {
                                    latestOnCursorFractionChange(
                                        fractionAt(change.position.x),
                                    )
                                }
                                break
                            }

                            if (!horizontal && !vertical) {
                                when {
                                    dx > viewConfiguration.touchSlop && dx > dy ->
                                        horizontal = true

                                    dy > viewConfiguration.touchSlop && dy > dx ->
                                        vertical = true
                                }
                            }

                            if (horizontal) {
                                change.consume()
                                latestOnCursorFractionChange(
                                    fractionAt(change.position.x),
                                )
                            }
                        }
                    }
                },
        ) {
            val plotLeft = axisGutter.toPx()
            val plotRight = size.width - CHART_RIGHT_PADDING.toPx()
            val plotTop = CHART_TOP_PADDING.toPx()
            val plotBottom = size.height - CHART_AXIS_HEIGHT.toPx()
            val plotWidth = (plotRight - plotLeft).coerceAtLeast(1f)
            val plotHeight = (plotBottom - plotTop).coerceAtLeast(1f)

            fun xFor(timestampMs: Long): Float {
                if (domainEndMs <= domainStartMs) return plotLeft + plotWidth / 2f
                val fraction = (timestampMs - domainStartMs).toFloat() /
                    (domainEndMs - domainStartMs).toFloat()
                return plotLeft + fraction.coerceIn(0f, 1f) * plotWidth
            }

            fun yFor(value: Float): Float =
                plotBottom - (value.coerceIn(0f, scaleMax) / scaleMax) * plotHeight

            drawRoundRect(
                color = plotBackground,
                topLeft = Offset(plotLeft, plotTop),
                size = Size(plotWidth, plotHeight),
                cornerRadius = CornerRadius(CHART_PLOT_CORNER.toPx()),
            )

            // Horizontal grid: zero, middle and the top of the scale.
            for (index in 0..2) {
                val y = plotBottom - (index / 2f) * plotHeight
                drawLine(
                    color = if (index == 0) baselineColor else gridColor,
                    start = Offset(plotLeft, y),
                    end = Offset(plotRight, y),
                    strokeWidth = CHART_GRID_STROKE.toPx(),
                )
            }

            // Vertical guides under the start, middle and end time labels.
            for (index in 0..2) {
                val x = plotLeft + (index / 2f) * plotWidth
                drawLine(
                    color = gridColor,
                    start = Offset(x, plotTop),
                    end = Offset(x, plotBottom),
                    strokeWidth = CHART_GRID_STROKE.toPx(),
                )
            }

            for (line in lines) {
                val points = line.points
                if (points.isEmpty()) continue
                if (points.size == 1) {
                    val point = points.first()
                    drawCircle(
                        color = line.color,
                        radius = CHART_DOT_RADIUS.toPx(),
                        center = Offset(xFor(point.timestampMs), yFor(point.value)),
                    )
                } else {
                    val path = Path()
                    points.forEachIndexed { index, point ->
                        val x = xFor(point.timestampMs)
                        val y = yFor(point.value)
                        if (index == 0) {
                            path.moveTo(x, y)
                        } else {
                            path.lineTo(x, y)
                        }
                    }
                    drawPath(
                        path = path,
                        color = line.color,
                        style = Stroke(
                            width = CHART_SERIES_STROKE.toPx(),
                            cap = StrokeCap.Round,
                            join = StrokeJoin.Round,
                        ),
                    )
                }
            }

            if (domainEndMs > domainStartMs) {
                val dash = PathEffect.dashPathEffect(
                    floatArrayOf(6.dp.toPx(), 4.dp.toPx()),
                )
                for (reset in resets) {
                    if (reset.timestampMs !in domainStartMs..domainEndMs) continue
                    val x = xFor(reset.timestampMs)
                    drawLine(
                        color = resetColor,
                        start = Offset(x, plotTop),
                        end = Offset(x, plotBottom),
                        strokeWidth = CHART_RESET_STROKE.toPx(),
                        pathEffect = dash,
                    )
                }
            }

            cursorFraction?.let { fraction ->
                val x = plotLeft + fraction.coerceIn(0f, 1f) * plotWidth
                drawLine(
                    color = cursorColor,
                    start = Offset(x, plotTop),
                    end = Offset(x, plotBottom),
                    strokeWidth = CHART_CURSOR_STROKE.toPx(),
                )
                drawCircle(
                    color = cursorColor,
                    radius = 3.dp.toPx(),
                    center = Offset(x, plotTop),
                )
            }

            drawText(
                textLayoutResult = maxLabel,
                topLeft = Offset(
                    x = 0f,
                    y = (plotTop - maxLabel.size.height / 2f).coerceAtLeast(0f),
                ),
            )
            drawText(
                textLayoutResult = zeroLabel,
                topLeft = Offset(
                    x = 0f,
                    y = (plotBottom - zeroLabel.size.height / 2f)
                        .coerceIn(0f, size.height - zeroLabel.size.height),
                ),
            )

            val axisLabelTop = plotBottom + 5.dp.toPx()
            if (!hasSpan) {
                val maxLeft = (plotRight - startLabel.size.width).coerceAtLeast(plotLeft)
                val left = (plotLeft + (plotWidth - startLabel.size.width) / 2f)
                    .coerceIn(plotLeft, maxLeft)
                drawText(
                    textLayoutResult = startLabel,
                    topLeft = Offset(left, axisLabelTop),
                )
            } else {
                drawText(
                    textLayoutResult = startLabel,
                    topLeft = Offset(plotLeft, axisLabelTop),
                )
                midLabel?.let { label ->
                    val maxLeft = (plotRight - label.size.width).coerceAtLeast(plotLeft)
                    val left = (plotLeft + (plotWidth - label.size.width) / 2f)
                        .coerceIn(plotLeft, maxLeft)
                    drawText(
                        textLayoutResult = label,
                        topLeft = Offset(left, axisLabelTop),
                    )
                }
                drawText(
                    textLayoutResult = endLabel,
                    topLeft = Offset(
                        x = (plotRight - endLabel.size.width).coerceAtLeast(plotLeft),
                        y = axisLabelTop,
                    ),
                )
            }
        }
    }
}

/** Compact axis label: whole numbers above ten, then one or two decimals. */
private fun formatAxisValue(value: Float): String {
    if (!value.isFinite() || value <= 0f) return "0"
    return when {
        value >= 10f -> String.format(Locale.US, "%.0f", value)
        value >= 1f -> String.format(Locale.US, "%.1f", value)
        else -> String.format(Locale.US, "%.2f", value)
    }
}

private fun formatChartTime(timestampMs: Long): String =
    CHART_TIME_FORMAT.format(Instant.ofEpochMilli(timestampMs))

/** Deterministic fixture used by the chart previews. */
private fun previewContinuousLog(): ContinuousLog {
    val start = 1_760_000_000_000L
    val video = ContinuousAppKey(10123, "com.example.video")
    val music = ContinuousAppKey(10124, "com.example.music")

    fun record(
        timestampMs: Long,
        videoPower: Float,
        musicPower: Float,
        reset: Boolean = false,
    ): ContinuousRecord = ContinuousRecord(
        timestampMs = timestampMs,
        batteryLevel = 80,
        charging = false,
        resetDetected = reset,
        appCounters = mapOf(
            video to ContinuousCounters(powerMah = videoPower),
            music to ContinuousCounters(powerMah = musicPower),
        ),
    )

    return ContinuousLog(
        startedAtMs = start,
        endedAtMs = start + 240_000L,
        intervalMs = 60_000L,
        records = listOf(
            record(start, 2f, 1f),
            record(start + 60_000L, 5f, 2f),
            record(start + 120_000L, 9f, 3f),
            record(start + 180_000L, 14f, 4f, reset = true),
            record(start + 240_000L, 18f, 6f),
        ),
    )
}

@Preview(name = "Pinned usage light", showBackground = true, widthDp = 411, heightDp = 860)
@Composable
private fun PinnedUsageContentLightPreview() {
    BatteryArcheologistTheme {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background,
        ) {
            PinnedUsageContent(
                log = previewContinuousLog(),
                pinnedApps = setOf("com.example.video", "com.example.music"),
                labelsByPackage = mapOf(
                    "com.example.video" to "Example Video",
                    "com.example.music" to "Example Music",
                ),
                modifier = Modifier.padding(16.dp),
            )
        }
    }
}

@Preview(
    name = "Pinned usage dark",
    showBackground = true,
    widthDp = 411,
    heightDp = 860,
    uiMode = Configuration.UI_MODE_NIGHT_YES,
)
@Composable
private fun PinnedUsageContentDarkPreview() {
    BatteryArcheologistTheme {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background,
        ) {
            PinnedUsageContent(
                log = previewContinuousLog(),
                pinnedApps = setOf("com.example.video", "com.example.music"),
                labelsByPackage = mapOf(
                    "com.example.video" to "Example Video",
                    "com.example.music" to "Example Music",
                ),
                modifier = Modifier.padding(16.dp),
            )
        }
    }
}

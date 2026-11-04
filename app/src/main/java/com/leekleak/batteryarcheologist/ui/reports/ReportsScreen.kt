package com.leekleak.batteryarcheologist.ui.reports

import android.content.res.Configuration
import androidx.annotation.DrawableRes
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularWavyProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.leekleak.batteryarcheologist.R
import com.leekleak.batteryarcheologist.core.model.ShizukuState
import com.leekleak.batteryarcheologist.data.SavedReport
import com.leekleak.batteryarcheologist.data.SavedReportKind
import com.leekleak.batteryarcheologist.data.TrackingSummary
import com.leekleak.batteryarcheologist.tracking.TrackingStatus
import com.leekleak.batteryarcheologist.ui.components.AppScaffold
import com.leekleak.batteryarcheologist.ui.components.CategoryTitle
import com.leekleak.batteryarcheologist.ui.components.EmptyState
import com.leekleak.batteryarcheologist.ui.components.FancyBottomSheet
import com.leekleak.batteryarcheologist.ui.components.FancyDialog
import com.leekleak.batteryarcheologist.ui.components.FancySheetHeader
import com.leekleak.batteryarcheologist.ui.components.SummaryRow
import com.leekleak.batteryarcheologist.ui.components.formatBytes
import com.leekleak.batteryarcheologist.ui.components.formatTimestamp
import com.leekleak.batteryarcheologist.ui.components.reportSourceLabel
import com.leekleak.batteryarcheologist.ui.state.AppUiState
import com.leekleak.batteryarcheologist.ui.state.CaptureStatus
import com.leekleak.batteryarcheologist.ui.state.ResetStatus
import com.leekleak.batteryarcheologist.ui.theme.BatteryArcheologistTheme
import com.leekleak.batteryarcheologist.ui.theme.googleSans
import java.time.Duration
import java.time.Instant

/** Diameter of the capture hero's rounded shape. */
private val HERO_SIZE = 164.dp

/** Diameter of the soft glow painted behind the capture hero. */
private val HERO_GLOW_SIZE = 264.dp

/**
 * Reports home: the navigation root.
 *
 * Capture is the one primary action, presented as a centered hero. Import and
 * the destructive system-stats reset share a single compact row so they never
 * compete with capture, and every saved report is one slim, tappable row whose
 * raw/share/delete actions live behind a single overflow affordance.
 */
@Composable
fun ReportsHomeScreen(
    state: AppUiState,
    onNewReport: () -> Unit,
    onImport: () -> Unit,
    onSetupShizuku: () -> Unit,
    onOpenReport: (String) -> Unit,
    onViewRaw: (String?) -> Unit,
    onShare: (String) -> Unit,
    onDelete: (String) -> Unit,
    onReset: () -> Unit,
    onDismissRaw: () -> Unit,
    onStartTracking: () -> Unit,
    onStopTracking: () -> Unit,
    onResumeTracking: () -> Unit,
    onOpenTrackingReport: (String) -> Unit,
) {
    var pendingDelete by remember { mutableStateOf<SavedReport?>(null) }
    var actionsTarget by remember { mutableStateOf<SavedReport?>(null) }
    var showResetDialog by remember { mutableStateOf(false) }
    val tracking = state.tracking

    AppScaffold(
        title = stringResource(R.string.reports_home_title),
        scrollState = null,
        bottomBar = null,
    ) { contentPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .testTag("reports_home"),
            contentPadding = contentPadding,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item(key = "capture_hero") {
                CaptureHero(
                    captureStatus = state.captureStatus,
                    enabled = !state.isBusy,
                    onNewReport = onNewReport,
                )
            }

            // Directly under the hero: when capture is blocked this explains why
            // before the user taps it.
            if (state.shizukuState !is ShizukuState.Ready) {
                item(key = "shizuku_banner") {
                    ShizukuRow(
                        state = state.shizukuState,
                        installed = state.shizukuInstalled,
                        onSetupShizuku = onSetupShizuku,
                    )
                }
            }

            item(key = "actions") {
                ReportActions(
                    captureStatus = state.captureStatus,
                    resetStatus = state.resetStatus,
                    enabled = !state.isBusy,
                    onImport = onImport,
                    onReset = { showResetDialog = true },
                )
            }

            item(key = "tracking_card") {
                TrackingCard(
                    tracking = tracking,
                    startEnabled = state.captureStatus !is CaptureStatus.Running &&
                        state.resetStatus !is ResetStatus.Running &&
                        !state.reportLoading,
                    onStart = onStartTracking,
                    onStop = onStopTracking,
                    onResume = onResumeTracking,
                    onViewReport = onOpenTrackingReport,
                )
            }

            item(key = "saved_reports_header") {
                SavedReportsHeader()
            }

            if (state.savedReports.isEmpty()) {
                item(key = "saved_reports_empty") {
                    EmptyState(
                        title = stringResource(R.string.reports_no_saved_title),
                        body = stringResource(R.string.reports_no_saved_body),
                        icon = painterResource(R.drawable.description),
                    )
                }
            } else {
                items(
                    items = state.savedReports,
                    key = { it.name },
                ) { saved ->
                    SavedReportCard(
                        saved = saved,
                        tracking = tracking,
                        modifier = Modifier.animateItem(),
                        onOpen = { onOpenReport(saved.name) },
                        onActions = { actionsTarget = saved },
                    )
                }
            }

            val latest = state.report
            if (latest != null && latest.savedName == null) {
                item(key = "latest_capture") {
                    LatestCaptureRow(onViewRaw = { onViewRaw(null) })
                }
            }
        }

        actionsTarget?.let { saved ->
            ReportActionsSheet(
                saved = saved,
                tracking = tracking,
                onDismiss = { actionsTarget = null },
                onViewRaw = {
                    actionsTarget = null
                    onViewRaw(saved.name)
                },
                onShare = {
                    actionsTarget = null
                    onShare(saved.name)
                },
                onDelete = {
                    actionsTarget = null
                    pendingDelete = saved
                },
            )
        }

        state.rawSheet?.let { sheet ->
            RawReportSheet(
                rawText = sheet.raw,
                savedName = sheet.name,
                sizeBytes = sheet.sizeBytes,
                source = sheet.source,
                onShare = sheet.name?.let { name -> { onShare(name) } },
                onDismiss = onDismissRaw,
            )
        }

        if (showResetDialog) {
            FancyDialog(
                onDismissRequest = { showResetDialog = false },
                title = stringResource(R.string.reports_reset_dialog_title),
                icon = painterResource(R.drawable.reset_wrench),
                modifier = Modifier.testTag("reset_dialog"),
                dismissLabel = stringResource(R.string.action_cancel),
                dismissModifier = Modifier.testTag("btn_reset_cancel"),
                actionButton = {
                    Button(
                        onClick = {
                            showResetDialog = false
                            onReset()
                        },
                        modifier = Modifier.testTag("btn_reset_confirm"),
                    ) {
                        Text(stringResource(R.string.action_reset_stats))
                    }
                },
            ) {
                Text(
                    text = stringResource(R.string.reports_reset_dialog_body),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        pendingDelete?.let { saved ->
            FancyDialog(
                onDismissRequest = { pendingDelete = null },
                title = stringResource(R.string.reports_delete_title),
                icon = painterResource(R.drawable.delete),
                dismissLabel = stringResource(R.string.action_cancel),
                dismissModifier = Modifier.testTag("btn_delete_cancel"),
                actionButton = {
                    TextButton(
                        onClick = {
                            pendingDelete = null
                            onDelete(saved.name)
                        },
                        modifier = Modifier.testTag("btn_delete_confirm"),
                    ) {
                        Text(
                            text = stringResource(R.string.action_delete),
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                },
            ) {
                Text(
                    text = stringResource(
                        R.string.reports_delete_body,
                        saved.originalName ?: saved.name,
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/**
 * The single primary action: a large centered shape with a glow behind it, the
 * label underneath, and a press-scale plus haptics borrowed from Traffic Light's
 * overview hero. While a capture runs the icon becomes a wavy progress ring.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun CaptureHero(
    captureStatus: CaptureStatus,
    enabled: Boolean,
    onNewReport: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val haptic = LocalHapticFeedback.current
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.96f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy),
        label = "captureHeroScale",
    )
    val running = captureStatus as? CaptureStatus.Running
    val capturing = running != null && !running.importing
    val label = stringResource(
        if (capturing) R.string.action_capturing else R.string.action_new_report,
    )
    val labelFont = remember { googleSans(weight = 600f) }
    val glow = MaterialTheme.colorScheme.primaryContainer

    LaunchedEffect(interactionSource) {
        interactionSource.interactions.collect { interaction ->
            when (interaction) {
                is PressInteraction.Press ->
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)

                is PressInteraction.Release, is PressInteraction.Cancel ->
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                onClick = onNewReport,
            )
            .testTag("btn_capture")
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .padding(top = 8.dp, bottom = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(contentAlignment = Alignment.Center) {
            Box(
                modifier = Modifier
                    .size(HERO_GLOW_SIZE)
                    .drawBehind {
                        drawCircle(
                            brush = Brush.radialGradient(
                                colors = listOf(glow, Color.Transparent),
                                center = center,
                                radius = size.minDimension / 2f,
                            ),
                        )
                    },
            )
            Box(
                modifier = Modifier
                    .size(HERO_SIZE)
                    .clip(MaterialShapes.Cookie12Sided.toShape())
                    .background(MaterialTheme.colorScheme.primary),
                contentAlignment = Alignment.Center,
            ) {
                if (capturing) {
                    CircularWavyProgressIndicator(
                        modifier = Modifier.size(56.dp),
                        color = MaterialTheme.colorScheme.onPrimary,
                    )
                } else {
                    Icon(
                        painter = painterResource(R.drawable.add),
                        contentDescription = null,
                        modifier = Modifier.size(60.dp),
                        tint = MaterialTheme.colorScheme.onPrimary,
                    )
                }
            }
        }
        Text(
            text = label,
            modifier = Modifier.padding(top = 10.dp),
            fontFamily = labelFont,
            fontSize = 24.sp,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

/** One-line Shizuku status with the single setup action for every non-ready state. */
@Composable
private fun ShizukuRow(
    state: ShizukuState,
    installed: Boolean,
    onSetupShizuku: () -> Unit,
) {
    val status = stringResource(
        when {
            state is ShizukuState.Unknown -> R.string.reports_shizuku_checking
            state is ShizukuState.PermissionDenied -> R.string.reports_shizuku_permission
            installed -> R.string.reports_shizuku_not_running
            else -> R.string.reports_shizuku_not_installed
        },
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                color = MaterialTheme.colorScheme.surfaceContainer,
                shape = MaterialTheme.shapes.medium,
            )
            .padding(start = 14.dp, end = 4.dp)
            .testTag("shizuku_banner"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            painter = painterResource(R.drawable.shield),
            contentDescription = null,
            modifier = Modifier.size(18.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = status,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
        )
        TextButton(
            onClick = onSetupShizuku,
            modifier = Modifier.testTag("btn_setup_shizuku"),
        ) {
            Text(stringResource(R.string.action_setup))
        }
    }
}

/** Import and system-stats reset, sharing one compact row below the hero. */
@Composable
private fun ReportActions(
    captureStatus: CaptureStatus,
    resetStatus: ResetStatus,
    enabled: Boolean,
    onImport: () -> Unit,
    onReset: () -> Unit,
) {
    val running = captureStatus as? CaptureStatus.Running

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        FilledTonalButton(
            onClick = onImport,
            enabled = enabled,
            modifier = Modifier
                .weight(1f)
                .height(48.dp)
                .testTag("btn_import_report"),
            shape = MaterialTheme.shapes.large,
            contentPadding = PaddingValues(horizontal = 12.dp),
        ) {
            Icon(
                painter = painterResource(R.drawable.description),
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = stringResource(
                    if (running?.importing == true) {
                        R.string.action_importing
                    } else {
                        R.string.action_import_report
                    },
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        OutlinedButton(
            onClick = onReset,
            enabled = enabled,
            modifier = Modifier
                .weight(1f)
                .height(48.dp)
                .testTag("btn_reset_battery_stats"),
            shape = MaterialTheme.shapes.large,
            contentPadding = PaddingValues(horizontal = 12.dp),
        ) {
            Icon(
                painter = painterResource(R.drawable.reset_wrench),
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = stringResource(
                    if (resetStatus is ResetStatus.Running) {
                        R.string.action_resetting
                    } else {
                        R.string.action_reset_stats
                    },
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * Continuous tracking card.
 *
 * It owns every tracking state that affects the home: idle, starting,
 * stopping, running, interrupted and failed. It sits under the capture actions
 * so a long-running session is visible without competing with capture.
 */
@Composable
private fun TrackingCard(
    tracking: TrackingStatus,
    startEnabled: Boolean,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onResume: () -> Unit,
    onViewReport: (String) -> Unit,
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("tracking_card"),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
        ),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            when (tracking) {
                TrackingStatus.Idle -> {
                    TrackingHeader()
                    TrackingBody(stringResource(R.string.tracking_card_idle_body))
                    TrackingStartButton(
                        label = stringResource(R.string.tracking_action_start),
                        enabled = startEnabled,
                        onClick = onStart,
                    )
                }

                is TrackingStatus.Starting -> {
                    TrackingHeader()
                    TrackingProgressRow(stringResource(R.string.tracking_status_starting))
                    TrackingStartButton(
                        label = stringResource(R.string.tracking_action_start),
                        enabled = false,
                        onClick = onStart,
                    )
                }

                is TrackingStatus.Active -> {
                    TrackingHeader(live = true)
                    SummaryRow(
                        stringResource(R.string.tracking_label_elapsed),
                        formatTrackingDuration(
                            Duration.between(tracking.startedAt, Instant.now()).toMillis(),
                        ),
                    )
                    SummaryRow(
                        stringResource(R.string.tracking_label_samples),
                        tracking.sampleCount.toString(),
                    )
                    SummaryRow(
                        stringResource(R.string.tracking_label_resets),
                        tracking.resetCount.toString(),
                    )
                    SummaryRow(
                        stringResource(R.string.tracking_label_battery),
                        tracking.batteryLevel?.let { level ->
                            stringResource(R.string.tracking_battery_percent, level)
                        } ?: stringResource(R.string.label_unknown),
                    )
                    SummaryRow(
                        stringResource(R.string.tracking_label_last_sample),
                        formatTimestamp(
                            tracking.lastSampleAt,
                            stringResource(R.string.label_unknown_time),
                        ),
                    )
                    tracking.lastError?.let { message -> TrackingLastError(message) }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilledTonalButton(
                            onClick = { onViewReport(tracking.sessionName) },
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("btn_view_tracking"),
                            shape = MaterialTheme.shapes.large,
                            contentPadding = PaddingValues(horizontal = 12.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.tracking_action_view_live_report),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        OutlinedButton(
                            onClick = onStop,
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("btn_stop_tracking"),
                            shape = MaterialTheme.shapes.large,
                        ) {
                            Text(stringResource(R.string.tracking_action_stop))
                        }
                    }
                }

                is TrackingStatus.Stopping -> {
                    TrackingHeader()
                    TrackingProgressRow(stringResource(R.string.tracking_status_stopping))
                    OutlinedButton(
                        onClick = onStop,
                        enabled = false,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("btn_stop_tracking"),
                        shape = MaterialTheme.shapes.large,
                    ) {
                        Text(stringResource(R.string.tracking_action_stop))
                    }
                }

                is TrackingStatus.Interrupted -> {
                    Text(
                        text = stringResource(R.string.tracking_interrupted_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    TrackingBody(stringResource(R.string.tracking_interrupted_body))
                    SummaryRow(
                        stringResource(R.string.tracking_label_last_sample),
                        formatTimestamp(
                            tracking.lastSampleAt,
                            stringResource(R.string.label_unknown_time),
                        ),
                    )
                    SummaryRow(
                        stringResource(R.string.tracking_label_samples),
                        tracking.sampleCount.toString(),
                    )
                    SummaryRow(
                        stringResource(R.string.tracking_label_resets),
                        tracking.resetCount.toString(),
                    )
                    SummaryRow(
                        stringResource(R.string.tracking_label_battery),
                        tracking.batteryLevel?.let { level ->
                            stringResource(R.string.tracking_battery_percent, level)
                        } ?: stringResource(R.string.label_unknown),
                    )
                    tracking.lastError?.let { message -> TrackingLastError(message) }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilledTonalButton(
                            onClick = onResume,
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("btn_resume_tracking"),
                            shape = MaterialTheme.shapes.large,
                        ) {
                            Text(stringResource(R.string.tracking_action_resume))
                        }
                        OutlinedButton(
                            onClick = onStop,
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("btn_finish_tracking"),
                            shape = MaterialTheme.shapes.large,
                        ) {
                            Text(stringResource(R.string.tracking_action_finish))
                        }
                    }
                    TextButton(
                        onClick = { onViewReport(tracking.sessionName) },
                        modifier = Modifier
                            .align(Alignment.End)
                            .testTag("btn_view_tracking"),
                    ) {
                        Text(stringResource(R.string.tracking_action_view_report))
                    }
                }

                is TrackingStatus.Failed -> {
                    TrackingHeader()
                    Text(
                        text = tracking.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                    TrackingStartButton(
                        label = stringResource(R.string.tracking_action_retry),
                        enabled = startEnabled,
                        onClick = onStart,
                    )
                }
            }
        }
    }
}

/** Card heading, with the tonal live badge when a session is sampling. */
@Composable
private fun TrackingHeader(live: Boolean = false) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = stringResource(R.string.tracking_card_title),
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )
        if (live) {
            TrackingLiveBadge()
        }
    }
}

/** Small dot + "Live" pill; a static indicator keeps the card cheap to recompose. */
@Composable
private fun TrackingLiveBadge() {
    Row(
        modifier = Modifier
            .clip(MaterialTheme.shapes.small)
            .background(MaterialTheme.colorScheme.primaryContainer)
            .padding(horizontal = 8.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primary),
        )
        Text(
            text = stringResource(R.string.tracking_status_live),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onPrimaryContainer,
        )
    }
}

@Composable
private fun TrackingBody(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun TrackingLastError(message: String) {
    Text(
        text = stringResource(R.string.tracking_last_error_value, message),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.error,
    )
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun TrackingProgressRow(text: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        CircularWavyProgressIndicator(modifier = Modifier.size(20.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun TrackingStartButton(
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    FilledTonalButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier
            .fillMaxWidth()
            .height(48.dp)
            .testTag("btn_start_tracking"),
        shape = MaterialTheme.shapes.large,
    ) {
        Text(label)
    }
}

/** Compact elapsed time ("3h 12m") used by tracking rows and summary cards. */
@Composable
internal fun formatTrackingDuration(durationMs: Long): String {
    val totalMinutes = (durationMs / 60_000L).coerceAtLeast(0L)
    return when {
        totalMinutes >= 60L -> stringResource(
            R.string.tracking_duration_hours_minutes,
            totalMinutes / 60L,
            totalMinutes % 60L,
        )
        totalMinutes >= 1L -> stringResource(R.string.tracking_duration_minutes, totalMinutes)
        else -> stringResource(
            R.string.tracking_duration_seconds,
            (durationMs / 1_000L).coerceAtLeast(0L),
        )
    }
}

/** Plain section heading so the list starts immediately instead of after extra chrome. */
@Composable
private fun SavedReportsHeader() {
    CategoryTitle(
        text = stringResource(R.string.reports_saved_title),
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 4.dp, end = 4.dp, top = 16.dp)
            .testTag("saved_reports_header"),
    )
}

/** One saved report: the card opens it, the overflow exposes its raw text and share/delete. */
@Composable
private fun SavedReportCard(
    saved: SavedReport,
    tracking: TrackingStatus,
    onOpen: () -> Unit,
    onActions: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        onClick = onOpen,
        modifier = modifier
            .fillMaxWidth()
            .testTag("saved_report_${saved.name}"),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = saved.originalName ?: saved.name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = savedReportSubtitle(saved, tracking),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(
                onClick = onActions,
                modifier = Modifier.testTag("btn_more_${saved.name}"),
            ) {
                Icon(
                    painter = painterResource(R.drawable.more_vert),
                    contentDescription = stringResource(R.string.action_report_actions),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/**
 * Actions for one saved report. A bottom sheet instead of a popup menu keeps the
 * actions labeled and matches the app's other fancy sheets.
 *
 * An active continuous session can be opened or inspected raw, but sharing and
 * deleting are hidden until the user stops it.
 */
@Composable
private fun ReportActionsSheet(
    saved: SavedReport,
    tracking: TrackingStatus,
    onDismiss: () -> Unit,
    onViewRaw: () -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit,
) {
    val activeSession = saved.isOngoingSession(tracking)

    FancyBottomSheet(onDismissRequest = onDismiss) {
        FancySheetHeader(
            title = saved.originalName ?: saved.name,
            subtitle = savedReportSubtitle(saved, tracking),
            modifier = Modifier.testTag("report_actions_sheet"),
        )
        ReportActionRow(
            icon = R.drawable.description,
            label = stringResource(R.string.action_view_raw),
            testTag = "btn_view_raw_${saved.name}",
            onClick = onViewRaw,
        )
        if (activeSession) {
            Text(
                text = stringResource(R.string.tracking_session_actions_locked),
                modifier = Modifier.testTag("tracking_actions_locked"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            ReportActionRow(
                icon = R.drawable.share,
                label = stringResource(R.string.action_share),
                testTag = "btn_share_${saved.name}",
                onClick = onShare,
            )
            ReportActionRow(
                icon = R.drawable.delete,
                label = stringResource(R.string.action_delete),
                testTag = "btn_delete_${saved.name}",
                onClick = onDelete,
                destructive = true,
            )
        }
    }
}

/** Labeled, full-width action row used by [ReportActionsSheet]. */
@Composable
private fun ReportActionRow(
    @DrawableRes icon: Int,
    label: String,
    testTag: String,
    onClick: () -> Unit,
    destructive: Boolean = false,
) {
    val contentColor = if (destructive) {
        MaterialTheme.colorScheme.error
    } else {
        MaterialTheme.colorScheme.onSurface
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .clickable(onClick = onClick)
            .testTag(testTag)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            painter = painterResource(icon),
            contentDescription = null,
            modifier = Modifier.size(22.dp),
            tint = contentColor,
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            color = contentColor,
        )
    }
}

/** Explains why the newest capture is not in the saved list but keeps it inspectable. */
@Composable
private fun LatestCaptureRow(onViewRaw: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                color = MaterialTheme.colorScheme.surfaceContainer,
                shape = MaterialTheme.shapes.medium,
            )
            .padding(start = 14.dp, end = 4.dp)
            .testTag("latest_capture"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            painter = painterResource(R.drawable.info),
            contentDescription = null,
            modifier = Modifier.size(18.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = stringResource(R.string.reports_latest_capture_inline),
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        TextButton(
            onClick = onViewRaw,
            modifier = Modifier.testTag("btn_view_raw_latest"),
        ) {
            Text(stringResource(R.string.action_view_raw))
        }
    }
}

/** Shared meta line for the report row and the actions sheet header. */
@Composable
private fun savedReportSubtitle(saved: SavedReport, tracking: TrackingStatus): String {
    val summary = saved.tracking
    if (saved.kind == SavedReportKind.CONTINUOUS && summary != null) {
        return continuousSavedReportSubtitle(saved, summary, tracking)
    }
    return stringResource(
        R.string.reports_saved_subtitle,
        formatTimestamp(
            saved.capturedAt,
            stringResource(R.string.label_unknown_time),
        ),
        reportSourceLabel(saved.source),
        formatBytes(saved.sizeBytes),
    )
}

/**
 * Subtitle for a continuous session row: the live duration and counters while
 * it samples, a last-sample line when it is stale, and the final totals once
 * it has been finished.
 */
@Composable
private fun continuousSavedReportSubtitle(
    saved: SavedReport,
    summary: TrackingSummary,
    status: TrackingStatus,
): String {
    val live = status is TrackingStatus.Active && status.sessionName == saved.name
    val samples = pluralStringResource(
        R.plurals.tracking_sample_count,
        summary.sampleCount,
        summary.sampleCount,
    )
    val resets = pluralStringResource(
        R.plurals.tracking_reset_count,
        summary.resetCount,
        summary.resetCount,
    )
    return when {
        live -> stringResource(
            R.string.tracking_row_live,
            formatTrackingDuration(
                Duration.between(summary.startedAt, Instant.now()).toMillis(),
            ),
            samples,
            resets,
        )

        summary.active -> stringResource(
            R.string.tracking_row_interrupted,
            formatTimestamp(
                summary.lastSampleAt ?: summary.startedAt,
                stringResource(R.string.label_unknown_time),
            ),
        )

        else -> {
            val end = summary.endedAt ?: summary.lastSampleAt ?: summary.startedAt
            stringResource(
                R.string.tracking_row_finished,
                formatTrackingDuration(Duration.between(summary.startedAt, end).toMillis()),
                samples,
                resets,
            )
        }
    }
}

/** True while a session is still open, whether or not the service is sampling. */
private fun SavedReport.isOngoingSession(status: TrackingStatus): Boolean {
    if (tracking?.active == true) return true
    return when (status) {
        is TrackingStatus.Active -> status.sessionName == name
        is TrackingStatus.Starting -> status.sessionName == name
        is TrackingStatus.Stopping -> status.sessionName == name
        is TrackingStatus.Interrupted -> status.sessionName == name
        else -> false
    }
}

private fun previewSavedReports(): List<SavedReport> = listOf(
    SavedReport(
        name = "20261024-232055-quick.txt",
        capturedAt = Instant.parse("2026-10-25T01:20:00Z"),
        source = "quick-checkin",
        originalName = null,
        sizeBytes = 14_100,
    ),
    SavedReport(
        name = "20261025-091200-continuous",
        capturedAt = Instant.parse("2026-10-25T09:12:00Z"),
        source = "continuous",
        originalName = null,
        sizeBytes = 2_400_000,
        kind = SavedReportKind.CONTINUOUS,
        tracking = TrackingSummary(
            startedAt = Instant.parse("2026-10-25T09:12:00Z"),
            endedAt = null,
            active = false,
            sampleCount = 184,
            resetCount = 1,
            lastSampleAt = Instant.parse("2026-10-25T12:24:00Z"),
            batteryLevel = 62,
            intervalMs = 60_000L,
            lastError = null,
        ),
    ),
    SavedReport(
        name = "battery_checkin_20261023.txt",
        capturedAt = Instant.parse("2026-10-23T21:22:00Z"),
        source = "imported",
        originalName = "battery_checkin_20261023.txt",
        sizeBytes = 168_900,
    ),
)

@Composable
private fun ReportsHomePreview(tracking: TrackingStatus = TrackingStatus.Idle) {
    ReportsHomeScreen(
        state = AppUiState(savedReports = previewSavedReports(), tracking = tracking),
        onNewReport = {},
        onImport = {},
        onSetupShizuku = {},
        onOpenReport = {},
        onViewRaw = {},
        onShare = {},
        onDelete = {},
        onReset = {},
        onDismissRaw = {},
        onStartTracking = {},
        onStopTracking = {},
        onResumeTracking = {},
        onOpenTrackingReport = {},
    )
}

@Preview(name = "Reports home light", showBackground = true, widthDp = 411, heightDp = 891)
@Composable
private fun ReportsHomeLightPreview() {
    BatteryArcheologistTheme {
        ReportsHomePreview()
    }
}

@Preview(
    name = "Reports home dark",
    showBackground = true,
    widthDp = 411,
    heightDp = 891,
    uiMode = Configuration.UI_MODE_NIGHT_YES,
)
@Composable
private fun ReportsHomeDarkPreview() {
    BatteryArcheologistTheme {
        ReportsHomePreview()
    }
}

@Preview(name = "Reports home tracking", showBackground = true, widthDp = 411, heightDp = 891)
@Composable
private fun ReportsHomeTrackingPreview() {
    BatteryArcheologistTheme {
        ReportsHomePreview(
            tracking = TrackingStatus.Active(
                sessionName = "20261025-091200-continuous",
                startedAt = Instant.parse("2026-10-25T09:12:00Z"),
                sampleCount = 184,
                resetCount = 1,
                lastSampleAt = Instant.parse("2026-10-25T12:24:00Z"),
                batteryLevel = 62,
                lastError = null,
            ),
        )
    }
}

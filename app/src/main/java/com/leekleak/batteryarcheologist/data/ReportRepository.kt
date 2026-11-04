package com.leekleak.batteryarcheologist.data

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import com.leekleak.batteryarcheologist.core.analytics.AppPowerReport
import com.leekleak.batteryarcheologist.core.analytics.AppPowerStat
import com.leekleak.batteryarcheologist.core.analytics.AppPowerStats
import com.leekleak.batteryarcheologist.core.bugreport.BugreportUtils
import com.leekleak.batteryarcheologist.core.checkin.checkinparse.CheckinParser
import com.leekleak.batteryarcheologist.core.checkin.checkinparse.CheckinResult
import com.leekleak.batteryarcheologist.core.continuous.ContinuousAppKey
import com.leekleak.batteryarcheologist.core.continuous.ContinuousLog
import com.leekleak.batteryarcheologist.core.history.parseutils.HistoryParser
import com.leekleak.batteryarcheologist.core.history.parseutils.HistorySummaryFormat
import com.leekleak.batteryarcheologist.core.model.CheckinSnapshot
import com.leekleak.batteryarcheologist.core.parse.CheckinInspector
import com.leekleak.batteryarcheologist.proto.batterystats.BatteryStats
import com.leekleak.batteryarcheologist.tracking.ContinuousSessionMetadata
import com.leekleak.batteryarcheologist.tracking.ContinuousSessionStore
import com.leekleak.shizuku.ShizukuGateway
import java.io.File
import java.time.Instant
import java.util.Locale
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import timber.log.Timber

/**
 * Loads, captures and imports battery reports.
 *
 * All methods return [Result] and never throw: failures are reported with a
 * message the UI can show directly. Parsing runs on [Dispatchers.Default] and
 * disk or content-provider access on [Dispatchers.IO].
 */
interface ReportRepository {
    suspend fun capture(): Result<ReportData>
    suspend fun load(name: String): Result<ReportData>
    suspend fun `import`(uri: Uri): Result<ReportData>
    suspend fun listReports(): List<SavedReport>
    suspend fun delete(name: String): Boolean
    suspend fun resetBatteryStats(): Result<Unit>
    suspend fun raw(name: String): Result<String>

    /** Returns a shareable content URI for a snapshot or a continuous session. */
    suspend fun export(name: String): Result<Uri>

    fun file(name: String): File?
}

/**
 * Android implementation backed by [ReportStore] and [ShizukuGateway].
 *
 * @param store injectable for tests; the default points at the app's private
 *   reports directory.
 */
class AndroidReportRepository(
    context: Context,
    private val gateway: ShizukuGateway,
    private val store: ReportStore = ReportStore(context),
    private val sessionStore: ContinuousSessionStore = ContinuousSessionStore(
        File(context.filesDir, "reports"),
    ),
) : ReportRepository {
    private val appContext = context.applicationContext

    override suspend fun capture(): Result<ReportData> = resultOf {
        val result = gateway.captureCheckin()
        if (!result.succeeded) {
            error(
                result.stderr.ifBlank {
                    "Capture failed with exit code ${result.exitCode}"
                },
            )
        }

        val snapshot = withContext(Dispatchers.Default) {
            CheckinInspector.inspect(result.stdout)
        }
        val savedName = runCatching {
            withContext(Dispatchers.IO) {
                store.saveQuickCapture(result.stdout, snapshot).name
            }
        }.onFailure {
            // A storage failure must not discard a good capture.
            Timber.w(it, "Unable to save quick capture")
        }.getOrNull()

        buildReport(
            raw = result.stdout,
            snapshot = snapshot,
            savedName = savedName,
            origin = ReportOrigin.CAPTURE,
            capturedAt = Instant.now(),
            durationMs = result.durationMs,
        )
    }

    override suspend fun load(name: String): Result<ReportData> = resultOf {
        if (withContext(Dispatchers.IO) { sessionStore.isSession(name) }) {
            return@resultOf loadContinuous(name)
        }
        val raw = withContext(Dispatchers.IO) { store.read(name) }
            ?: error("Could not read saved report $name")
        val metadata = withContext(Dispatchers.IO) { store.metadata(name) }
        val snapshot = withContext(Dispatchers.Default) { CheckinInspector.inspect(raw) }

        buildReport(
            raw = raw,
            snapshot = snapshot,
            savedName = name,
            origin = ReportOrigin.SAVED,
            capturedAt = metadata?.capturedAt,
            durationMs = 0L,
        )
    }

    override suspend fun `import`(uri: Uri): Result<ReportData> = resultOf {
        val name = uri.lastPathSegment ?: "imported-report"
        val bytes = withContext(Dispatchers.IO) {
            appContext.contentResolver.openInputStream(uri)?.use { it.readBytes() }
        }

        if (bytes == null || bytes.isEmpty()) {
            error("Could not read the selected report")
        }

        val checkinRaw = withContext(Dispatchers.Default) {
            val files = runCatching { BugreportUtils.contents(name, bytes) }
                .getOrElse { mapOf(name to bytes) }
            val texts = files.values.map { String(it, Charsets.UTF_8) }
            val bugreport = texts.firstOrNull { BugreportUtils.isBugReport(it) }
            bugreport?.let { BugreportUtils.extractBatterystatsCheckin(it) }
                ?: texts.firstOrNull { it.contains(",i,vers,") }
        }

        if (checkinRaw.isNullOrBlank()) {
            error("No Battery Historian checkin data found in this file")
        }

        val snapshot = withContext(Dispatchers.Default) { CheckinInspector.inspect(checkinRaw) }
        val savedName = runCatching {
            withContext(Dispatchers.IO) {
                store.saveImported(checkinRaw, name).name
            }
        }.onFailure {
            // Import succeeds even when the raw copy cannot be persisted.
            Timber.w(it, "Unable to save imported report")
        }.getOrNull()

        buildReport(
            raw = checkinRaw,
            snapshot = snapshot,
            savedName = savedName,
            origin = ReportOrigin.IMPORT,
            capturedAt = Instant.now(),
            durationMs = 0L,
        )
    }

    override suspend fun listReports(): List<SavedReport> = withContext(Dispatchers.IO) {
        val snapshots = runCatching { store.listReports() }
            .onFailure { Timber.w(it, "Unable to list saved reports") }
            .getOrDefault(emptyList())
        val sessions = runCatching { sessionStore.listSessions().map(::toSavedReport) }
            .onFailure { Timber.w(it, "Unable to list continuous sessions") }
            .getOrDefault(emptyList())
        (snapshots + sessions).sortedWith(
            compareByDescending<SavedReport> { it.tracking?.active == true }
                .thenByDescending { it.capturedAt ?: Instant.EPOCH }
                .thenByDescending { it.name },
        )
    }

    override suspend fun delete(name: String): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            if (sessionStore.isSession(name)) {
                sessionStore.delete(name)
            } else {
                store.delete(name)
            }
        }.onFailure { Timber.w(it, "Unable to delete report %s", name) }
            .getOrDefault(false)
    }

    override suspend fun resetBatteryStats(): Result<Unit> = resultOf {
        val result = gateway.resetBatteryStats()
        batteryStatsResetError(
            exitCode = result.exitCode,
            stdout = result.stdout,
            stderr = result.stderr,
        )?.let { message -> error(message) }

        Timber.i(
            "Battery stats reset: exit=%d duration=%dms",
            result.exitCode,
            result.durationMs,
        )
    }

    override suspend fun raw(name: String): Result<String> = resultOf {
        val isSession = withContext(Dispatchers.IO) { sessionStore.isSession(name) }
        val raw = withContext(Dispatchers.IO) {
            runCatching {
                if (isSession) sessionStore.readLatestRaw(name) else store.read(name)
            }.getOrElse { cause ->
                error("Could not read saved report $name: ${cause.message ?: "unknown error"}")
            }
        }
        raw ?: error(
            if (isSession) {
                "Continuous session $name has no snapshot yet"
            } else {
                "Could not read saved report $name"
            },
        )
    }

    override suspend fun export(name: String): Result<Uri> = resultOf {
        val file = withContext(Dispatchers.IO) {
            if (sessionStore.isSession(name)) {
                val meta = sessionStore.metadata(name) ?: error("Unknown session $name")
                val log = sessionStore.readLog(name) ?: error("Could not read session $name")
                sessionStore.writeSummary(name, buildSummaryCsv(meta, log))
                    ?: error("Could not write session summary")
            } else {
                store.file(name) ?: error("Could not read saved report $name")
            }
        }
        FileProvider.getUriForFile(appContext, "${appContext.packageName}.files", file)
    }

    override fun file(name: String): File? =
        if (sessionStore.isSession(name)) {
            sessionStore.summaryFile(name)
        } else {
            store.file(name)
        }

    /**
     * Rebuilds a live or finished session as the same [ReportData] shape the
     * viewer already consumes.
     *
     * Stitched counters replace the latest snapshot's app list; the latest raw
     * checkin is kept for capacity, app metadata and the Raw sheet. Battery and
     * reset points are synthesized by the session log, so the Timeline tab
     * works without a merged history dump.
     */
    private suspend fun loadContinuous(name: String): ReportData {
        val metadata = withContext(Dispatchers.IO) { sessionStore.metadata(name) }
            ?: error("Could not read continuous session $name")
        val log = withContext(Dispatchers.IO) { sessionStore.readLog(name) }
            ?: error("Could not read continuous session $name")
        val latestRaw = withContext(Dispatchers.IO) { sessionStore.readLatestRaw(name) }

        val snapshot: CheckinSnapshot
        val checkinResult: CheckinResult?
        val checkinFailure: String?
        val power: AppPowerReport?
        if (latestRaw.isNullOrBlank()) {
            snapshot = CheckinSnapshot(
                checkinVersion = null,
                totalLines = 0,
                historyLines = 0,
                historyStringPoolLines = 0,
                resetEvents = 0,
                hasBatteryTime = false,
                previewLines = emptyList(),
            )
            checkinResult = null
            checkinFailure = null
            power = null
        } else {
            snapshot = withContext(Dispatchers.Default) { CheckinInspector.inspect(latestRaw) }
            val parsed = withContext(Dispatchers.Default) {
                runCatching { CheckinParser.parse(latestRaw, emptyList()) }
            }
            checkinResult = parsed.getOrNull()
            checkinFailure = parsed.exceptionOrNull()?.message
                ?: checkinResult?.errors?.firstOrNull()
            power = checkinResult?.stats?.let { stats ->
                withContext(Dispatchers.Default) {
                    runCatching { AppPowerStats.calculate(stats) }.getOrNull()
                }
            }
        }

        val totals = withContext(Dispatchers.Default) { log.totals() }
        val latestApps = checkinResult?.stats?.app.orEmpty()
            .mapNotNull { app ->
                val packageName = app.name?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                ContinuousAppKey(app.uid ?: 0, packageName) to app
            }
            .toMap()
        val capacityMah = power?.capacityMah ?: 0f
        val capacityEstimated = power?.capacityEstimated == true
        val appEntries = totals
            .map { (key, total) ->
                val base = latestApps[key] ?: BatteryStats.App(
                    name = key.packageName,
                    uid = key.uid,
                )
                val app = base.copy(
                    power_use_item = if (total.powerObserved) {
                        BatteryStats.App.PowerUseItem(computed_power_mah = total.powerMah)
                    } else {
                        null
                    },
                    cpu = if (total.cpuUserMs > 0f || total.cpuSystemMs > 0f) {
                        BatteryStats.App.Cpu(
                            user_time_ms = total.cpuUserMs,
                            system_time_ms = total.cpuSystemMs,
                        )
                    } else {
                        null
                    },
                    foreground = if (total.foregroundMs > 0f) {
                        BatteryStats.App.Foreground(total_time_msec = total.foregroundMs)
                    } else {
                        null
                    },
                    apk = if (total.wakeups > 0f) {
                        (base.apk ?: BatteryStats.App.Apk()).copy(wakeups = total.wakeups)
                    } else {
                        null
                    },
                )
                val stat = if (total.powerObserved && total.powerMah > 0f) {
                    AppPowerStat(
                        name = key.packageName,
                        uid = key.uid,
                        devicePowerMah = total.powerMah,
                        devicePowerPct = if (capacityMah > 0f) {
                            100f * total.powerMah / capacityMah
                        } else {
                            0f
                        },
                        hasDevicePower = true,
                    )
                } else {
                    null
                }
                AppUsage(app = app, power = stat, continuous = true)
            }
            .sortedWith(appUsageRanking)

        val stitchedPower = AppPowerReport(
            capacityMah = capacityMah,
            capacityEstimated = capacityEstimated,
            apps = appEntries.mapNotNull { it.power },
        )
        return ReportData(
            raw = latestRaw.orEmpty(),
            savedName = name,
            origin = ReportOrigin.CONTINUOUS,
            capturedAt = metadata.startedAt,
            durationMs = log.durationMs,
            sizeBytes = metadata.sizeBytes.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
            preview = "Continuous session ${metadata.name}\n" +
                "Samples: ${log.sampleCount}\n" +
                "Resets: ${log.resetCount}",
            snapshot = snapshot,
            history = withContext(Dispatchers.Default) { log.historyResult() },
            historyFailure = null,
            checkin = checkinResult,
            checkinFailure = checkinFailure,
            power = stitchedPower,
            apps = appEntries,
            continuous = ContinuousReport(
                sessionName = name,
                startedAt = metadata.startedAt,
                endedAt = metadata.endedAt,
                active = metadata.active,
                storageBytes = metadata.sizeBytes,
                lastError = metadata.lastError,
                log = log,
            ),
        )
    }

    private fun toSavedReport(metadata: ContinuousSessionMetadata): SavedReport = SavedReport(
        name = metadata.name,
        capturedAt = metadata.startedAt,
        source = "continuous",
        originalName = null,
        sizeBytes = metadata.sizeBytes,
        kind = SavedReportKind.CONTINUOUS,
        tracking = TrackingSummary(
            startedAt = metadata.startedAt,
            endedAt = metadata.endedAt,
            active = metadata.active,
            sampleCount = metadata.sampleCount,
            resetCount = metadata.resetCount,
            lastSampleAt = metadata.lastSampleAt,
            batteryLevel = metadata.batteryLevel,
            intervalMs = metadata.intervalMs,
            lastError = metadata.lastError,
        ),
    )

    /** Builds a portable, spreadsheet-friendly summary of stitched totals. */
    private fun buildSummaryCsv(
        metadata: ContinuousSessionMetadata,
        log: ContinuousLog,
    ): String = buildString {
        appendLine("session,started_at,ended_at,duration_ms,interval_ms,samples,resets")
        appendLine(
            listOf(
                metadata.name,
                metadata.startedAt.toString(),
                metadata.endedAt?.toString().orEmpty(),
                log.durationMs.toString(),
                log.intervalMs.toString(),
                log.sampleCount.toString(),
                log.resetCount.toString(),
            ).joinToString(",") { csv(it) },
        )
        appendLine()
        appendLine("app_uid,app,power_mah,cpu_user_ms,cpu_system_ms,foreground_ms,wakeups")
        for (total in log.totals().values) {
            appendLine(
                listOf(
                    total.key.uid.toString(),
                    total.key.packageName,
                    decimal(total.powerMah),
                    decimal(total.cpuUserMs),
                    decimal(total.cpuSystemMs),
                    decimal(total.foregroundMs),
                    decimal(total.wakeups),
                ).joinToString(",") { csv(it) },
            )
        }
        appendLine()
        appendLine("reset_timestamp,reason")
        for (reset in log.resetPoints()) {
            appendLine(
                listOf(
                    Instant.ofEpochMilli(reset.timestampMs).toString(),
                    reset.reason?.name.orEmpty(),
                ).joinToString(",") { csv(it) },
            )
        }
    }

    private fun csv(value: String): String = "\"" + value.replace("\"", "\"\"") + "\""

    private fun decimal(value: Float): String = String.format(Locale.US, "%.3f", value)

    /** Parses a raw checkin and assembles the immutable UI model. */
    private suspend fun buildReport(
        raw: String,
        snapshot: CheckinSnapshot,
        savedName: String?,
        origin: ReportOrigin,
        capturedAt: Instant?,
        durationMs: Long,
    ): ReportData {
        val history = withContext(Dispatchers.Default) {
            runCatching {
                HistoryParser.analyze(
                    rawCheckin = raw,
                    format = HistorySummaryFormat.BATTERY_LEVEL,
                    packages = emptyList(),
                )
            }
        }
        val checkin = withContext(Dispatchers.Default) {
            runCatching { CheckinParser.parse(raw, emptyList()) }
        }

        history.getOrNull()?.let { parsed ->
            Timber.i(
                "HistoryParser: entries=%d summaries=%d errors=%d unsupported=%d",
                parsed.entries.size,
                parsed.summaries.size,
                parsed.errors.size,
                parsed.unsupportedKeys.size,
            )
        } ?: Timber.w(history.exceptionOrNull(), "HistoryParser failed")
        checkin.getOrNull()?.let { parsed ->
            Timber.i(
                "CheckinParser: apps=%d warnings=%d errors=%d",
                parsed.stats?.app?.size ?: 0,
                parsed.warnings.size,
                parsed.errors.size,
            )
        } ?: Timber.w(checkin.exceptionOrNull(), "CheckinParser failed")

        val checkinResult: CheckinResult? = checkin.getOrNull()
        val power: AppPowerReport? = checkinResult?.stats?.let { stats ->
            withContext(Dispatchers.Default) {
                runCatching { AppPowerStats.calculate(stats) }
                    .onFailure { Timber.w(it, "AppPowerStats.calculate failed") }
                    .getOrNull()
            }
        }

        return withContext(Dispatchers.Default) {
            ReportData(
                raw = raw,
                savedName = savedName,
                origin = origin,
                capturedAt = capturedAt,
                durationMs = durationMs,
                sizeBytes = raw.toByteArray(Charsets.UTF_8).size,
                preview = raw.lineSequence().take(PREVIEW_LINES).joinToString("\n"),
                snapshot = snapshot,
                history = history.getOrNull(),
                historyFailure = history.exceptionOrNull()?.message,
                checkin = checkinResult,
                checkinFailure = checkin.exceptionOrNull()?.message,
                power = power,
                apps = buildAppUsage(checkinResult, power),
            )
        }
    }

    private fun buildAppUsage(
        checkin: CheckinResult?,
        power: AppPowerReport?,
    ): List<AppUsage> {
        val stats = checkin?.stats ?: return emptyList()
        val powerByKey = power?.apps?.associateBy { "${it.uid}:${it.name}" }.orEmpty()
        return stats.app
            .filter { !it.name.isNullOrBlank() }
            .map { app ->
                AppUsage(
                    app = app,
                    power = powerByKey["${app.uid}:${app.name.orEmpty()}"],
                )
            }
            .sortedWith(appUsageRanking)
    }

    private companion object {
        const val PREVIEW_LINES = 40
    }
}

/**
 * Runs [block] and converts any failure into [Result.failure].
 *
 * Cancellation is rethrown so a destroyed ViewModel does not surface a bogus
 * error to the UI.
 */
private suspend inline fun <T> resultOf(block: suspend () -> T): Result<T> =
    try {
        Result.success(block())
    } catch (error: CancellationException) {
        throw error
    } catch (error: Throwable) {
        Result.failure(error)
    }

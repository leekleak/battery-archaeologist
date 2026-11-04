package com.leekleak.batteryarcheologist.tracking

import com.leekleak.batteryarcheologist.core.continuous.ContinuousRecord
import com.leekleak.batteryarcheologist.core.continuous.ContinuousSample
import com.leekleak.batteryarcheologist.core.continuous.ContinuousStitcher
import com.leekleak.batteryarcheologist.core.model.ShellResult
import java.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import timber.log.Timber

/**
 * Owns the continuous session lifecycle and sampling loop.
 *
 * The class is Android-free apart from the injected service callbacks, which
 * keeps the stitching and persistence path testable on the JVM. The foreground
 * service owns the coroutine scope and calls [startLoop]; the manager never
 * outlives a destroyed service.
 */
class ContinuousTrackingManager(
    private val store: ContinuousSessionStore,
    private val capture: suspend () -> ShellResult,
    private val readBattery: () -> BatteryReading,
    private val startService: () -> Unit,
    private val stopService: () -> Unit,
    private val clock: () -> Long = System::currentTimeMillis,
    private val intervalMs: Long = DEFAULT_INTERVAL_MS,
    private val sampleRaw: (String, Long, BatteryReading) -> ContinuousSample =
        ContinuousSampler::sample,
) : ContinuousTrackingController {

    private val _status = MutableStateFlow<TrackingStatus>(TrackingStatus.Idle)
    override val status: StateFlow<TrackingStatus> = _status.asStateFlow()

    private var sessionName: String? = null
    private var sessionStartedAtMs: Long = 0L
    private var stitcher: ContinuousStitcher? = null
    private var sampleCount = 0
    private var resetCount = 0
    private var loopJob: Job? = null
    private var serviceRunning = false
    private var terminalFailure: String? = null

    init {
        refresh()
    }

    override fun refresh() {
        if (serviceRunning) return
        val active = store.activeSession()
        _status.value = if (active == null) {
            TrackingStatus.Idle
        } else {
            TrackingStatus.Interrupted(
                sessionName = active.name,
                startedAt = active.startedAt,
                sampleCount = active.sampleCount,
                resetCount = active.resetCount,
                lastSampleAt = active.lastSampleAt,
                batteryLevel = active.batteryLevel,
                lastError = active.lastError,
            )
        }
    }

    override fun start() {
        if (serviceRunning || _status.value is TrackingStatus.Starting) return
        terminalFailure = null
        _status.value = TrackingStatus.Starting(
            sessionName = store.activeSession()?.name,
        )
        runCatching(startService).onFailure {
            Timber.w(it, "Unable to start continuous tracking service")
            _status.value = TrackingStatus.Failed(
                it.message ?: "Could not start continuous tracking",
            )
        }
    }

    override fun stop() {
        val current = _status.value
        if (current is TrackingStatus.Active || current is TrackingStatus.Interrupted) {
            _status.value = TrackingStatus.Stopping(
                sessionName = sessionName ?: (current as? TrackingStatus.Active)?.sessionName
                    ?: (current as TrackingStatus.Interrupted).sessionName,
            )
            if (serviceRunning) {
                runCatching(stopService).onFailure {
                    Timber.w(it, "Unable to stop continuous tracking service")
                    finishSession()
                }
            } else {
                finishSession()
            }
        }
    }

    override fun resume() {
        if (serviceRunning) return
        val active = store.activeSession() ?: return
        _status.value = TrackingStatus.Starting(active.name)
        runCatching(startService).onFailure {
            Timber.w(it, "Unable to resume continuous tracking service")
            _status.value = TrackingStatus.Failed(
                it.message ?: "Could not resume continuous tracking",
            )
        }
    }

    /**
     * Called by the service after it has entered the foreground.
     *
     * Set [createIfMissing] for an explicit start/resume. A sticky restart with
     * no active session (for example after the user stopped tracking and the
     * process was killed later) must not silently create a new session.
     */
    fun onServiceStarted(createIfMissing: Boolean = true) {
        if (serviceRunning) return
        serviceRunning = true
        val active = store.activeSession()
        if (active != null) {
            openSession(active)
            return
        }
        if (!createIfMissing) {
            _status.value = TrackingStatus.Idle
            return
        }

        val startedAt = Instant.ofEpochMilli(clock())
        val files = runCatching { store.create(startedAt, intervalMs) }.getOrNull()
        if (files == null) {
            _status.value = TrackingStatus.Failed("Could not create a continuous session")
            return
        }
        sessionName = files.name
        sessionStartedAtMs = startedAt.toEpochMilli()
        stitcher = ContinuousStitcher(sessionStartedAtMs = sessionStartedAtMs)
        sampleCount = 0
        resetCount = 0
        _status.value = TrackingStatus.Active(
            sessionName = files.name,
            startedAt = startedAt,
            sampleCount = 0,
            resetCount = 0,
            lastSampleAt = null,
            batteryLevel = null,
            lastError = null,
        )
    }

    /** Called by the service when it is destroyed without a user stop. */
    fun onServiceDestroyed() {
        loopJob?.cancel()
        loopJob = null
        serviceRunning = false
        terminalFailure?.let { message ->
            _status.value = TrackingStatus.Failed(message)
            return
        }
        if (_status.value is TrackingStatus.Failed) return
        if (_status.value is TrackingStatus.Stopping) {
            // The service can be destroyed before it handles ACTION_STOP. Mark
            // the session ended here so it does not reappear as interrupted.
            finishSession()
            return
        }
        val active = store.activeSession()
        _status.value = if (active == null) {
            TrackingStatus.Idle
        } else {
            TrackingStatus.Interrupted(
                sessionName = active.name,
                startedAt = active.startedAt,
                sampleCount = active.sampleCount,
                resetCount = active.resetCount,
                lastSampleAt = active.lastSampleAt,
                batteryLevel = active.batteryLevel,
                lastError = active.lastError,
            )
        }
    }

    /** Called by the service for the notification stop action. */
    fun onStopRequested() {
        finishSession()
        serviceRunning = false
    }

    /** Starts the one-minute loop on the service's scope. */
    fun startLoop(scope: CoroutineScope) {
        if (loopJob?.isActive == true) return
        loopJob = scope.launch {
            sampleOnce()
            while (isActive && serviceRunning) {
                delayUntilNextMinute()
                sampleOnce()
            }
        }
    }

    /**
     * Runs one capture and appends its record. Returns true when the sample
     * produced app counters; a failed capture is still recorded as a gap.
     */
    suspend fun sampleOnce(): Boolean {
        val name = sessionName ?: return false
        if (!serviceRunning) return false
        if (sessionLimitReached(name)) {
            stopForLimit(name)
            return false
        }
        val now = clock()
        val battery = runCatching(readBattery).getOrDefault(BatteryReading(null, null))
        val result = runCatching { capture() }
            .getOrElse { error ->
                return recordGap(name, now, battery, error.message ?: "Capture failed")
            }

        if (!result.succeeded) {
            val message = result.stderr.lineSequence()
                .firstOrNull { it.isNotBlank() }
                ?: "Capture failed with exit code ${result.exitCode}"
            return recordGap(name, now, battery, message)
        }

        val sample = runCatching {
            sampleRaw(result.stdout, now, battery)
        }.getOrElse { error ->
            return recordGap(name, now, battery, error.message ?: "Could not parse checkin")
        }

        val stitch = runCatching { stitcher?.next(sample) }.getOrNull()
            ?: return recordGap(name, now, battery, "Stitcher is not initialized")

        return runCatching {
            // Persist the resume snapshot before the record. If the process dies
            // between the two writes, the next record still spans the gap; if
            // the snapshot write fails, the record is not written either.
            store.writeCounters(name, stitch.snapshot)
            store.appendRecord(
                name,
                ContinuousRecord(
                    timestampMs = stitch.timestampMs,
                    batteryLevel = stitch.batteryLevel,
                    charging = stitch.charging,
                    resetDetected = stitch.resetDetected,
                    resetReason = stitch.resetReason,
                    appCounters = stitch.changedCounters,
                    statsStartClockMs = sample.startClockMs,
                ),
            )
            sampleCount++
            if (stitch.resetDetected) resetCount++
            store.updateAfterSample(
                name = name,
                sampleCount = sampleCount,
                resetCount = resetCount,
                lastSampleAt = Instant.ofEpochMilli(now),
                batteryLevel = stitch.batteryLevel,
                lastError = null,
            )
            if (sampleCount == 1 || sampleCount % RAW_SNAPSHOT_INTERVAL == 0) {
                store.writeLatestRaw(name, result.stdout)
            }
            publishActive(name, stitch.batteryLevel, lastError = null)
            true
        }.getOrElse { error ->
            Timber.w(error, "Continuous sample could not be saved")
            _status.value = TrackingStatus.Failed(
                error.message ?: "Could not save continuous sample",
            )
            false
        }
    }

    private fun recordGap(
        name: String,
        now: Long,
        battery: BatteryReading,
        message: String,
    ): Boolean = runCatching {
        store.appendRecord(
            name,
            ContinuousRecord(
                timestampMs = now,
                batteryLevel = battery.level,
                charging = battery.charging,
                error = message,
            ),
        )
        sampleCount++
        store.updateAfterSample(
            name = name,
            sampleCount = sampleCount,
            resetCount = resetCount,
            lastSampleAt = Instant.ofEpochMilli(now),
            batteryLevel = battery.level,
            lastError = message,
        )
        publishActive(name, battery.level, message)
        false
    }.getOrElse { error ->
        Timber.w(error, "Continuous gap could not be saved")
        _status.value = TrackingStatus.Failed(
            error.message ?: "Could not save continuous sample",
        )
        false
    }

    private fun openSession(metadata: ContinuousSessionMetadata) {
        sessionName = metadata.name
        sessionStartedAtMs = metadata.startedAt.toEpochMilli()
        val log = store.readLog(metadata.name)
        sampleCount = log?.records?.size ?: metadata.sampleCount
        resetCount = log?.resetCount ?: metadata.resetCount
        val counters = store.readCounters(metadata.name)
        stitcher = if (counters == null) {
            ContinuousStitcher(sessionStartedAtMs = metadata.startedAt.toEpochMilli())
        } else {
            ContinuousStitcher(
                lastCounters = counters.counters.toMutableMap(),
                lastStartClockMs = counters.startClockMs,
                initialized = counters.counters.isNotEmpty(),
                sessionStartedAtMs = metadata.startedAt.toEpochMilli(),
            )
        }
        _status.value = TrackingStatus.Active(
            sessionName = metadata.name,
            startedAt = metadata.startedAt,
            sampleCount = sampleCount,
            resetCount = resetCount,
            lastSampleAt = metadata.lastSampleAt,
            batteryLevel = metadata.batteryLevel,
            lastError = metadata.lastError,
        )
    }

    private fun sessionLimitReached(name: String): Boolean {
        val elapsed = clock() - sessionStartedAtMs
        if (elapsed > MAX_SESSION_DURATION_MS) return true
        // Directory size walks the session files, so only check it periodically.
        return sampleCount > 0 &&
            sampleCount % RAW_SNAPSHOT_INTERVAL == 0 &&
            store.sizeBytes(name) > MAX_SESSION_BYTES
    }

    private fun stopForLimit(name: String) {
        val message = "Continuous session reached its 7-day or 250 MB limit"
        terminalFailure = message
        loopJob?.cancel()
        loopJob = null
        serviceRunning = false
        runCatching {
            store.markEnded(
                name = name,
                endedAt = Instant.ofEpochMilli(clock()),
                sampleCount = sampleCount,
                resetCount = resetCount,
                lastError = message,
            )
        }.onFailure { Timber.w(it, "Unable to close session at its limit") }
        sessionName = null
        stitcher = null
        _status.value = TrackingStatus.Failed(message)
    }

    private fun finishSession() {
        terminalFailure = null
        loopJob?.cancel()
        loopJob = null
        val name = sessionName
        val endedAt = Instant.ofEpochMilli(clock())
        if (name != null) {
            runCatching {
                store.markEnded(name, endedAt, sampleCount, resetCount)
            }.onFailure { Timber.w(it, "Unable to mark continuous session ended") }
        }
        sessionName = null
        stitcher = null
        sampleCount = 0
        resetCount = 0
        _status.value = TrackingStatus.Idle
    }

    private fun publishActive(name: String, batteryLevel: Int?, lastError: String?) {
        val startedAt = store.metadata(name)?.startedAt ?: Instant.ofEpochMilli(clock())
        _status.value = TrackingStatus.Active(
            sessionName = name,
            startedAt = startedAt,
            sampleCount = sampleCount,
            resetCount = resetCount,
            lastSampleAt = Instant.ofEpochMilli(clock()),
            batteryLevel = batteryLevel,
            lastError = lastError,
        )
    }

    private suspend fun delayUntilNextMinute() {
        val now = System.currentTimeMillis()
        val wait = intervalMs - (now % intervalMs)
        delay(wait.coerceAtLeast(1_000L))
    }

    private companion object {
        const val DEFAULT_INTERVAL_MS = 60_000L
        const val RAW_SNAPSHOT_INTERVAL = 15
        const val MAX_SESSION_DURATION_MS = 7L * 24L * 60L * 60L * 1000L
        const val MAX_SESSION_BYTES = 250L * 1024L * 1024L
    }
}

package com.leekleak.batteryarcheologist.tracking

import com.leekleak.batteryarcheologist.core.continuous.ContinuousAppKey
import com.leekleak.batteryarcheologist.core.continuous.ContinuousCounters
import com.leekleak.batteryarcheologist.core.continuous.ContinuousSample
import com.leekleak.batteryarcheologist.core.model.ShellResult
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ContinuousTrackingManagerTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val app = ContinuousAppKey(1000, "com.example.app")
    private var now = 1_000_000L
    private var apps = mapOf(app to ContinuousCounters(powerMah = 100f))
    private var captureResult = successCapture()
    private var startCalls = 0
    private var stopCalls = 0
    private lateinit var store: ContinuousSessionStore
    private lateinit var manager: ContinuousTrackingManager

    private fun setUpManager() {
        store = ContinuousSessionStore(File(temporaryFolder.root, "reports"))
        manager = ContinuousTrackingManager(
            store = store,
            capture = { captureResult },
            readBattery = { BatteryReading(level = 80, charging = false) },
            startService = { startCalls++ },
            stopService = { stopCalls++ },
            clock = { now },
            sampleRaw = { _, timestamp, battery ->
                ContinuousSample(
                    timestampMs = timestamp,
                    batteryLevel = battery.level,
                    charging = battery.charging,
                    apps = apps,
                )
            },
        )
    }

    @Test
    fun `starting creates an active session and resumes it`() {
        setUpManager()
        manager.start()
        assertEquals(1, startCalls)
        manager.onServiceStarted()

        val active = manager.status.value
        assertTrue(active is TrackingStatus.Active)
        assertEquals(1, store.listSessions().size)
        val name = (active as TrackingStatus.Active).sessionName

        sample()
        manager.onServiceDestroyed()
        assertTrue(manager.status.value is TrackingStatus.Interrupted)

        manager.onServiceStarted()
        val resumed = manager.status.value as TrackingStatus.Active
        assertEquals(name, resumed.sessionName)
        assertEquals(1, resumed.sampleCount)
    }

    @Test
    fun `successful samples update the log and stitched totals`() {
        setUpManager()
        manager.onServiceStarted()

        sample()
        apps = mapOf(app to ContinuousCounters(powerMah = 115f))
        now += 60_000L
        sample()

        val name = (manager.status.value as TrackingStatus.Active).sessionName
        val log = store.readLog(name)!!
        assertEquals(2, log.sampleCount)
        assertEquals(15f, log.totals().getValue(app).powerMah, 0.001f)
        assertEquals(
            2,
            (manager.status.value as TrackingStatus.Active).sampleCount,
        )
    }

    @Test
    fun `a failed capture is recorded as a gap and keeps the session active`() {
        setUpManager()
        manager.onServiceStarted()
        captureResult = ShellResult(
            command = "dumpsys batterystats --checkin",
            exitCode = 1,
            stdout = "",
            stderr = "Permission Denial",
            durationMs = 10L,
        )

        val success = sample()

        assertFalse(success)
        val status = manager.status.value as TrackingStatus.Active
        assertEquals("Permission Denial", status.lastError)
        val log = store.readLog(status.sessionName)!!
        assertEquals(1, log.failedSampleCount)
        assertEquals("Permission Denial", log.records.single().error)
    }

    @Test
    fun `stopping marks the session ended`() {
        setUpManager()
        manager.onServiceStarted()
        sample()
        val name = (manager.status.value as TrackingStatus.Active).sessionName

        manager.stop()
        assertEquals(1, stopCalls)
        assertTrue(manager.status.value is TrackingStatus.Stopping)

        manager.onStopRequested()

        assertEquals(TrackingStatus.Idle, manager.status.value)
        val metadata = store.metadata(name)!!
        assertFalse(metadata.active)
        assertEquals(1, metadata.sampleCount)
    }

    @Test
    fun `a sticky restart without an active session does not create one`() {
        setUpManager()

        manager.onServiceStarted(createIfMissing = false)

        assertEquals(TrackingStatus.Idle, manager.status.value)
        assertTrue(store.listSessions().isEmpty())
    }

    @Test
    fun `refresh exposes an existing active session as interrupted`() {
        setUpManager()
        manager.onServiceStarted()
        sample()
        val name = (manager.status.value as TrackingStatus.Active).sessionName
        manager.onServiceDestroyed()

        val fresh = ContinuousTrackingManager(
            store = store,
            capture = { captureResult },
            readBattery = { BatteryReading(80, false) },
            startService = {},
            stopService = {},
            clock = { now },
            sampleRaw = { _, timestamp, battery ->
                ContinuousSample(timestamp, battery.level, battery.charging, apps = apps)
            },
        )

        val status = fresh.status.value as TrackingStatus.Interrupted
        assertEquals(name, status.sessionName)
        assertEquals(1, status.sampleCount)
    }

    private fun sample(): Boolean = runBlocking { manager.sampleOnce() }

    private fun successCapture(): ShellResult = ShellResult(
        command = "dumpsys batterystats --checkin",
        exitCode = 0,
        stdout = "raw",
        stderr = "",
        durationMs = 5L,
    )
}

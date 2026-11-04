package com.leekleak.batteryarcheologist.tracking

import com.leekleak.batteryarcheologist.core.continuous.ContinuousAppKey
import com.leekleak.batteryarcheologist.core.continuous.ContinuousCounters
import com.leekleak.batteryarcheologist.core.continuous.ContinuousCountersSnapshot
import com.leekleak.batteryarcheologist.core.continuous.ContinuousRecord
import java.io.File
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ContinuousSessionStoreTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private lateinit var reportsDir: File
    private lateinit var store: ContinuousSessionStore

    private fun setUpStore() {
        reportsDir = File(temporaryFolder.root, "reports")
        store = ContinuousSessionStore(reportsDir)
    }

    @Test
    fun `creates lists and reads a session`() {
        setUpStore()
        val started = Instant.parse("2026-10-25T10:00:00Z")
        val files = store.create(started, intervalMs = 60_000L)

        val listed = store.listSessions().single()

        assertEquals(files.name, listed.name)
        assertEquals(started, listed.startedAt)
        assertTrue(listed.active)
        assertEquals(60_000L, listed.intervalMs)
        assertEquals(0, listed.sampleCount)
        assertTrue(store.isSession(files.name))
    }

    @Test
    fun `appends records and reconstructs the log`() {
        setUpStore()
        val files = store.create(Instant.parse("2026-10-25T10:00:00Z"), 60_000L)
        val key = ContinuousAppKey(1000, "com.example.app")
        store.appendRecord(
            files.name,
            ContinuousRecord(
                timestampMs = 1_000L,
                batteryLevel = 80,
                charging = false,
                appCounters = mapOf(key to ContinuousCounters(powerMah = 10f)),
            ),
        )
        store.appendRecord(
            files.name,
            ContinuousRecord(
                timestampMs = 61_000L,
                batteryLevel = 79,
                charging = false,
                appCounters = mapOf(key to ContinuousCounters(powerMah = 15f)),
            ),
        )

        val log = store.readLog(files.name)

        assertNotNull(log)
        assertEquals(2, log!!.records.size)
        assertEquals(5f, log.totals().getValue(key).powerMah, 0.001f)
    }

    @Test
    fun `legacy logs use the counter snapshot for first-seen apps`() {
        setUpStore()
        val files = store.create(Instant.ofEpochMilli(1_000L), 60_000L)
        val app = ContinuousAppKey(1000, "com.example.app")
        val other = ContinuousAppKey(1001, "com.example.other")
        store.appendRecord(
            files.name,
            ContinuousRecord(
                timestampMs = 1_000L,
                batteryLevel = 80,
                charging = false,
                appCounters = mapOf(app to ContinuousCounters(powerMah = 0f)),
            ),
        )
        store.appendRecord(
            files.name,
            ContinuousRecord(
                timestampMs = 61_000L,
                batteryLevel = 79,
                charging = false,
                appCounters = mapOf(other to ContinuousCounters(powerMah = 5f)),
            ),
        )
        store.writeCounters(
            files.name,
            ContinuousCountersSnapshot(
                timestampMs = 61_000L,
                startClockMs = 500L,
                counters = mapOf(app to ContinuousCounters(powerMah = 0f)),
            ),
        )

        val log = store.readLog(files.name)!!

        assertEquals(5f, log.totals().getValue(other).powerMah, 0.001f)
    }

    @Test
    fun `writes counters and latest raw`() {
        setUpStore()
        val files = store.create(Instant.parse("2026-10-25T10:00:00Z"), 60_000L)
        val snapshot = ContinuousCountersSnapshot(
            timestampMs = 5_000L,
            startClockMs = 4_000L,
            counters = mapOf(
                ContinuousAppKey(1, "app") to ContinuousCounters(powerMah = 2f),
            ),
        )

        store.writeCounters(files.name, snapshot)
        store.writeLatestRaw(files.name, "raw checkin")

        assertEquals(snapshot, store.readCounters(files.name))
        assertEquals("raw checkin", store.readLatestRaw(files.name))
    }

    @Test
    fun `updates metadata after a sample and marks the session ended`() {
        setUpStore()
        val started = Instant.parse("2026-10-25T10:00:00Z")
        val files = store.create(started, 60_000L)

        store.updateAfterSample(
            files.name,
            sampleCount = 7,
            resetCount = 2,
            lastSampleAt = Instant.ofEpochMilli(420_000L),
            batteryLevel = 72,
            lastError = "temporary failure",
        )
        val active = store.metadata(files.name)!!
        assertTrue(active.active)
        assertEquals(7, active.sampleCount)
        assertEquals(2, active.resetCount)
        assertEquals(72, active.batteryLevel)
        assertEquals("temporary failure", active.lastError)

        store.markEnded(files.name, Instant.parse("2026-10-25T11:00:00Z"), 8, 2)
        val ended = store.metadata(files.name)!!
        assertFalse(ended.active)
        assertNotNull(ended.endedAt)
        assertNull(store.activeSession())
    }

    @Test
    fun `writes and deletes a summary`() {
        setUpStore()
        val files = store.create(Instant.parse("2026-10-25T10:00:00Z"), 60_000L)

        val summary = store.writeSummary(files.name, "app,power\ncom.example,1.0\n")

        assertNotNull(summary)
        assertTrue(summary!!.isFile)
        assertTrue(store.sizeBytes(files.name) > 0L)
        assertTrue(store.delete(files.name))
        assertFalse(files.directory.exists())
        assertTrue(store.listSessions().isEmpty())
    }

    @Test
    fun `rejects names outside the reports directory`() {
        setUpStore()
        val files = store.create(Instant.parse("2026-10-25T10:00:00Z"), 60_000L)

        assertNull(store.metadata("../${files.name}"))
        assertFalse(store.delete("../${files.name}"))
    }
}

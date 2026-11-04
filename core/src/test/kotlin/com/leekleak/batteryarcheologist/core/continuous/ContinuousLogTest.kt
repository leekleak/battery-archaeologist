package com.leekleak.batteryarcheologist.core.continuous

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ContinuousLogTest {
    private val app = ContinuousAppKey(1000, "com.example.app")

    @Test
    fun `totals stitch usage across a counter reset`() {
        val log = log(
            record(0, power = 100f),
            record(60_000, power = 110f),
            record(120_000, power = 4f, reset = true),
            record(180_000, power = 10f),
        )

        assertEquals(20f, log.totals().getValue(app).powerMah, 0.001f)
    }

    @Test
    fun `series stay monotonic and include reset jumps`() {
        val log = log(
            record(0, power = 100f),
            record(60_000, power = 110f),
            record(120_000, power = 4f, reset = true),
            record(180_000, power = 10f),
        )

        val points = log.seriesFor(setOf("com.example.app")).getValue("com.example.app")

        assertEquals(listOf(0f, 10f, 14f, 20f), points.map { it.value })
    }

    @Test
    fun `power-only jitter is a correction, not repeated usage`() {
        val log = log(
            record(0, power = 0f),
            record(60_000, power = 11.1f),
            record(120_000, power = 11.3f),
            record(180_000, power = 11.2f),
        )

        assertEquals(11.2f, log.totals().getValue(app).powerMah, 0.001f)
        assertEquals(
            listOf(0f, 11.1f, 11.3f, 11.2f),
            log.seriesFor(setOf("com.example.app")).getValue("com.example.app").map { it.value },
        )
    }

    @Test
    fun `a global reset preserves pre-reset usage`() {
        val log = log(
            record(0, power = 100f),
            record(60_000, power = 110f),
            record(120_000, power = 4f, reset = true),
            record(180_000, power = 10f),
        )

        assertEquals(20f, log.totals().getValue(app).powerMah, 0.001f)
    }

    @Test
    fun `an app-level CPU drop rebases only that app`() {
        val other = ContinuousAppKey(1001, "com.example.other")
        val log = log(
            ContinuousRecord(
                timestampMs = 0,
                batteryLevel = 80,
                charging = false,
                appCounters = mapOf(
                    app to ContinuousCounters(powerMah = 0f, cpuUserMs = 0f),
                    other to ContinuousCounters(powerMah = 0f, cpuUserMs = 0f),
                ),
            ),
            ContinuousRecord(
                timestampMs = 60_000,
                batteryLevel = 79,
                charging = false,
                appCounters = mapOf(
                    app to ContinuousCounters(powerMah = 10f, cpuUserMs = 100f),
                    other to ContinuousCounters(powerMah = 10f, cpuUserMs = 100f),
                ),
            ),
            ContinuousRecord(
                timestampMs = 120_000,
                batteryLevel = 78,
                charging = false,
                appCounters = mapOf(
                    app to ContinuousCounters(powerMah = 2f, cpuUserMs = 10f),
                    other to ContinuousCounters(powerMah = 11f, cpuUserMs = 110f),
                ),
            ),
        )

        assertEquals(12f, log.totals().getValue(app).powerMah, 0.001f)
        assertEquals(11f, log.totals().getValue(other).powerMah, 0.001f)
    }

    @Test
    fun `first-seen apps count when the stats period began with the session`() {
        val other = ContinuousAppKey(1001, "com.example.other")
        val log = ContinuousLog(
            startedAtMs = 1_000L,
            endedAtMs = null,
            intervalMs = 60_000L,
            records = listOf(
                ContinuousRecord(
                    timestampMs = 1_000L,
                    batteryLevel = 80,
                    charging = false,
                    statsStartClockMs = 500L,
                    appCounters = mapOf(app to ContinuousCounters(powerMah = 0f)),
                ),
                ContinuousRecord(
                    timestampMs = 61_000L,
                    batteryLevel = 79,
                    charging = false,
                    statsStartClockMs = 500L,
                    appCounters = mapOf(
                        app to ContinuousCounters(powerMah = 1f),
                        other to ContinuousCounters(powerMah = 5f),
                    ),
                ),
            ),
        )

        assertEquals(5f, log.totals().getValue(other).powerMah, 0.001f)
    }

    @Test
    fun `per-record stats start counts first-seen apps after a reset`() {
        val other = ContinuousAppKey(1001, "com.example.other")
        val log = ContinuousLog(
            startedAtMs = 1_000_000L,
            endedAtMs = null,
            intervalMs = 60_000L,
            records = listOf(
                ContinuousRecord(
                    timestampMs = 1_000_000L,
                    batteryLevel = 80,
                    charging = false,
                    statsStartClockMs = 0L,
                    appCounters = mapOf(app to ContinuousCounters(powerMah = 0f)),
                ),
                ContinuousRecord(
                    timestampMs = 1_060_000L,
                    batteryLevel = 79,
                    charging = false,
                    resetDetected = true,
                    resetReason = ContinuousResetReason.START_CLOCK,
                    statsStartClockMs = 1_200_000L,
                    appCounters = mapOf(other to ContinuousCounters(powerMah = 5f)),
                ),
            ),
        )

        assertEquals(5f, log.totals().getValue(other).powerMah, 0.001f)
    }

    @Test
    fun `first-seen apps stay baseline when stats predate the session`() {
        val other = ContinuousAppKey(1001, "com.example.other")
        val log = ContinuousLog(
            startedAtMs = 1_000_000L,
            endedAtMs = null,
            intervalMs = 60_000L,
            records = listOf(
                ContinuousRecord(
                    timestampMs = 1_000_000L,
                    batteryLevel = 80,
                    charging = false,
                    statsStartClockMs = 0L,
                    appCounters = mapOf(app to ContinuousCounters(powerMah = 0f)),
                ),
                ContinuousRecord(
                    timestampMs = 1_060_000L,
                    batteryLevel = 79,
                    charging = false,
                    statsStartClockMs = 0L,
                    appCounters = mapOf(
                        app to ContinuousCounters(powerMah = 0f),
                        other to ContinuousCounters(powerMah = 5f),
                    ),
                ),
            ),
        )

        assertTrue(log.totals().isEmpty())
    }

    @Test
    fun `a gap keeps the series flat and is counted`() {
        val log = log(
            record(0, power = 100f),
            record(60_000, power = 110f),
            ContinuousRecord(
                timestampMs = 120_000,
                batteryLevel = 80,
                charging = false,
                error = "capture failed",
            ),
            record(180_000, power = 120f),
        )

        val points = log.seriesFor(setOf("com.example.app")).getValue("com.example.app")

        assertEquals(listOf(0f, 10f, 10f, 20f), points.map { it.value })
        assertEquals(1, log.failedSampleCount)
        assertEquals(1, log.gapCount)
    }

    @Test
    fun `multiple uids for one package are summed into one series`() {
        val secondUid = ContinuousAppKey(1001, "com.example.app")
        val log = log(
            ContinuousRecord(
                timestampMs = 0,
                batteryLevel = 80,
                charging = false,
                appCounters = mapOf(
                    app to ContinuousCounters(powerMah = 100f),
                    secondUid to ContinuousCounters(powerMah = 50f),
                ),
            ),
            ContinuousRecord(
                timestampMs = 60_000,
                batteryLevel = 79,
                charging = false,
                appCounters = mapOf(
                    app to ContinuousCounters(powerMah = 110f),
                    secondUid to ContinuousCounters(powerMah = 55f),
                ),
            ),
        )

        val points = log.seriesFor(setOf("com.example.app")).getValue("com.example.app")

        assertEquals(15f, points.last().value, 0.001f)
    }

    @Test
    fun `history contains battery, charging and reset rows`() {
        val log = log(
            ContinuousRecord(0, 80, true, appCounters = mapOf(app to ContinuousCounters(powerMah = 100f))),
            ContinuousRecord(60_000, 79, true, appCounters = mapOf(app to ContinuousCounters(powerMah = 110f))),
            ContinuousRecord(
                120_000,
                78,
                false,
                resetDetected = true,
                resetReason = ContinuousResetReason.START_CLOCK,
                appCounters = mapOf(app to ContinuousCounters(powerMah = 2f)),
            ),
        )

        val entries = log.historyEntries()

        assertEquals(3, entries.count { it.metric == "Battery Level" })
        val charging = entries.single { it.metric == "Charging on" }
        assertEquals(0L, charging.startMs)
        assertEquals(120_000L, charging.endMs)
        val reset = entries.single { it.metric == "Reset" }
        assertEquals(120_000L, reset.startMs)
        assertEquals("start_clock", reset.value)
    }

    @Test
    fun `history result is compatible with the timeline`() {
        val log = log(
            record(0, power = 100f),
            record(60_000, power = 110f),
        )

        val history = log.historyResult()

        assertEquals(2, history.entries.count { it.metric == "Battery Level" })
        assertEquals(1, history.summaries.size)
        assertEquals(0L, history.summaries.single().startTimeMs)
        assertEquals(60_000L, history.summaries.single().endTimeMs)
        assertTrue(history.errors.isEmpty())
    }

    @Test
    fun `expected samples never falls below the actual sample count`() {
        val log = log(
            record(0, power = 100f),
            record(60_000, power = 101f),
            record(120_000, power = 102f),
            record(145_000, power = 103f),
        )

        assertEquals(4, log.expectedSampleCount)
        assertEquals(0, log.gapCount)
    }

    @Test
    fun `only apps with measured usage are returned`() {
        val idle = ContinuousAppKey(1002, "com.example.idle")
        val log = log(
            ContinuousRecord(
                timestampMs = 0,
                batteryLevel = 80,
                charging = false,
                appCounters = mapOf(
                    app to ContinuousCounters(powerMah = 100f),
                    idle to ContinuousCounters(powerMah = 50f),
                ),
            ),
            ContinuousRecord(
                timestampMs = 60_000,
                batteryLevel = 79,
                charging = false,
                appCounters = mapOf(app to ContinuousCounters(powerMah = 110f)),
            ),
        )

        assertEquals(setOf(app), log.totals().keys)
    }

    private fun log(vararg records: ContinuousRecord): ContinuousLog = ContinuousLog(
        startedAtMs = records.first().timestampMs,
        endedAtMs = records.last().timestampMs,
        intervalMs = 60_000L,
        records = records.toList(),
    )

    private fun record(
        timestampMs: Long,
        power: Float,
        reset: Boolean = false,
    ): ContinuousRecord = ContinuousRecord(
        timestampMs = timestampMs,
        batteryLevel = 80,
        charging = false,
        resetDetected = reset,
        resetReason = if (reset) ContinuousResetReason.COUNTER_REBASE else null,
        appCounters = mapOf(app to ContinuousCounters(powerMah = power)),
    )
}

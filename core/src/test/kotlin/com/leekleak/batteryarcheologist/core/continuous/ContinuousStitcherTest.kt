package com.leekleak.batteryarcheologist.core.continuous

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ContinuousStitcherTest {
    private val app = ContinuousAppKey(1000, "com.example.app")
    private val other = ContinuousAppKey(1001, "com.example.other")

    @Test
    fun `first sample is a baseline and contributes no usage`() {
        val stitcher = ContinuousStitcher()
        val result = stitcher.next(
            sample(0, mapOf(app to counters(power = 100f, cpuUser = 500f))),
        )

        assertFalse(result.resetDetected)
        assertTrue(result.deltas.isEmpty())
        assertEquals(1, result.changedCounters.size)
        assertEquals(100f, result.changedCounters.getValue(app).powerMah)
    }

    @Test
    fun `normal increases become interval deltas`() {
        val stitcher = ContinuousStitcher()
        stitcher.next(sample(0, mapOf(app to counters(power = 100f, cpuUser = 500f))))
        val result = stitcher.next(
            sample(60_000, mapOf(app to counters(power = 115f, cpuUser = 530f))),
        )

        assertFalse(result.resetDetected)
        assertEquals(15f, result.deltas.getValue(app).powerMah)
        assertEquals(30f, result.deltas.getValue(app).cpuUserMs)
    }

    @Test
    fun `a power-only decrease is a heuristic correction, not a reset`() {
        val stitcher = ContinuousStitcher()
        stitcher.next(sample(0, mapOf(app to counters(power = 100f, cpuUser = 500f))))
        val result = stitcher.next(
            sample(60_000, mapOf(app to counters(power = 99.9f, cpuUser = 530f))),
        )

        assertFalse(result.resetDetected)
        assertEquals(-0.1f, result.deltas.getValue(app).powerMah!!, 0.0001f)
        assertEquals(30f, result.deltas.getValue(app).cpuUserMs)
    }

    @Test
    fun `a CPU decrease marks a reset and counts post-reset usage`() {
        val stitcher = ContinuousStitcher()
        stitcher.next(sample(0, mapOf(app to counters(power = 100f, cpuUser = 500f))))
        val result = stitcher.next(
            sample(60_000, mapOf(app to counters(power = 3f, cpuUser = 20f))),
        )

        assertTrue(result.resetDetected)
        assertEquals(ContinuousResetReason.COUNTER_REBASE, result.resetReason)
        assertEquals(3f, result.deltas.getValue(app).powerMah)
        assertEquals(20f, result.deltas.getValue(app).cpuUserMs)
    }

    @Test
    fun `missing fields are carried instead of becoming zero`() {
        val stitcher = ContinuousStitcher()
        stitcher.next(sample(0, mapOf(app to counters(power = 100f, cpuUser = 500f))))
        val missing = stitcher.next(
            sample(60_000, mapOf(app to ContinuousCounters(powerMah = 105f))),
        )
        assertEquals(5f, missing.deltas.getValue(app).powerMah)
        assertNull(missing.deltas.getValue(app).cpuUserMs)

        val restored = stitcher.next(
            sample(120_000, mapOf(app to counters(power = 110f, cpuUser = 540f))),
        )
        assertEquals(5f, restored.deltas.getValue(app).powerMah)
        assertEquals(40f, restored.deltas.getValue(app).cpuUserMs)
    }

    @Test
    fun `an app first seen mid-session starts at its current value`() {
        val stitcher = ContinuousStitcher()
        stitcher.next(sample(0, mapOf(app to counters(power = 100f))))
        val firstSeen = stitcher.next(
            sample(60_000, mapOf(app to counters(power = 110f), other to counters(power = 50f))),
        )
        assertNull(firstSeen.deltas[other])
        assertEquals(50f, firstSeen.changedCounters.getValue(other).powerMah)

        val next = stitcher.next(
            sample(120_000, mapOf(app to counters(power = 120f), other to counters(power = 55f))),
        )
        assertEquals(5f, next.deltas.getValue(other).powerMah)
    }

    @Test
    fun `a first-seen app is counted when stats started with the session`() {
        val stitcher = ContinuousStitcher()
        stitcher.next(
            ContinuousSample(
                timestampMs = 100_000,
                batteryLevel = 80,
                charging = false,
                startClockMs = 99_000,
                apps = mapOf(app to counters(power = 100f)),
            ),
        )
        val result = stitcher.next(
            ContinuousSample(
                timestampMs = 160_000,
                batteryLevel = 79,
                charging = false,
                startClockMs = 99_000,
                apps = mapOf(
                    app to counters(power = 110f),
                    other to counters(power = 50f),
                ),
            ),
        )

        assertEquals(50f, result.deltas.getValue(other).powerMah)
    }

    @Test
    fun `a first-seen app is a baseline when stats predate the session`() {
        val stitcher = ContinuousStitcher()
        stitcher.next(
            ContinuousSample(
                timestampMs = 1_000_000,
                batteryLevel = 80,
                charging = false,
                startClockMs = 0,
                apps = mapOf(app to counters(power = 100f)),
            ),
        )
        val result = stitcher.next(
            ContinuousSample(
                timestampMs = 1_060_000,
                batteryLevel = 79,
                charging = false,
                startClockMs = 0,
                apps = mapOf(
                    app to counters(power = 110f),
                    other to counters(power = 50f),
                ),
            ),
        )

        assertNull(result.deltas[other])
    }

    @Test
    fun `many power decreases with stable CPU are not a reset`() {
        val apps = (0 until 10).associate { index ->
            ContinuousAppKey(1000 + index, "com.example.app$index") to
                counters(power = 100f + index, cpuUser = 1000f)
        }
        val stitcher = ContinuousStitcher()
        stitcher.next(sample(0, apps))
        val jittered = apps.mapValues { (_, values) ->
            values.copy(
                powerMah = values.powerMah!! - 0.1f,
                cpuUserMs = values.cpuUserMs!! + 10f,
            )
        }
        val result = stitcher.next(sample(60_000, jittered))

        assertFalse(result.resetDetected)
        assertEquals(10, result.deltas.size)
        assertTrue(result.deltas.values.all { (it.powerMah ?: 0f) < 0f })
    }

    @Test
    fun `a start clock change is reported as a reset`() {
        val stitcher = ContinuousStitcher()
        stitcher.next(
            ContinuousSample(
                timestampMs = 0,
                batteryLevel = 80,
                charging = false,
                startClockMs = 1000,
                apps = mapOf(app to counters(power = 100f)),
            ),
        )
        val result = stitcher.next(
            ContinuousSample(
                timestampMs = 60_000,
                batteryLevel = 79,
                charging = false,
                startClockMs = 2000,
                apps = mapOf(app to counters(power = 105f)),
            ),
        )

        assertTrue(result.resetDetected)
        assertEquals(ContinuousResetReason.START_CLOCK, result.resetReason)
        assertEquals(5f, result.deltas.getValue(app).powerMah)
    }

    @Test
    fun `a majority CPU drop marks a reset boundary`() {
        val stitcher = ContinuousStitcher()
        val baseline = mapOf(
            app to counters(power = 100f, cpuUser = 500f),
            other to counters(power = 200f, cpuUser = 600f),
            ContinuousAppKey(1002, "com.example.third") to counters(power = 300f, cpuUser = 700f),
        )
        stitcher.next(sample(0, baseline))
        val reset = mapOf(
            app to counters(power = 2f, cpuUser = 20f),
            other to counters(power = 3f, cpuUser = 30f),
            ContinuousAppKey(1002, "com.example.third") to counters(power = 4f, cpuUser = 40f),
        )
        val result = stitcher.next(sample(60_000, reset))

        assertTrue(result.resetDetected)
        assertEquals(ContinuousResetReason.COUNTER_REBASE, result.resetReason)
        assertEquals(2f, result.deltas.getValue(app).powerMah)
    }

    @Test
    fun `a saved snapshot can resume stitching`() {
        val first = ContinuousStitcher()
        first.next(sample(0, mapOf(app to counters(power = 100f))))
        val snapshot = first.next(sample(60_000, mapOf(app to counters(power = 110f)))).snapshot

        val resumed = ContinuousStitcher(
            lastCounters = snapshot.counters.toMutableMap(),
            lastStartClockMs = snapshot.startClockMs,
            initialized = true,
        )
        val result = resumed.next(sample(120_000, mapOf(app to counters(power = 125f))))

        assertEquals(15f, result.deltas.getValue(app).powerMah)
    }

    private fun sample(
        timestampMs: Long,
        apps: Map<ContinuousAppKey, ContinuousCounters>,
    ): ContinuousSample = ContinuousSample(
        timestampMs = timestampMs,
        batteryLevel = 80,
        charging = false,
        apps = apps,
    )

    private fun counters(
        power: Float? = null,
        cpuUser: Float? = null,
    ): ContinuousCounters = ContinuousCounters(
        powerMah = power,
        cpuUserMs = cpuUser,
    )
}

package com.leekleak.batteryarcheologist.ui.apps

import com.leekleak.batteryarcheologist.core.continuous.ContinuousAppKey
import com.leekleak.batteryarcheologist.core.continuous.ContinuousAppTotals
import com.leekleak.batteryarcheologist.core.continuous.ContinuousSeriesPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PinnedUsageModelTest {

    @Test
    fun `interval series needs two points`() {
        assertTrue(intervalSeries(emptyList()).isEmpty())
        assertTrue(intervalSeries(listOf(point(0, 5f))).isEmpty())
    }

    @Test
    fun `interval series divides deltas by elapsed minutes`() {
        val points = listOf(
            point(0, 0f),
            point(60_000, 3f),
            point(180_000, 9f),
        )

        val intervals = intervalSeries(points)

        assertEquals(listOf(60_000L, 180_000L), intervals.map { it.timestampMs })
        assertEquals(listOf(3f, 3f), intervals.map { it.value })
    }

    @Test
    fun `interval series clamps heuristic corrections to zero`() {
        // The cumulative series can dip when the system corrects a power
        // estimate. That interval has no attributable usage; it must not turn
        // the new cumulative value into a fake spike.
        val intervals = intervalSeries(
            listOf(
                point(0, 10f),
                point(60_000, 2f),
            ),
        )

        assertEquals(listOf(0f), intervals.map { it.value })
    }

    @Test
    fun `interval series keeps a large upward jump as the full delta`() {
        val intervals = intervalSeries(
            listOf(
                point(0, 5f),
                point(60_000, 105f),
            ),
        )

        assertEquals(listOf(100f), intervals.map { it.value })
    }

    @Test
    fun `interval series guards flat counters and non-positive intervals`() {
        assertEquals(
            listOf(0f),
            intervalSeries(listOf(point(0, 4f), point(60_000, 4f))).map { it.value },
        )
        assertEquals(
            listOf(0f, 0f),
            intervalSeries(
                listOf(
                    point(60_000, 4f),
                    point(0, 8f),
                    point(0, 12f),
                ),
            ).map { it.value },
        )
    }

    @Test
    fun `series for mode converts every series and keeps keys`() {
        val series = mapOf(
            "com.example.video" to listOf(point(0, 1f), point(60_000, 4f)),
            "com.example.music" to listOf(point(0, 2f), point(120_000, 6f)),
            "com.example.empty" to emptyList(),
        )

        assertEquals(series, seriesForMode(series, PinnedUsageMode.CUMULATIVE))

        val intervals = seriesForMode(series, PinnedUsageMode.INTERVAL)
        assertEquals(series.keys, intervals.keys)
        assertEquals(listOf(3f), intervals.getValue("com.example.video").map { it.value })
        assertEquals(listOf(2f), intervals.getValue("com.example.music").map { it.value })
        assertTrue(intervals.getValue("com.example.empty").isEmpty())
    }

    @Test
    fun `power totals sum multiple uids for one package`() {
        val firstVideo = key(1000, "com.example.video")
        val secondVideo = key(1001, "com.example.video")
        val music = key(2000, "com.example.music")
        val totals = mapOf(
            firstVideo to total(firstVideo, 1.5f),
            secondVideo to total(secondVideo, 2.5f),
            music to total(music, 0.7f),
        )

        val byPackage = powerTotalsByPackage(totals)

        assertEquals(4.0f, byPackage.getValue("com.example.video"), 0.001f)
        assertEquals(0.7f, byPackage.getValue("com.example.music"), 0.001f)
    }

    @Test
    fun `value at the cursor uses the last point at or before it`() {
        val points = listOf(
            point(0, 0f),
            point(60_000, 3f),
            point(120_000, 7f),
        )

        assertNull(valueAt(points, -1))
        assertEquals(0f, valueAt(points, 0)!!, 0.001f)
        assertEquals(0f, valueAt(points, 30_000)!!, 0.001f)
        assertEquals(3f, valueAt(points, 60_000)!!, 0.001f)
        assertEquals(7f, valueAt(points, 500_000)!!, 0.001f)
        assertNull(valueAt(emptyList(), 0))
    }

    private fun point(timestampMs: Long, value: Float) =
        ContinuousSeriesPoint(timestampMs = timestampMs, value = value)

    private fun key(uid: Int, packageName: String) = ContinuousAppKey(
        uid = uid,
        packageName = packageName,
    )

    private fun total(key: ContinuousAppKey, powerMah: Float) = ContinuousAppTotals(
        key = key,
        powerMah = powerMah,
        powerObserved = true,
        cpuUserMs = 0f,
        cpuSystemMs = 0f,
        foregroundMs = 0f,
        wakeups = 0f,
    )
}

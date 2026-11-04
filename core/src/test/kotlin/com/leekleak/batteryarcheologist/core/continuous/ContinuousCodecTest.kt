package com.leekleak.batteryarcheologist.core.continuous

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ContinuousCodecTest {
    private val app = ContinuousAppKey(1000, "com.example.app")
    private val odd = ContinuousAppKey(1001, "com.example.odd package?x=1")

    @Test
    fun `record round-trips counters and metadata`() {
        val record = ContinuousRecord(
            timestampMs = 123_456L,
            batteryLevel = 87,
            charging = true,
            resetDetected = true,
            resetReason = ContinuousResetReason.START_CLOCK,
            error = "failed\twith newline\nand tab",
            statsStartClockMs = 456L,
            appCounters = mapOf(
                app to ContinuousCounters(
                    powerMah = 12.5f,
                    cpuUserMs = 100f,
                    cpuSystemMs = 20f,
                    foregroundMs = 30f,
                    wakeups = 4f,
                ),
                odd to ContinuousCounters(powerMah = 0f),
            ),
        )

        val encoded = ContinuousCodec.encodeRecord(record)
        val decoded = ContinuousCodec.decodeRecords(encoded)

        assertTrue(decoded.warnings.isEmpty())
        assertEquals(listOf(record), decoded.records)
    }

    @Test
    fun `v1 records without a stats start clock still decode`() {
        val v2 = ContinuousCodec.encodeRecord(
            ContinuousRecord(
                timestampMs = 2L,
                batteryLevel = 49,
                charging = false,
                statsStartClockMs = 1000L,
                appCounters = mapOf(app to ContinuousCounters(powerMah = 12f)),
            ),
        )
        val v1 = v2.lineSequence().joinToString("\n") { line ->
            if (line.startsWith("R\t")) line.substringBeforeLast('\t') else line
        }

        val decoded = ContinuousCodec.decodeRecords(v1)

        assertEquals(2L, decoded.records.single().timestampMs)
        assertEquals(null, decoded.records.single().statsStartClockMs)
        assertEquals(12f, decoded.records.single().appCounters.getValue(app).powerMah)
    }

    @Test
    fun `decoder keeps complete records when the final row is truncated`() {
        val first = ContinuousCodec.encodeRecord(
            ContinuousRecord(
                timestampMs = 1L,
                batteryLevel = 50,
                charging = false,
                appCounters = mapOf(app to ContinuousCounters(powerMah = 10f)),
            ),
        )
        val second = ContinuousCodec.encodeRecord(
            ContinuousRecord(
                timestampMs = 2L,
                batteryLevel = 49,
                charging = false,
                appCounters = mapOf(app to ContinuousCounters(powerMah = 12f)),
            ),
        )
        val truncated = second.substringBeforeLast('\n') + "\nA\t1000\tcom.example.app\t3.0"

        val decoded = ContinuousCodec.decodeRecords(first + truncated)

        assertEquals(2, decoded.records.size)
        assertEquals(1, decoded.records[0].appCounters.size)
        assertEquals(12f, decoded.records[1].appCounters.getValue(app).powerMah)
        assertTrue(decoded.warnings.any { it.contains("malformed app row") })
    }

    @Test
    fun `a row outside a record is reported and ignored`() {
        val decoded = ContinuousCodec.decodeRecords("A\t1\tapp\t1.0\t-\t-\t-\t-")

        assertTrue(decoded.records.isEmpty())
        assertTrue(decoded.warnings.single().contains("outside a record"))
    }

    @Test
    fun `snapshot round-trips`() {
        val snapshot = ContinuousCountersSnapshot(
            timestampMs = 999L,
            startClockMs = 555L,
            counters = mapOf(
                app to ContinuousCounters(powerMah = 4.5f, foregroundMs = 60f),
                odd to ContinuousCounters(cpuUserMs = 7f),
            ),
        )

        val decoded = ContinuousCodec.decodeSnapshot(ContinuousCodec.encodeSnapshot(snapshot))

        assertEquals(snapshot, decoded)
    }

    @Test
    fun `snapshot without a header is rejected`() {
        assertNull(ContinuousCodec.decodeSnapshot("A\t1\tapp\t1.0\t-\t-\t-\t-"))
    }

    @Test
    fun `null float fields are encoded as missing`() {
        val record = ContinuousRecord(
            timestampMs = 1L,
            batteryLevel = null,
            charging = null,
            appCounters = mapOf(app to ContinuousCounters(powerMah = 1f)),
        )

        val decoded = ContinuousCodec.decodeRecords(ContinuousCodec.encodeRecord(record))

        val counters = decoded.records.single().appCounters.getValue(app)
        assertEquals(1f, counters.powerMah)
        assertNull(counters.cpuUserMs)
        assertNull(decoded.records.single().batteryLevel)
        assertNull(decoded.records.single().charging)
    }
}

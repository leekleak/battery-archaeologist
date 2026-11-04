package com.leekleak.batteryarcheologist.tracking

import com.leekleak.batteryarcheologist.core.continuous.ContinuousAppKey
import com.leekleak.batteryarcheologist.proto.batterystats.BatteryStats
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ContinuousSamplerTest {
    @Test
    fun `maps app counters and start clock`() {
        val stats = BatteryStats(
            system = BatteryStats.System(
                battery = BatteryStats.System.Battery(
                    start_clock_time_msec = 1_700_000_000_000L,
                ),
            ),
            app = listOf(
                BatteryStats.App(
                    name = "com.example.app",
                    uid = 10123,
                    power_use_item = BatteryStats.App.PowerUseItem(computed_power_mah = 12.5f),
                    cpu = BatteryStats.App.Cpu(user_time_ms = 100f, system_time_ms = 20f),
                    foreground = BatteryStats.App.Foreground(total_time_msec = 60_000f),
                    apk = BatteryStats.App.Apk(wakeups = 4f),
                ),
                BatteryStats.App(name = null, uid = 1000),
            ),
        )

        val sample = ContinuousSampler.fromStats(
            stats = stats,
            timestampMs = 42L,
            battery = BatteryReading(level = 80, charging = false),
            resetMarkers = 1,
        )

        assertEquals(1_700_000_000_000L, sample.startClockMs)
        assertEquals(1, sample.resetMarkers)
        assertEquals(42L, sample.timestampMs)
        assertEquals(80, sample.batteryLevel)
        assertFalse(sample.charging!!)
        val counters = sample.apps.getValue(ContinuousAppKey(10123, "com.example.app"))
        assertEquals(12.5f, counters.powerMah)
        assertEquals(100f, counters.cpuUserMs)
        assertEquals(20f, counters.cpuSystemMs)
        assertEquals(60_000f, counters.foregroundMs)
        assertEquals(4f, counters.wakeups)
        assertEquals(1, sample.apps.size)
    }

    @Test
    fun `missing fields stay null`() {
        val stats = BatteryStats(
            app = listOf(
                BatteryStats.App(
                    name = "com.example.app",
                    uid = 1,
                    power_use_item = BatteryStats.App.PowerUseItem(computed_power_mah = 0f),
                ),
            ),
        )

        val counters = ContinuousSampler.fromStats(
            stats = stats,
            timestampMs = 0L,
            battery = BatteryReading(null, null),
        ).apps.values.single()

        assertEquals(0f, counters.powerMah)
        assertTrue(counters.cpuUserMs == null)
        assertTrue(counters.foregroundMs == null)
        assertTrue(counters.wakeups == null)
    }
}

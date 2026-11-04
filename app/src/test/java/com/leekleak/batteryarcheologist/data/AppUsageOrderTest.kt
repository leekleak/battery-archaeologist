package com.leekleak.batteryarcheologist.data

import com.leekleak.batteryarcheologist.core.analytics.AppPowerStat
import com.leekleak.batteryarcheologist.proto.batterystats.BatteryStats
import org.junit.Assert.assertEquals
import org.junit.Test

class AppUsageOrderTest {

    @Test
    fun `apps rank by power in milliamp hours`() {
        val ranked = listOf(
            usage("com.small", mah = 4f),
            usage("com.large", mah = 40f),
            usage("com.medium", mah = 12f),
        ).sortedWith(appUsageRanking)

        assertEquals(
            listOf("com.large", "com.medium", "com.small"),
            ranked.map { it.app.name },
        )
    }

    @Test
    fun `ranking survives percentages that collapsed to zero`() {
        // Unknown battery capacity: AppPowerStats reports 0% for every app, so
        // the percentage alone cannot rank anything.
        val ranked = listOf(
            usage("com.small", mah = 4f, pct = 0f),
            usage("com.large", mah = 40f, pct = 0f),
        ).sortedWith(appUsageRanking)

        assertEquals(listOf("com.large", "com.small"), ranked.map { it.app.name })
    }

    @Test
    fun `percentages do not override the milliamp hour order`() {
        val ranked = listOf(
            usage("com.low-mah-high-pct", mah = 1f, pct = 90f),
            usage("com.high-mah-low-pct", mah = 30f, pct = 1f),
        ).sortedWith(appUsageRanking)

        assertEquals(
            listOf("com.high-mah-low-pct", "com.low-mah-high-pct"),
            ranked.map { it.app.name },
        )
    }

    @Test
    fun `apps without a power estimate rank below apps with one`() {
        val ranked = listOf(
            noPower("com.minimal", cpuUserMs = 900_000f),
            usage("com.tiny", mah = 0.001f),
        ).sortedWith(appUsageRanking)

        assertEquals(listOf("com.tiny", "com.minimal"), ranked.map { it.app.name })
    }

    @Test
    fun `cpu time breaks ties between apps with equal power`() {
        val ranked = listOf(
            usage("com.idle", mah = 0f, cpuUserMs = 1_000f),
            usage("com.busy", mah = 0f, cpuUserMs = 60_000f, cpuSystemMs = 5_000f),
        ).sortedWith(appUsageRanking)

        assertEquals(listOf("com.busy", "com.idle"), ranked.map { it.app.name })
    }

    @Test
    fun `package name breaks ties when power and cpu match`() {
        val ranked = listOf(
            usage("com.beta", mah = 2f),
            usage("com.alpha", mah = 2f),
        ).sortedWith(appUsageRanking)

        assertEquals(listOf("com.alpha", "com.beta"), ranked.map { it.app.name })
    }

    private fun usage(
        name: String,
        mah: Float,
        pct: Float = 0f,
        cpuUserMs: Float = 0f,
        cpuSystemMs: Float = 0f,
    ): AppUsage = AppUsage(
        app = BatteryStats.App(
            name = name,
            cpu = BatteryStats.App.Cpu(
                user_time_ms = cpuUserMs,
                system_time_ms = cpuSystemMs,
            ),
        ),
        power = AppPowerStat(
            name = name,
            uid = 0,
            devicePowerMah = mah,
            devicePowerPct = pct,
            hasDevicePower = mah > 0f,
        ),
    )

    private fun noPower(name: String, cpuUserMs: Float): AppUsage = AppUsage(
        app = BatteryStats.App(
            name = name,
            cpu = BatteryStats.App.Cpu(user_time_ms = cpuUserMs),
        ),
        power = null,
    )
}

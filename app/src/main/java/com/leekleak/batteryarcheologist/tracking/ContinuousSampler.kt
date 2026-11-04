package com.leekleak.batteryarcheologist.tracking

import com.leekleak.batteryarcheologist.core.checkin.checkinparse.CheckinParser
import com.leekleak.batteryarcheologist.core.continuous.ContinuousAppKey
import com.leekleak.batteryarcheologist.core.continuous.ContinuousCounters
import com.leekleak.batteryarcheologist.core.continuous.ContinuousSample
import com.leekleak.batteryarcheologist.core.parse.CheckinInspector
import com.leekleak.batteryarcheologist.proto.batterystats.BatteryStats

/** Battery state read independently of the privileged checkin capture. */
data class BatteryReading(
    val level: Int?,
    val charging: Boolean?,
)

/**
 * Converts one `dumpsys batterystats --checkin` capture into the compact
 * counters consumed by the stitcher.
 *
 * Sampling uses the no-history checkin form. It contains the system and app
 * sections but not the `9,h,...` history, so reset markers are usually absent;
 * the start clock and counter decreases provide the reset signal instead.
 */
object ContinuousSampler {
    fun sample(
        raw: String,
        timestampMs: Long,
        battery: BatteryReading,
    ): ContinuousSample {
        val result = CheckinParser.parse(raw, emptyList())
        val stats = result.stats
            ?: error(result.errors.firstOrNull() ?: "Checkin parser returned no stats")
        return fromStats(
            stats = stats,
            timestampMs = timestampMs,
            battery = battery,
            resetMarkers = CheckinInspector.inspect(raw).resetEvents,
        )
    }

    internal fun fromStats(
        stats: BatteryStats,
        timestampMs: Long,
        battery: BatteryReading,
        resetMarkers: Int? = null,
    ): ContinuousSample {
        val apps = LinkedHashMap<ContinuousAppKey, ContinuousCounters>()
        for (app in stats.app) {
            val name = app.name?.takeIf { it.isNotBlank() } ?: continue
            val key = ContinuousAppKey(app.uid ?: 0, name)
            apps[key] = ContinuousCounters(
                powerMah = app.power_use_item?.computed_power_mah,
                cpuUserMs = app.cpu?.user_time_ms,
                cpuSystemMs = app.cpu?.system_time_ms,
                foregroundMs = app.foreground?.total_time_msec,
                wakeups = app.apk?.wakeups,
            )
        }
        return ContinuousSample(
            timestampMs = timestampMs,
            batteryLevel = battery.level,
            charging = battery.charging,
            startClockMs = stats.system?.battery?.start_clock_time_msec,
            resetMarkers = resetMarkers,
            apps = apps,
        )
    }
}

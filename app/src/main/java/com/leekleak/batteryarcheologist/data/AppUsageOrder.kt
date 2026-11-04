package com.leekleak.batteryarcheologist.data

/**
 * Ranking used for every per-app list: highest device power estimate first.
 *
 * Power is compared in milliamp-hours, not as a percentage of battery capacity.
 * The percentage divides every app by the same capacity, so it only ranks
 * differently when the capacity is unknown: there all percentages collapse to
 * zero and the list silently fell back to CPU time. Milliamp-hours stay
 * meaningful without a capacity, so the ranking never degrades.
 *
 * Apps without a `power_use_item` have zero mAh and are ranked below apps with
 * an estimate. CPU time and then the package name break the remaining ties, so
 * the order is deterministic for reports where many apps have no estimate.
 */
internal val appUsageRanking: Comparator<AppUsage> =
    compareByDescending<AppUsage> { it.power?.devicePowerMah ?: 0f }
        .thenByDescending { usage ->
            (usage.app.cpu?.user_time_ms ?: 0f) + (usage.app.cpu?.system_time_ms ?: 0f)
        }
        .thenBy { it.app.name.orEmpty() }

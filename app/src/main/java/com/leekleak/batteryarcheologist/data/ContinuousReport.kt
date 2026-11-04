package com.leekleak.batteryarcheologist.data

import com.leekleak.batteryarcheologist.core.continuous.ContinuousLog
import java.time.Instant

/**
 * A continuous session attached to a [ReportData].
 *
 * [log] keeps the decoded records so the Apps chart can build a series for the
 * currently pinned apps without storing a separate series for every app.
 */
data class ContinuousReport(
    val sessionName: String,
    val startedAt: Instant,
    val endedAt: Instant?,
    val active: Boolean,
    val storageBytes: Long,
    val lastError: String?,
    val log: ContinuousLog,
)

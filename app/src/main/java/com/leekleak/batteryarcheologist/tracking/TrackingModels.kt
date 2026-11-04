package com.leekleak.batteryarcheologist.tracking

import java.time.Instant
import kotlinx.coroutines.flow.StateFlow

/**
 * UI-facing state of continuous tracking.
 *
 * [Active] means the foreground service is sampling. [Interrupted] means a
 * session is still marked active on disk but no service is running (for
 * example after a force-stop or a reboot); the user can resume or finish it.
 */
sealed interface TrackingStatus {
    data object Idle : TrackingStatus

    data class Starting(val sessionName: String? = null) : TrackingStatus

    data class Active(
        val sessionName: String,
        val startedAt: Instant,
        val sampleCount: Int,
        val resetCount: Int,
        val lastSampleAt: Instant?,
        val batteryLevel: Int?,
        val lastError: String?,
    ) : TrackingStatus

    data class Stopping(val sessionName: String) : TrackingStatus

    data class Interrupted(
        val sessionName: String,
        val startedAt: Instant,
        val sampleCount: Int,
        val resetCount: Int,
        val lastSampleAt: Instant?,
        val batteryLevel: Int?,
        val lastError: String?,
    ) : TrackingStatus

    data class Failed(val message: String) : TrackingStatus
}

/**
 * Entry point used by the view model and the foreground service.
 *
 * Implementations own the session store and the Shizuku capture path. The
 * service calls [start]/[stop] indirectly through intents, while the UI uses
 * this interface for status and actions.
 */
interface ContinuousTrackingController {
    val status: StateFlow<TrackingStatus>

    /** Re-reads the on-disk session so a stale active session becomes Interrupted. */
    fun refresh()

    /** Starts a new session, or resumes the active session if one exists. */
    fun start()

    /** Stops the running session and marks it ended. */
    fun stop()

    /** Resumes an interrupted session without creating a new one. */
    fun resume()
}

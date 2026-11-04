package com.leekleak.batteryarcheologist.tracking

import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import com.leekleak.batteryarcheologist.BatteryArcheologistApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import timber.log.Timber

/**
 * Hosts the continuous sampling loop and its ongoing notification.
 *
 * `specialUse` is deliberate: `dataSync` foreground services are limited to a
 * total of six hours per 24 hours on Android 15+, which cannot cover a full
 * day. This service performs local, on-device sampling only.
 */
class ContinuousTrackingService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var manager: ContinuousTrackingManager
    private var statusJob: Job? = null

    override fun onCreate() {
        super.onCreate()
        manager = (application as BatteryArcheologistApp).trackingManager
        ContinuousTrackingNotification.createChannel(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                manager.onStopRequested()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }

            else -> {
                if (!startForegroundCompat()) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                manager.onServiceStarted(
                    createIfMissing = intent?.action == ACTION_START,
                )
                if (manager.status.value is TrackingStatus.Idle) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                    return START_NOT_STICKY
                }
                observeStatus()
                manager.startLoop(scope)
                return START_STICKY
            }
        }
    }

    override fun onDestroy() {
        statusJob?.cancel()
        scope.cancel()
        manager.onServiceDestroyed()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun observeStatus() {
        if (statusJob?.isActive == true) return
        statusJob = scope.launch {
            manager.status.collect { status ->
                ContinuousTrackingNotification.update(this@ContinuousTrackingService, status)
                if (status is TrackingStatus.Failed) {
                    Timber.w("Continuous tracking failed: %s", status.message)
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            }
        }
    }

    private fun startForegroundCompat(): Boolean {
        val notification = ContinuousTrackingNotification.build(this, manager.status.value)
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(
                    ContinuousTrackingNotification.NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
                )
            } else {
                startForeground(
                    ContinuousTrackingNotification.NOTIFICATION_ID,
                    notification,
                )
            }
        }.onFailure {
            Timber.w(it, "Unable to enter continuous tracking foreground")
        }.isSuccess
    }

    companion object {
        const val ACTION_START =
            "com.leekleak.batteryarcheologist.action.START_TRACKING"
        const val ACTION_STOP =
            "com.leekleak.batteryarcheologist.action.STOP_TRACKING"
        const val ACTION_RESUME =
            "com.leekleak.batteryarcheologist.action.RESUME_TRACKING"
    }
}

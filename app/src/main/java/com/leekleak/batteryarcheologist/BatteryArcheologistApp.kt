package com.leekleak.batteryarcheologist

import android.app.Application
import android.content.Intent
import androidx.core.content.ContextCompat
import coil3.ImageLoader
import coil3.SingletonImageLoader
import com.leekleak.batteryarcheologist.tracking.BatteryReader
import com.leekleak.batteryarcheologist.tracking.ContinuousSessionStore
import com.leekleak.batteryarcheologist.tracking.ContinuousTrackingManager
import com.leekleak.batteryarcheologist.tracking.ContinuousTrackingService
import com.leekleak.batteryarcheologist.ui.apps.AppIconFetcher
import com.leekleak.batteryarcheologist.ui.apps.AppIconKeyer
import com.leekleak.shizuku.ShizukuGateway
import java.io.File
import timber.log.Timber

class BatteryArcheologistApp : Application() {
    lateinit var gateway: ShizukuGateway
        private set

    lateinit var trackingManager: ContinuousTrackingManager
        private set

    override fun onCreate() {
        super.onCreate()
        if (BuildConfig.DEBUG) {
            Timber.plant(Timber.DebugTree())
        }
        SingletonImageLoader.setSafe { context ->
            ImageLoader.Builder(context)
                .components {
                    add(AppIconFetcher.Factory())
                    add(AppIconKeyer())
                }
                .build()
        }
        gateway = ShizukuGateway(
            context = this,
            debuggable = BuildConfig.DEBUG,
            versionCode = BuildConfig.VERSION_CODE,
        )
        trackingManager = ContinuousTrackingManager(
            store = ContinuousSessionStore(File(filesDir, "reports")),
            capture = {
                gateway.captureCheckin(includeHistory = false, timeoutSeconds = 45)
            },
            readBattery = { BatteryReader.read(this) },
            startService = {
                ContextCompat.startForegroundService(
                    this,
                    Intent(this, ContinuousTrackingService::class.java)
                        .setAction(ContinuousTrackingService.ACTION_START),
                )
            },
            stopService = {
                this@BatteryArcheologistApp.startService(
                    Intent(this, ContinuousTrackingService::class.java)
                        .setAction(ContinuousTrackingService.ACTION_STOP),
                )
            },
        )
    }
}

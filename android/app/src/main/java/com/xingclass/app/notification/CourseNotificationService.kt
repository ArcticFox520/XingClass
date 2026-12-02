package com.xingclass.app.notification

import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.ServiceCompat
import com.xingclass.app.XingClassApp
import com.xingclass.app.core.LogEvents
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Foreground service that keeps course notification scheduling reliable while a course is
 * upcoming/current. The notification itself is the foreground notification (same fixed id), so
 * there is never a second "service is running" notification.
 *
 * The loop sleeps until the next computed boundary instead of polling every second.
 */
class CourseNotificationService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var loop: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        container()?.logger?.event(LogEvents.KEEP_ALIVE_STARTED)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val container = container() ?: run {
            stopSelf()
            return START_NOT_STICKY
        }
        val title = intent?.getStringExtra(EXTRA_TITLE)
        val body = intent?.getStringExtra(EXTRA_BODY)
        if (title.isNullOrBlank() || body.isNullOrBlank()) {
            stopSelf()
            return START_NOT_STICKY
        }

        val notification = container.notificationManager.build(title, body)
        try {
            ServiceCompat.startForeground(
                this,
                container.notificationManager.notificationId,
                notification,
                foregroundServiceType(),
            )
        } catch (e: Throwable) {
            // A rejected foreground start must degrade to the alarm path, never crash the app.
            container.logger.failure(LogEvents.KEEP_ALIVE_PERMISSION_MISSING, e)
            stopSelf()
            return START_NOT_STICKY
        }

        loop?.cancel()
        loop = scope.launch {
            while (isActive) {
                val delayMillis = container.notificationCoordinator.onServiceTick() ?: break
                delay(delayMillis)
            }
            runCatching {
                ServiceCompat.stopForeground(this@CourseNotificationService, ServiceCompat.STOP_FOREGROUND_REMOVE)
            }
            stopSelf()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        loop?.cancel()
        scope.cancel()
        container()?.logger?.event(LogEvents.KEEP_ALIVE_STOPPED)
        super.onDestroy()
    }

    private fun foregroundServiceType(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }

    private fun container() = (application as? XingClassApp)?.container

    companion object {
        const val EXTRA_TITLE = "course_notification_title"
        const val EXTRA_BODY = "course_notification_body"
    }
}

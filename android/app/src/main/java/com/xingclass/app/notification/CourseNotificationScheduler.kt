package com.xingclass.app.notification

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.xingclass.app.core.Logger
import com.xingclass.app.domain.notification.NotificationScheduler

/**
 * Backup wake-up for course boundaries.
 *
 * Uses `setAndAllowWhileIdle` (inexact) deliberately: the app does not request the special
 * "alarms & reminders" permission, and the foreground service provides exact timing while it is
 * alive. After a process death the system alarm still restarts evaluation, possibly a few minutes
 * late instead of not at all.
 */
class CourseNotificationScheduler(
    private val context: Context,
    private val logger: Logger,
) : NotificationScheduler {

    override fun scheduleAt(triggerAtMillis: Long) {
        val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return
        val trigger = triggerAtMillis.coerceAtLeast(System.currentTimeMillis() + MIN_DELAY_MS)
        runCatching {
            alarmManager.setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                trigger,
                pendingIntent(),
            )
        }.onFailure { logger.failure("COURSE_NOTIFICATION_FAILED", it) }
    }

    override fun cancel() {
        val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return
        runCatching { alarmManager.cancel(pendingIntent()) }
    }

    private fun pendingIntent(): PendingIntent = PendingIntent.getBroadcast(
        context,
        REQUEST_CODE,
        Intent(context, CourseNotificationReceiver::class.java)
            .setAction(CourseNotificationReceiver.ACTION_REEVALUATE),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private companion object {
        const val REQUEST_CODE = 0x5845
        const val MIN_DELAY_MS = 1_000L
    }
}

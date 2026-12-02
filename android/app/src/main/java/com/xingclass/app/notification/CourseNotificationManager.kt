package com.xingclass.app.notification

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.xingclass.app.MainActivity
import com.xingclass.app.R
import com.xingclass.app.core.LogEvents
import com.xingclass.app.core.Logger
import com.xingclass.app.domain.model.Course
import com.xingclass.app.domain.model.NotificationCourseState
import com.xingclass.app.domain.model.NotificationKind

/** Rendered notification copy, kept separate so it can be logged/tested without Android. */
data class CourseNotificationContent(
    val title: String,
    val body: String,
)

/**
 * Android presentation of the single course notification.
 *
 * Identity is fixed: every update reuses [NOTIFICATION_ID], so the tray never accumulates one
 * notification per course. The channel is created once and is silent / non-vibrating: it is a
 * persistent information surface, not an alarm.
 */
class CourseNotificationManager(
    private val context: Context,
    private val logger: Logger,
) {

    val notificationId: Int = NOTIFICATION_ID

    init {
        ensureChannel()
    }

    fun isEnabled(): Boolean =
        runCatching { NotificationManagerCompat.from(context).areNotificationsEnabled() }
            .getOrDefault(false)

    fun content(state: NotificationCourseState): CourseNotificationContent? {
        val course = state.course ?: return null
        val time = when (state.kind) {
            NotificationKind.CURRENT -> {
                val end = state.endTime
                if (end.isNullOrBlank()) state.startTime.orEmpty() else "${state.startTime} - $end"
            }

            NotificationKind.UPCOMING, NotificationKind.NONE -> state.startTime.orEmpty()
        }
        val title = context.getString(
            if (state.kind == NotificationKind.CURRENT) {
                R.string.notification_current_title
            } else {
                R.string.notification_upcoming_title
            },
            course.title,
        )
        val body = buildBody(course, time)
        return CourseNotificationContent(title = title, body = body)
    }

    fun build(title: String, body: String): Notification =
        NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_course)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(openScheduleIntent())
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setShowWhen(false)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()

    fun show(content: CourseNotificationContent): Boolean {
        if (!isEnabled()) return false
        return try {
            NotificationManagerCompat.from(context).notify(notificationId, build(content.title, content.body))
            true
        } catch (e: SecurityException) {
            logger.failure(LogEvents.COURSE_NOTIFICATION_FAILED, e)
            false
        } catch (e: Throwable) {
            logger.failure(LogEvents.COURSE_NOTIFICATION_FAILED, e)
            false
        }
    }

    fun cancel() {
        runCatching { NotificationManagerCompat.from(context).cancel(notificationId) }
    }

    private fun buildBody(course: Course, time: String): String {
        val parts = buildList {
            if (time.isNotBlank()) add(time)
            course.location?.takeIf { it.isNotBlank() }?.let(::add)
            course.teacher?.takeIf { it.isNotBlank() }?.let(::add)
        }
        return if (parts.isEmpty()) course.title else parts.joinToString(" · ")
    }

    private fun openScheduleIntent(): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(MainActivity.EXTRA_FOCUS_TODAY, true)
        }
        return PendingIntent.getActivity(
            context,
            REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun ensureChannel() {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = context.getString(R.string.notification_channel_description)
            setSound(null, null)
            enableVibration(false)
            enableLights(false)
            setShowBadge(false)
            lockscreenVisibility = Notification.VISIBILITY_PRIVATE
        }
        manager.createNotificationChannel(channel)
    }

    companion object {
        /** Fixed identity: course changes update this notification instead of creating new ones. */
        const val NOTIFICATION_ID = 0x5843
        const val CHANNEL_ID = "course_schedule"
        private const val REQUEST_CODE = 0x5844
    }
}

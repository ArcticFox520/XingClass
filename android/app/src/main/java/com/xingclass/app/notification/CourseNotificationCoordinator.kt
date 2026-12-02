package com.xingclass.app.notification

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.xingclass.app.core.AppClock
import com.xingclass.app.core.LogEvents
import com.xingclass.app.core.Logger
import com.xingclass.app.domain.model.NotificationKind
import com.xingclass.app.domain.notification.CourseNotificationCalculator
import com.xingclass.app.domain.notification.NotificationScheduler
import com.xingclass.app.domain.repository.CourseRepository
import com.xingclass.app.domain.repository.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.ZoneId

/**
 * Connects the pure calculator to Android: reads the active source's current-week cache, posts or
 * cancels the single notification, schedules the next boundary and (when needed) starts the
 * foreground service.
 *
 * No HTTP happens here; the notification is derived from the cached schedule and can therefore
 * work entirely offline.
 */
class CourseNotificationCoordinator(
    private val context: Context,
    private val repository: CourseRepository,
    private val calculator: CourseNotificationCalculator,
    private val manager: CourseNotificationManager,
    private val scheduler: NotificationScheduler,
    private val settings: SettingsRepository,
    private val clock: AppClock,
    private val logger: Logger,
    private val scope: CoroutineScope,
) {

    private val lock = Mutex()

    fun launchReevaluate() {
        scope.launch { reevaluate() }
    }

    suspend fun onAppStarted() = reevaluate()

    suspend fun onCoursesChanged(@Suppress("UNUSED_PARAMETER") dataSourceId: String) = reevaluate()

    /** Entry point for app start, alarms and boot. May start/stop the foreground service. */
    suspend fun reevaluate() {
        apply(manageService = true)
    }

    /**
     * Called by the foreground service loop. Returns the delay until the next evaluation, or null
     * when the service should stop.
     */
    suspend fun onServiceTick(): Long? = apply(manageService = false)

    private suspend fun apply(manageService: Boolean): Long? = lock.withLock {
        if (!settings.notificationsEnabled.value) {
            cancelEverything(manageService)
            return@withLock null
        }
        if (!manager.isEnabled()) {
            // Permission revoked: never crash, keep the cache and stop trying to post.
            manager.cancel()
            scheduler.cancel()
            if (manageService) stopService()
            return@withLock null
        }

        val snapshot = repository.getCurrentWeekCourses()
        val state = calculator.calculate(
            courses = snapshot?.courses.orEmpty(),
            lessonTimes = snapshot?.lessonTimes.orEmpty(),
            now = clock.now(),
        )
        val nextChangeMillis = state.nextChangeAt?.toEpochMillis()
        val content = manager.content(state)

        if (state.kind == NotificationKind.NONE || content == null) {
            manager.cancel()
            scheduler.scheduleAt(nextChangeMillis ?: clock.nowMillis() + ONE_DAY_MS)
            if (manageService) stopService()
            logger.event(LogEvents.COURSE_NOTIFICATION_CANCELLED)
            // Inside the service loop NONE means "stop"; elsewhere the delay is unused.
            return@withLock if (manageService) {
                nextChangeMillis?.minus(clock.nowMillis())?.coerceAtLeast(MIN_DELAY_MS)
            } else {
                null
            }
        }

        val posted = manager.show(content)
        if (nextChangeMillis != null) scheduler.scheduleAt(nextChangeMillis)
        if (manageService && posted) startService(content)
        logger.event(
            when (state.kind) {
                NotificationKind.CURRENT -> LogEvents.COURSE_NOTIFICATION_CURRENT
                NotificationKind.UPCOMING -> LogEvents.COURSE_NOTIFICATION_UPCOMING
                NotificationKind.NONE -> LogEvents.COURSE_NOTIFICATION_CANCELLED
            },
        )
        return@withLock nextChangeMillis?.minus(clock.nowMillis())?.coerceAtLeast(MIN_DELAY_MS)
    }

    private fun cancelEverything(manageService: Boolean) {
        manager.cancel()
        scheduler.cancel()
        if (manageService) stopService()
    }

    private fun startService(content: CourseNotificationContent) {
        val intent = Intent(context, CourseNotificationService::class.java)
            .putExtra(CourseNotificationService.EXTRA_TITLE, content.title)
            .putExtra(CourseNotificationService.EXTRA_BODY, content.body)
        try {
            ContextCompat.startForegroundService(context, intent)
        } catch (e: Throwable) {
            // Android 12+ may reject a background FGS start; the notification was still posted and
            // the inexact alarm remains scheduled, so this is a degradation, not a failure.
            logger.failure(LogEvents.COURSE_NOTIFICATION_FAILED, e)
        }
    }

    private fun stopService() {
        runCatching { context.stopService(Intent(context, CourseNotificationService::class.java)) }
    }

    private fun java.time.LocalDateTime.toEpochMillis(): Long =
        atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    private companion object {
        const val MIN_DELAY_MS = 1_000L
        const val ONE_DAY_MS = 24L * 60L * 60L * 1000L
    }
}

package com.xingclass.app.domain.notification

/**
 * Platform-neutral scheduling contract. The Android implementation uses AlarmManager; the pure
 * logic/tests never touch Android framework classes.
 */
interface NotificationScheduler {
    fun scheduleAt(triggerAtMillis: Long)

    fun cancel()
}

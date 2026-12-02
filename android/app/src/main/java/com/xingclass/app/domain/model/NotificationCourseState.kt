package com.xingclass.app.domain.model

import java.time.LocalDateTime

/** The three states a course notification can have. */
enum class NotificationKind {
    /** No course is running; the next course of today is shown. */
    UPCOMING,

    CURRENT,

    /** No course today, or every course of today has ended: cancel the notification. */
    NONE,
}

/**
 * Result of evaluating the schedule at one instant.
 *
 * @param course the current or next course (null for [NotificationKind.NONE])
 * @param startTime display clock time from the schedule payload, e.g. "09:00"
 * @param endTime display clock time; null when the source has no end time
 * @param nextChangeAt the next instant the state can change; null for [NotificationKind.NONE]
 */
data class NotificationCourseState(
    val kind: NotificationKind,
    val course: Course? = null,
    val startTime: String? = null,
    val endTime: String? = null,
    val nextChangeAt: LocalDateTime? = null,
) {
    companion object {
        val NONE = NotificationCourseState(NotificationKind.NONE)
    }
}

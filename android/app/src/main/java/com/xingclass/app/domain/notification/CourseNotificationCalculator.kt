package com.xingclass.app.domain.notification

import com.xingclass.app.domain.model.Course
import com.xingclass.app.domain.model.NotificationCourseState
import com.xingclass.app.domain.model.NotificationKind
import com.xingclass.app.domain.model.PeriodTime
import com.xingclass.app.domain.model.PeriodTimes
import java.time.LocalDateTime

/**
 * Pure evaluation of "what should the course notification show right now".
 *
 * Rules:
 * - a course is running when `start <= now < end` (start inclusive, end exclusive);
 * - otherwise the first course that starts later today is "upcoming";
 * - otherwise (no course today, or every course ended) the state is NONE and the notification
 *   must be cancelled.
 *
 * [NotificationCourseState.nextChangeAt] is the next instant at which the answer can change
 * (a start or an end), so callers can sleep/alarm instead of polling. When nothing is left today
 * it points at the next midnight, which lets the next day's notification appear.
 *
 * Overlapping courses are ordered deterministically by start, then longest duration, then title.
 * Courses with missing/invalid clock data are ignored rather than guessed.
 */
class CourseNotificationCalculator {

    fun calculate(
        courses: List<Course>,
        lessonTimes: List<String>,
        now: LocalDateTime,
    ): NotificationCourseState {
        val times = PeriodTimes.parse(lessonTimes)
        val todayIndex = now.dayOfWeek.value - 1
        val nowMinute = now.hour * MINUTES_PER_HOUR + now.minute

        val today = courses.asSequence()
            .filter { it.day == todayIndex }
            .mapNotNull { course -> course.toEntry(times) }
            .sortedWith(
                compareBy(
                    { it.startMinute },
                    { -it.endMinute },
                    { it.course.title },
                    { it.course.id },
                ),
            )
            .toList()

        val current = today.firstOrNull { nowMinute >= it.startMinute && nowMinute < it.endMinute }
        if (current != null) {
            return NotificationCourseState(
                kind = NotificationKind.CURRENT,
                course = current.course,
                startTime = current.startTime,
                endTime = current.endTime,
                nextChangeAt = now.toLocalDate().atMinuteOfDay(current.endMinute),
            )
        }

        val next = today.firstOrNull { it.startMinute > nowMinute }
        if (next != null) {
            return NotificationCourseState(
                kind = NotificationKind.UPCOMING,
                course = next.course,
                startTime = next.startTime,
                endTime = next.endTime,
                nextChangeAt = now.toLocalDate().atMinuteOfDay(next.startMinute),
            )
        }

        return NotificationCourseState(
            kind = NotificationKind.NONE,
            nextChangeAt = now.toLocalDate().plusDays(1).atStartOfDay(),
        )
    }

    private fun Course.toEntry(times: List<PeriodTime?>): Entry? {
        val period = PeriodTimes.forCourse(this, times) ?: return null
        val start = PeriodTimes.minutesOf(period.start) ?: return null
        val end = PeriodTimes.minutesOf(period.end) ?: return null
        if (end <= start) return null
        return Entry(this, start, end, period.start, period.end)
    }

    private fun java.time.LocalDate.atMinuteOfDay(minuteOfDay: Int): LocalDateTime = atTime(
        minuteOfDay / MINUTES_PER_HOUR,
        minuteOfDay % MINUTES_PER_HOUR,
    )

    private data class Entry(
        val course: Course,
        val startMinute: Int,
        val endMinute: Int,
        val startTime: String,
        val endTime: String,
    )

    private companion object {
        const val MINUTES_PER_HOUR = 60
    }
}

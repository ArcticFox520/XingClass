package com.xingclass.app.domain.notification

import com.xingclass.app.domain.model.Course
import com.xingclass.app.domain.model.NotificationKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

class CourseNotificationCalculatorTest {

    private val calculator = CourseNotificationCalculator()
    private val monday: LocalDate = LocalDate.of(2026, 12, 7)

    /** 45-minute periods with 5-minute breaks; a 2-period course runs 09:00-10:45. */
    private val times = listOf(
        "09:00-09:45",
        "09:50-10:45",
        "11:00-11:45",
        "11:50-12:35",
        "14:00-14:45",
        "14:50-15:35",
        "15:55-16:40",
        "16:45-17:30",
        "18:30-19:15",
        "19:20-20:05",
    )

    private fun at(hour: Int, minute: Int, second: Int = 0): LocalDateTime =
        monday.atTime(hour, minute, second)

    private fun course(
        id: String = "c",
        day: Int = 0,
        start: Int = 1,
        span: Int = 2,
        title: String = "大学物理",
        location: String? = "教学楼 A201",
        teacher: String? = "张老师",
    ) = Course(
        id = id,
        day = day,
        start = start,
        span = span,
        title = title,
        location = location,
        teacher = teacher,
    )

    @Test
    fun `no course today is None and re-evaluates after midnight`() {
        val state = calculator.calculate(emptyList(), times, at(10, 0))

        assertEquals(NotificationKind.NONE, state.kind)
        assertNull(state.course)
        assertEquals(monday.plusDays(1).atStartOfDay(), state.nextChangeAt)
    }

    @Test
    fun `course on another day is ignored`() {
        val state = calculator.calculate(listOf(course(day = 1)), times, at(10, 0))

        assertEquals(NotificationKind.NONE, state.kind)
    }

    @Test
    fun `before the first course shows it as upcoming`() {
        val state = calculator.calculate(listOf(course()), times, at(8, 59, 59))

        assertEquals(NotificationKind.UPCOMING, state.kind)
        assertEquals("大学物理", state.course?.title)
        assertEquals("09:00", state.startTime)
        assertEquals("10:45", state.endTime)
        assertEquals(at(9, 0), state.nextChangeAt)
    }

    @Test
    fun `exact start is already current`() {
        val state = calculator.calculate(listOf(course()), times, at(9, 0))

        assertEquals(NotificationKind.CURRENT, state.kind)
        assertEquals("09:00", state.startTime)
        assertEquals("10:45", state.endTime)
        assertEquals(at(10, 45), state.nextChangeAt)
    }

    @Test
    fun `one second before the end is still current`() {
        val state = calculator.calculate(listOf(course()), times, at(10, 44, 59))

        assertEquals(NotificationKind.CURRENT, state.kind)
    }

    @Test
    fun `exact end is no longer current and with no later course is None`() {
        val state = calculator.calculate(listOf(course()), times, at(10, 45))

        assertEquals(NotificationKind.NONE, state.kind)
        assertEquals(monday.plusDays(1).atStartOfDay(), state.nextChangeAt)
    }

    @Test
    fun `two consecutive courses switch at the boundary`() {
        val second = course(id = "2", start = 3, span = 2, title = "高等数学")
        val list = listOf(course(), second)

        assertEquals(NotificationKind.CURRENT, calculator.calculate(list, times, at(10, 44)).kind)
        // Period 2 ends at 10:45; the next course starts at 11:00 (5 minute break).
        val afterFirst = calculator.calculate(list, times, at(10, 45))
        assertEquals(NotificationKind.UPCOMING, afterFirst.kind)
        assertEquals("高等数学", afterFirst.course?.title)
        assertEquals(at(11, 0), afterFirst.nextChangeAt)
    }


    @Test
    fun `truly consecutive courses switch at the shared boundary`() {
        val backToBack = listOf(
            "09:00-10:00", "10:00-11:00", "11:00-12:00", "12:00-13:00",
            "14:00-15:00", "15:00-16:00", "16:00-17:00", "17:00-18:00",
            "18:00-19:00", "19:00-20:00",
        )
        val first = course(id = "1", start = 1, span = 1, title = "第一门")
        val second = course(id = "2", start = 2, span = 1, title = "第二门")

        val before = calculator.calculate(listOf(first, second), backToBack, at(9, 59))
        assertEquals(NotificationKind.CURRENT, before.kind)
        assertEquals("第一门", before.course?.title)

        val boundary = calculator.calculate(listOf(first, second), backToBack, at(10, 0))
        assertEquals(NotificationKind.CURRENT, boundary.kind)
        assertEquals("第二门", boundary.course?.title)
    }

    @Test
    fun `gap between courses shows the later one as upcoming`() {
        val first = course(start = 1, span = 2)
        val second = course(id = "2", start = 3, span = 2, title = "高等数学")
        val state = calculator.calculate(listOf(first, second), times, at(10, 50))

        assertEquals(NotificationKind.UPCOMING, state.kind)
        assertEquals("高等数学", state.course?.title)
        assertEquals(at(11, 0), state.nextChangeAt)
    }

    @Test
    fun `last course running is current`() {
        val last = course(start = 9, span = 2, title = "晚课")
        val state = calculator.calculate(listOf(last), times, at(19, 0))

        assertEquals(NotificationKind.CURRENT, state.kind)
        assertEquals(at(20, 5), state.nextChangeAt)
    }

    @Test
    fun `after the last course ends the state is None`() {
        val last = course(start = 9, span = 2, title = "晚课")
        val state = calculator.calculate(listOf(last), times, at(20, 5))

        assertEquals(NotificationKind.NONE, state.kind)
    }

    @Test
    fun `multi-period course uses the last period end`() {
        val long = course(start = 1, span = 4, title = "整上午课程")
        val state = calculator.calculate(listOf(long), times, at(11, 0))

        assertEquals(NotificationKind.CURRENT, state.kind)
        assertEquals("09:00", state.startTime)
        assertEquals("12:35", state.endTime)
    }

    @Test
    fun `overlapping courses pick a deterministic one`() {
        val a = course(id = "a", start = 1, span = 2, title = "A")
        val b = course(id = "b", start = 2, span = 2, title = "B")
        val first = calculator.calculate(listOf(a, b), times, at(9, 30))
        val reversed = calculator.calculate(listOf(b, a), times, at(9, 30))

        assertEquals(NotificationKind.CURRENT, first.kind)
        assertEquals("A", first.course?.title)
        assertEquals("A", reversed.course?.title)
    }

    @Test
    fun `overlapping courses with the same start prefer the longer one`() {
        val short = course(id = "short", start = 1, span = 1, title = "短课")
        val long = course(id = "long", start = 1, span = 2, title = "长课")
        val state = calculator.calculate(listOf(short, long), times, at(9, 10))

        assertEquals("长课", state.course?.title)
    }

    @Test
    fun `missing clock data is never guessed`() {
        val state = calculator.calculate(listOf(course()), emptyList(), at(10, 0))

        assertEquals(NotificationKind.NONE, state.kind)
    }

    @Test
    fun `start after end is treated as invalid`() {
        val broken = listOf("10:00-09:00")
        val state = calculator.calculate(listOf(course()), broken, at(9, 30))

        assertEquals(NotificationKind.NONE, state.kind)
    }

    @Test
    fun `course exactly starting now wins over an upcoming decision`() {
        val state = calculator.calculate(listOf(course()), times, at(9, 0, 30))

        assertEquals(NotificationKind.CURRENT, state.kind)
    }
}

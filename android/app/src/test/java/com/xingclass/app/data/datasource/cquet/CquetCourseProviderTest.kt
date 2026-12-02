package com.xingclass.app.data.datasource.cquet

import com.xingclass.app.core.AppError
import com.xingclass.app.core.AppResult
import com.xingclass.app.testutil.FakeCquetApi
import com.xingclass.app.testutil.FixedAppClock
import com.xingclass.app.testutil.cquetWeek
import com.xingclass.app.testutil.testCourse
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

class CquetCourseProviderTest {

    private val today = LocalDate.of(2026, 12, 2)
    private val clock = FixedAppClock(today.atTime(10, 0))
    private val api = FakeCquetApi()
    private val provider = CquetCourseProvider(api, clock)

    @Test
    fun `today fetches the real current week`() = runTest {
        api.defaultWeek = AppResult.Success(cquetWeek(14, 21, listOf(testCourse(id = "a"))))

        val result = provider.fetchWeek(null)

        val week = (result as AppResult.Success).value
        assertEquals(14, week.week)
        assertEquals(14, week.realCurrentWeek)
        assertEquals(21, week.maxWeek)
        assertEquals(listOf(today), api.requestedDates)
        assertEquals("a", week.courses.single().id)
    }

    @Test
    fun `another week is requested by shifting the date by whole weeks`() = runTest {
        api.defaultWeek = AppResult.Success(cquetWeek(14, 21))
        api.weeks[today.plusWeeks(1)] = AppResult.Success(cquetWeek(15, 21, listOf(testCourse(id = "b"))))

        val result = provider.fetchWeek(15)

        val week = (result as AppResult.Success).value
        assertEquals(15, week.week)
        assertEquals(14, week.realCurrentWeek)
        assertEquals(listOf(today, today.plusWeeks(1)), api.requestedDates)
        assertEquals("b", week.courses.single().id)
    }

    @Test
    fun `a target week beyond max is clamped`() = runTest {
        api.defaultWeek = AppResult.Success(cquetWeek(14, 21))
        api.weeks[today.plusWeeks(7)] = AppResult.Success(cquetWeek(21, 21))

        val result = provider.fetchWeek(99)

        assertEquals(21, (result as AppResult.Success).value.week)
        assertEquals(today.plusWeeks(7), api.requestedDates.last())
    }

    @Test
    fun `a failure on today does not request another date`() = runTest {
        api.defaultWeek = AppResult.Failure(AppError.Network)

        val result = provider.fetchWeek(15)

        assertEquals(AppError.Network, (result as AppResult.Failure).error)
        assertEquals(listOf(today), api.requestedDates)
    }

    @Test
    fun `a failure on the target week is reported and keeps the real week`() = runTest {
        api.defaultWeek = AppResult.Success(cquetWeek(14, 21))
        api.weeks[today.plusWeeks(1)] = AppResult.Failure(AppError.SessionExpired)

        val result = provider.fetchWeek(15)

        assertEquals(AppError.SessionExpired, (result as AppResult.Failure).error)
        assertEquals(2, api.requestedDates.size)
    }

    @Test
    fun `an empty target week still reports the requested week`() = runTest {
        api.defaultWeek = AppResult.Success(cquetWeek(14, 21))
        api.weeks[today.plusWeeks(1)] = AppResult.Success(cquetWeek(15, 21))

        val result = provider.fetchWeek(15)
        val week = (result as AppResult.Success).value

        assertTrue(week.courses.isEmpty())
        assertEquals(15, week.week)
        assertEquals(14, week.realCurrentWeek)
    }
}

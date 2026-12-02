package com.xingclass.app.data.datasource.cquet

import com.xingclass.app.core.AppClock
import com.xingclass.app.core.AppResult
import com.xingclass.app.domain.datasource.CourseProvider
import com.xingclass.app.domain.model.CourseWeek

/**
 * Fetches a teaching week from the school's **actual weekly timetable**.
 *
 * Deliberately uses `main_index_loadkb.jsp?rq=date`, not `xsMainV.jsp` / `xskb_list.do`:
 * the latter is the "学期理论课表" which includes teacher names but can differ from the
 * classes that actually happen (调课/停课/周次), so it must not drive the real schedule.
 *
 * The endpoint selects a week by a date (`rq=YYYY-MM-DD`), so the current teaching week is first
 * resolved from today's page (the page publishes "第N周/M周"). Other weeks are requested by
 * shifting the date by whole weeks; `realCurrentWeek` always comes from today's page.
 */
class CquetCourseProvider(
    private val api: CquetApi,
    private val clock: AppClock,
) : CourseProvider {

    override suspend fun fetchWeek(targetWeek: Int?): AppResult<CourseWeek> {
        val today = clock.now().toLocalDate()
        val current = when (val result = api.fetchWeek(today)) {
            is AppResult.Success -> result.value
            is AppResult.Failure -> return result
        }

        val realCurrentWeek = current.week.coerceAtLeast(1)
        val maxWeek = current.maxWeek.coerceAtLeast(realCurrentWeek)
        val requested = targetWeek?.coerceIn(1, maxWeek) ?: realCurrentWeek

        if (requested == realCurrentWeek) {
            return AppResult.Success(
                CourseWeek(
                    courses = current.courses,
                    week = realCurrentWeek,
                    realCurrentWeek = realCurrentWeek,
                    maxWeek = maxWeek,
                    lessonTimes = current.lessonTimes,
                ),
            )
        }

        val date = today.plusWeeks((requested - realCurrentWeek).toLong())
        return when (val result = api.fetchWeek(date)) {
            is AppResult.Success -> {
                val data = result.value
                AppResult.Success(
                    CourseWeek(
                        courses = data.courses,
                        week = (if (data.week in 1..maxWeek) data.week else requested).coerceIn(1, maxWeek),
                        realCurrentWeek = realCurrentWeek,
                        maxWeek = maxWeek,
                        lessonTimes = data.lessonTimes,
                    ),
                )
            }

            is AppResult.Failure -> result
        }
    }
}

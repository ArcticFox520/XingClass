package com.xingclass.app.data.datasource.chaoxing

import com.xingclass.app.core.AppResult
import com.xingclass.app.data.remote.CourseRemoteDataSource
import com.xingclass.app.domain.datasource.CourseProvider
import com.xingclass.app.domain.model.CourseWeek

/** Adapts [CourseRemoteDataSource] to the unified [CourseProvider] contract. */
class ChaoxingCourseProvider(
    private val remote: CourseRemoteDataSource,
) : CourseProvider {

    override suspend fun fetchWeek(targetWeek: Int?): AppResult<CourseWeek> =
        remote.fetchCourses(targetWeek)
}

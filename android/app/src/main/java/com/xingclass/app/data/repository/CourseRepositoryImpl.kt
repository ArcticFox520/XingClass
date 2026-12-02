package com.xingclass.app.data.repository

import com.xingclass.app.core.AppClock
import com.xingclass.app.core.AppError
import com.xingclass.app.core.AppResult
import com.xingclass.app.core.LogEvents
import com.xingclass.app.core.Logger
import com.xingclass.app.data.local.CourseCacheStore
import com.xingclass.app.domain.auth.AuthManager
import com.xingclass.app.domain.datasource.ActiveDataSourceStore
import com.xingclass.app.domain.datasource.CourseDataSource
import com.xingclass.app.domain.datasource.DataSourceRegistry
import com.xingclass.app.domain.model.CourseCacheSnapshot
import com.xingclass.app.domain.repository.CourseRepository
import kotlinx.coroutines.CancellationException

/** Maps a source id to its isolated cache namespace. */
fun interface CacheStoreProvider {
    fun forSource(dataSourceId: String): CourseCacheStore
}

/**
 * Cache-first schedule repository.
 *
 * - Startup: cached snapshot first, then a remote refresh.
 * - Refresh failure: the cache is left untouched, so offline users keep their last schedule.
 * - Session expiry: one bounded recovery attempt, at most one retry of the request.
 * - Every successful write updates the source's current-week cache and notifies the notification
 *   engine through [onCoursesChanged].
 */
class CourseRepositoryImpl(
    private val registry: DataSourceRegistry,
    private val activeSource: ActiveDataSourceStore,
    private val authManager: AuthManager,
    private val cacheStoreProvider: CacheStoreProvider,
    private val clock: AppClock,
    private val logger: Logger,
    private val onCoursesChanged: suspend (String) -> Unit = {},
) : CourseRepository {

    override suspend fun getCachedCourses(): CourseCacheSnapshot? {
        val sourceId = activeSource.activeSourceId.value
        val snapshot = cache(sourceId).read()
        if (snapshot == null) {
            logger.event(LogEvents.COURSE_CACHE_MISS)
        } else {
            logger.event(LogEvents.COURSE_CACHE_HIT, "week=${snapshot.week} count=${snapshot.courses.size}")
        }
        return snapshot
    }

    override suspend fun refreshCourses(targetWeek: Int?): AppResult<CourseCacheSnapshot> {
        val source = currentSource()
        val sourceId = source.descriptor.id
        var result = source.courseProvider.fetchWeek(targetWeek)

        if (result is AppResult.Failure && result.error == AppError.SessionExpired) {
            val recovered = authManager.recoverAfterExpiry()
            if (recovered) {
                // Exactly one retry: a recovered session that is rejected again ends in CachedOnly.
                result = source.courseProvider.fetchWeek(targetWeek)
                if (result is AppResult.Failure && result.error == AppError.SessionExpired) {
                    // The budget is already spent; this only marks CachedOnly and emits the notice.
                    authManager.recoverAfterExpiry()
                }
            }
        }

        return when (result) {
            is AppResult.Success -> {
                val data = result.value
                val snapshot = CourseCacheSnapshot(
                    courses = data.courses,
                    savedAtMillis = clock.nowMillis(),
                    week = data.week,
                    realCurrentWeek = data.realCurrentWeek,
                    maxWeek = data.maxWeek,
                    lessonTimes = data.lessonTimes,
                )
                val cache = cache(sourceId)
                try {
                    cache.write(snapshot)
                    if (snapshot.week == snapshot.realCurrentWeek) {
                        cache.writeCurrentWeek(snapshot)
                    }
                    logger.event(LogEvents.COURSE_CACHE_WRITTEN)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    logger.failure(LogEvents.COURSE_FETCH_FAILED, e)
                }
                logger.event(
                    LogEvents.COURSE_FETCH_SUCCESS,
                    "week=${snapshot.week} count=${snapshot.courses.size}",
                )
                notifyCoursesChanged(sourceId)
                AppResult.Success(snapshot)
            }

            is AppResult.Failure -> {
                logger.failure(LogEvents.COURSE_FETCH_FAILED, result.cause)
                // Do not clear anything: the last successful schedule stays available.
                notifyCoursesChanged(sourceId)
                AppResult.Failure(result.error, result.cause)
            }
        }
    }

    override suspend fun clearCourses() {
        val sourceId = activeSource.activeSourceId.value
        try {
            cache(sourceId).clear()
            logger.event(LogEvents.COURSE_CACHE_CLEARED)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            logger.failure(LogEvents.COURSE_CACHE_CLEARED, e)
        }
        notifyCoursesChanged(sourceId)
    }

    override suspend fun hasCachedCourses(): Boolean =
        cache(activeSource.activeSourceId.value).read() != null

    override suspend fun getCurrentWeekCourses(): CourseCacheSnapshot? {
        val cache = cache(activeSource.activeSourceId.value)
        val current = cache.readCurrentWeek()
        if (current != null) return current
        val latest = cache.read() ?: return null
        return latest.takeIf { it.week == it.realCurrentWeek }
    }

    fun cache(dataSourceId: String): CourseCacheStore = cacheStoreProvider.forSource(dataSourceId)

    private fun currentSource(): CourseDataSource =
        registry.require(activeSource.activeSourceId.value)

    private suspend fun notifyCoursesChanged(sourceId: String) {
        try {
            onCoursesChanged(sourceId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            logger.failure(LogEvents.COURSE_NOTIFICATION_FAILED, e)
        }
    }
}

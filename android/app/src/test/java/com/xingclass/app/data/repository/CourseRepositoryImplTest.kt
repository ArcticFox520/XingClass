package com.xingclass.app.data.repository

import com.xingclass.app.core.AppError
import com.xingclass.app.core.AppResult
import com.xingclass.app.core.NoopLogger
import com.xingclass.app.data.local.CourseCacheStore
import com.xingclass.app.domain.auth.AuthManager
import com.xingclass.app.domain.datasource.CourseProvider
import com.xingclass.app.domain.datasource.DataSourceRegistry
import com.xingclass.app.domain.model.AuthState
import com.xingclass.app.domain.model.Course
import com.xingclass.app.domain.model.CourseCacheSnapshot
import com.xingclass.app.domain.model.CourseWeek
import com.xingclass.app.domain.model.StoredCredential
import com.xingclass.app.testutil.FakeActiveDataSourceStore
import com.xingclass.app.testutil.FakeAuthProvider
import com.xingclass.app.testutil.FakeCacheAvailability
import com.xingclass.app.testutil.FakeCourseCache
import com.xingclass.app.testutil.FakeCourseProvider
import com.xingclass.app.testutil.FakeCredentialRepository
import com.xingclass.app.testutil.FixedAppClock
import com.xingclass.app.testutil.fakeDataSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class CourseRepositoryImplTest {

    private val clock = FixedAppClock(LocalDateTime.of(2026, 11, 6, 10, 30))
    private val authProvider = FakeAuthProvider()
    private val courseProvider = FakeCourseProvider(AppResult.Success(week(listOf(course("a")))))
    private val source = fakeDataSource(
        id = "chaoxing",
        isDefault = true,
        authProvider = authProvider,
        courseProvider = courseProvider,
    )
    private val registry = DataSourceRegistry(listOf(source))
    private val active = FakeActiveDataSourceStore("chaoxing")
    private val credentials = FakeCredentialRepository()
    private val cacheAvailability = FakeCacheAvailability(true)
    private val authManager = AuthManager(
        registry = registry,
        activeSource = active,
        credentials = credentials,
        cacheAvailability = cacheAvailability,
        logger = NoopLogger(),
    )
    private val cache = FakeCourseCache()
    private val changes = mutableListOf<String>()

    private val repository = CourseRepositoryImpl(
        registry = registry,
        activeSource = active,
        authManager = authManager,
        cacheStoreProvider = CacheStoreProvider { cache },
        clock = clock,
        logger = NoopLogger(),
        onCoursesChanged = { changes += it },
    )

    private fun course(id: String) = Course(
        id = id,
        day = 0,
        start = 1,
        span = 2,
        title = "课程$id",
    )

    private fun week(
        courses: List<Course>,
        week: Int = 10,
        realCurrentWeek: Int = 10,
        maxWeek: Int = 22,
    ) = CourseWeek(
        courses = courses,
        week = week,
        realCurrentWeek = realCurrentWeek,
        maxWeek = maxWeek,
        lessonTimes = listOf("08:30-09:15", "09:20-10:05"),
    )

    @Test
    fun `remote success writes cache and the current-week copy`() = runTest {
        val result = repository.refreshCourses(null)

        assertTrue(result is AppResult.Success)
        val snapshot = (result as AppResult.Success).value
        assertEquals(1, snapshot.courses.size)
        assertEquals(10, snapshot.week)
        assertEquals(10, snapshot.realCurrentWeek)
        assertEquals(22, snapshot.maxWeek)
        assertEquals(1, cache.writes)
        assertEquals(1, cache.currentWeekWrites)
        assertEquals(clock.nowMillis(), cache.snapshot?.savedAtMillis)
        assertEquals(listOf("chaoxing"), changes)
    }

    @Test
    fun `target week is forwarded and does not overwrite the current-week copy`() = runTest {
        courseProvider.result = AppResult.Success(
            week(listOf(course("w9")), week = 9, realCurrentWeek = 10),
        )

        val result = repository.refreshCourses(9)

        assertTrue(result is AppResult.Success)
        val snapshot = (result as AppResult.Success).value
        assertEquals(9, courseProvider.lastWeek)
        assertEquals(9, snapshot.week)
        assertEquals(10, snapshot.realCurrentWeek)
        assertEquals(9, cache.snapshot?.week)
        assertEquals(0, cache.currentWeekWrites)
    }

    @Test
    fun `remote failure keeps the previous cache untouched`() = runTest {
        val cached = CourseCacheSnapshot(
            courses = listOf(course("cached")),
            savedAtMillis = 111L,
            week = 9,
            realCurrentWeek = 10,
            maxWeek = 22,
        )
        val cache = FakeCourseCache(cached)
        val repository = repositoryWith(cache = cache)
        courseProvider.result = AppResult.Failure(AppError.Network)

        val result = repository.refreshCourses(9)

        assertEquals(AppError.Network, (result as AppResult.Failure).error)
        assertEquals(0, cache.writes)
        assertEquals(cached, cache.snapshot)
    }

    @Test
    fun `session expiry with credentials retries exactly once after recovery`() = runTest {
        credentials.save(
            StoredCredential(
                dataSourceId = "chaoxing",
                loginMethod = StoredCredential.METHOD_PASSWORD,
                username = "user",
                password = "pass",
            ),
        )
        var calls = 0
        val flaky = object : CourseProvider {
            override suspend fun fetchWeek(targetWeek: Int?): AppResult<CourseWeek> {
                calls++
                return if (calls == 1) {
                    AppResult.Failure(AppError.SessionExpired)
                } else {
                    AppResult.Success(week(listOf(course("recovered"))))
                }
            }
        }
        val repository = repositoryWith(courseProvider = flaky)

        val result = repository.refreshCourses(null)

        assertTrue(result is AppResult.Success)
        assertEquals(2, calls)
        assertEquals(1, authProvider.loginCalls)
        assertEquals("recovered", cache.snapshot?.courses?.single()?.id)
    }

    @Test
    fun `session expiry without credentials keeps the cache and enters CachedOnly`() = runTest {
        val cached = CourseCacheSnapshot(listOf(course("cached")), 1L, week = 10, realCurrentWeek = 10)
        val cache = FakeCourseCache(cached)
        val provider = FakeCourseProvider(AppResult.Failure(AppError.SessionExpired))
        val repository = repositoryWith(courseProvider = provider, cache = cache)

        val result = repository.refreshCourses(null)

        assertEquals(AppError.SessionExpired, (result as AppResult.Failure).error)
        assertEquals(1, provider.calls)
        assertEquals(0, cache.writes)
        assertEquals(cached, cache.snapshot)
        assertEquals(AuthState.CACHED_ONLY, lastAuthManager?.state?.value)
    }

    @Test
    fun `automatic recovery is attempted only once per process`() = runTest {
        credentials.save(
            StoredCredential("chaoxing", StoredCredential.METHOD_PASSWORD, "user", "pass"),
        )
        val provider = FakeCourseProvider(AppResult.Failure(AppError.SessionExpired))
        val repository = repositoryWith(courseProvider = provider)

        repository.refreshCourses(null)
        repository.refreshCourses(null)

        assertEquals("one auto-login, no loop", 1, authProvider.loginCalls)
        // First refresh: request + one retry. Second refresh: one request, no retry.
        assertEquals(3, provider.calls)
    }


    @Test
    fun `a recovered session rejected again ends in CachedOnly without a second login`() = runTest {
        credentials.save(
            StoredCredential("chaoxing", StoredCredential.METHOD_PASSWORD, "user", "pass"),
        )
        val provider = FakeCourseProvider(AppResult.Failure(AppError.SessionExpired))
        val repository = repositoryWith(courseProvider = provider)

        val result = repository.refreshCourses(null)

        assertEquals(AppError.SessionExpired, (result as AppResult.Failure).error)
        assertEquals(2, provider.calls)
        assertEquals(1, authProvider.loginCalls)
        assertEquals(AuthState.CACHED_ONLY, lastAuthManager?.state?.value)
    }

    @Test
    fun `cache hit returns the stored snapshot with its week`() = runTest {
        val cached = CourseCacheSnapshot(
            courses = listOf(course("cached")),
            savedAtMillis = 42L,
            week = 9,
            realCurrentWeek = 10,
            maxWeek = 22,
        )
        val repository = repositoryWith(cache = FakeCourseCache(cached))

        val snapshot = repository.getCachedCourses()

        assertEquals(42L, snapshot?.savedAtMillis)
        assertEquals(9, snapshot?.week)
        assertEquals(10, snapshot?.realCurrentWeek)
        assertEquals(22, snapshot?.maxWeek)
    }

    @Test
    fun `cache miss returns null`() = runTest {
        assertNull(repository.getCachedCourses())
        assertTrue(!repository.hasCachedCourses())
    }

    @Test
    fun `clearCourses clears the cache store`() = runTest {
        val cache = FakeCourseCache(CourseCacheSnapshot(listOf(course("x")), 1L))
        val repository = repositoryWith(cache = cache)

        repository.clearCourses()

        assertEquals(1, cache.clears)
        assertNull(cache.snapshot)
    }

    @Test
    fun `an empty but successful remote response is cached as empty`() = runTest {
        val cache = FakeCourseCache(CourseCacheSnapshot(listOf(course("old")), 1L))
        val repository = repositoryWith(cache = cache)
        courseProvider.result = AppResult.Success(week(emptyList()))

        val result = repository.refreshCourses(null)

        assertTrue((result as AppResult.Success).value.courses.isEmpty())
        assertEquals(1, cache.writes)
        assertTrue(cache.snapshot!!.courses.isEmpty())
    }

    @Test
    fun `cancellation from the cache write is propagated`() = runTest {
        val cancellingCache = object : CourseCacheStore {
            override suspend fun read(): CourseCacheSnapshot? = null

            override suspend fun write(snapshot: CourseCacheSnapshot) {
                throw CancellationException("cancelled")
            }

            override suspend fun clear() = Unit
        }
        val repository = repositoryWith(cache = cancellingCache)

        try {
            repository.refreshCourses(null)
        } catch (e: CancellationException) {
            assertEquals("cancelled", e.message)
            return@runTest
        }
        throw AssertionError("Expected CancellationException")
    }

    @Test
    fun `current week snapshot falls back to the latest cache only when it is the current week`() = runTest {
        val cache = FakeCourseCache()
        val repository = repositoryWith(cache = cache)
        cache.snapshot = CourseCacheSnapshot(
            listOf(course("browsing")),
            1L,
            week = 9,
            realCurrentWeek = 10,
        )
        assertNull(repository.getCurrentWeekCourses())

        cache.currentWeekSnapshot = CourseCacheSnapshot(
            listOf(course("today")),
            2L,
            week = 10,
            realCurrentWeek = 10,
        )
        assertEquals("today", repository.getCurrentWeekCourses()?.courses?.single()?.id)

        cache.currentWeekSnapshot = null
        cache.snapshot = CourseCacheSnapshot(
            listOf(course("today")),
            3L,
            week = 10,
            realCurrentWeek = 10,
        )
        assertEquals("today", repository.getCurrentWeekCourses()?.courses?.single()?.id)
    }

    private var lastAuthManager: AuthManager? = null

    private fun repositoryWith(
        courseProvider: CourseProvider = this.courseProvider,
        cache: CourseCacheStore = this.cache,
    ): CourseRepositoryImpl {
        val source = fakeDataSource(
            id = "chaoxing",
            isDefault = true,
            authProvider = authProvider,
            courseProvider = courseProvider,
        )
        val registry = DataSourceRegistry(listOf(source))
        val auth = AuthManager(
            registry = registry,
            activeSource = active,
            credentials = credentials,
            cacheAvailability = cacheAvailability,
            logger = NoopLogger(),
        )
        lastAuthManager = auth
        return CourseRepositoryImpl(
            registry = registry,
            activeSource = active,
            authManager = auth,
            cacheStoreProvider = CacheStoreProvider { cache },
            clock = clock,
            logger = NoopLogger(),
            onCoursesChanged = { changes += it },
        )
    }
}

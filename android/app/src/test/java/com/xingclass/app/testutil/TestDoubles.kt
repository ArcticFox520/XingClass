package com.xingclass.app.testutil

import com.xingclass.app.core.AppClock
import com.xingclass.app.core.AppError
import com.xingclass.app.core.AppResult
import com.xingclass.app.data.local.CourseCacheStore
import com.xingclass.app.data.remote.AuthStatus
import com.xingclass.app.data.remote.ChaoxingApi
import com.xingclass.app.data.remote.CookieStore
import com.xingclass.app.data.remote.CourseRemoteDataSource
import com.xingclass.app.data.remote.dto.ChaoxingScheduleDto
import com.xingclass.app.domain.auth.CacheAvailability
import com.xingclass.app.domain.auth.CredentialRepository
import com.xingclass.app.domain.datasource.ActiveDataSourceStore
import com.xingclass.app.domain.datasource.AuthProvider
import com.xingclass.app.domain.datasource.CourseDataSource
import com.xingclass.app.domain.datasource.CourseProvider
import com.xingclass.app.domain.model.Course
import com.xingclass.app.domain.model.CourseCacheSnapshot
import com.xingclass.app.domain.model.CourseWeek
import com.xingclass.app.domain.model.DataSourceCapabilities
import com.xingclass.app.domain.model.DataSourceDescriptor
import com.xingclass.app.domain.model.LoginUiSpec
import com.xingclass.app.domain.model.SessionStatus
import com.xingclass.app.domain.model.StoredCredential
import com.xingclass.app.domain.repository.CourseRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.Cookie
import java.time.LocalDateTime
import java.time.ZoneId

class FixedAppClock(var current: LocalDateTime) : AppClock {
    override fun now(): LocalDateTime = current

    override fun nowMillis(): Long =
        current.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    fun advanceMinutes(minutes: Long) {
        current = current.plusMinutes(minutes)
    }
}

class FakeCourseRemote(
    var result: AppResult<CourseWeek>,
) : CourseRemoteDataSource {
    var calls = 0
    var lastWeek: Int? = null

    override suspend fun fetchCourses(week: Int?): AppResult<CourseWeek> {
        calls++
        lastWeek = week
        return result
    }
}

class FakeCourseProvider(
    var result: AppResult<CourseWeek>,
) : CourseProvider {
    var calls = 0
    var lastWeek: Int? = null

    override suspend fun fetchWeek(targetWeek: Int?): AppResult<CourseWeek> {
        calls++
        lastWeek = targetWeek
        return result
    }
}

class FakeCourseCache(
    var snapshot: CourseCacheSnapshot? = null,
    var currentWeekSnapshot: CourseCacheSnapshot? = null,
) : CourseCacheStore {
    var writes = 0
    var clears = 0
    var currentWeekWrites = 0
    var currentWeekClears = 0

    override suspend fun read(): CourseCacheSnapshot? = snapshot

    override suspend fun write(snapshot: CourseCacheSnapshot) {
        this.snapshot = snapshot
        writes++
    }

    override suspend fun clear() {
        snapshot = null
        currentWeekSnapshot = null
        clears++
    }

    override suspend fun readCurrentWeek(): CourseCacheSnapshot? = currentWeekSnapshot

    override suspend fun writeCurrentWeek(snapshot: CourseCacheSnapshot) {
        currentWeekSnapshot = snapshot
        currentWeekWrites++
    }

    override suspend fun clearCurrentWeek() {
        currentWeekSnapshot = null
        currentWeekClears++
    }
}

class FakeAuthProvider(
    var loginResult: AppResult<Unit> = AppResult.Success(Unit),
    var sessionStatus: SessionStatus = SessionStatus.ABSENT,
    var hasSession: Boolean = false,
    var accountHint: String? = null,
) : AuthProvider {
    var loginCalls = 0
    var logoutCalls = 0
    var clearCalls = 0
    var lastUsername: String? = null
    var lastPassword: String? = null
    var requestCodeResult: AppResult<Unit> = AppResult.Success(Unit)
    var smsLoginResult: AppResult<Unit> = AppResult.Success(Unit)
    var codeRequests = 0
    var smsLoginCalls = 0
    var lastCode: String? = null

    override suspend fun loginWithPassword(username: String, password: String): AppResult<Unit> {
        loginCalls++
        lastUsername = username
        lastPassword = password
        if (loginResult is AppResult.Success) hasSession = true
        return loginResult
    }

    override suspend fun requestLoginCode(username: String): AppResult<Unit> {
        codeRequests++
        lastUsername = username
        return requestCodeResult
    }

    override suspend fun loginWithSmsCode(username: String, code: String): AppResult<Unit> {
        smsLoginCalls++
        lastUsername = username
        lastCode = code
        if (smsLoginResult is AppResult.Success) hasSession = true
        return smsLoginResult
    }

    override suspend fun checkSession(): SessionStatus = sessionStatus

    override suspend fun hasLocalSession(): Boolean = hasSession

    override suspend fun logout() {
        logoutCalls++
        hasSession = false
    }

    override suspend fun clearSession() {
        clearCalls++
        hasSession = false
    }

    override fun savedUsername(): String? = accountHint
}

class FakeCourseDataSource(
    override val descriptor: DataSourceDescriptor,
    override val authProvider: AuthProvider,
    override val courseProvider: CourseProvider,
) : CourseDataSource

fun fakeDataSource(
    id: String,
    isDefault: Boolean = false,
    authProvider: AuthProvider = FakeAuthProvider(),
    courseProvider: CourseProvider = FakeCourseProvider(AppResult.Success(emptyWeek())),
    supportsPasswordLogin: Boolean = true,
    supportsSmsCodeLogin: Boolean = false,
    supportsAutomaticRecovery: Boolean = true,
): FakeCourseDataSource = FakeCourseDataSource(
    descriptor = DataSourceDescriptor(
        id = id,
        displayName = id,
        subtitle = "",
        isDefault = isDefault,
        login = if (supportsSmsCodeLogin) LoginUiSpec.AccountSmsCode else LoginUiSpec.AccountPassword,
        capabilities = DataSourceCapabilities(
            supportsPasswordLogin = supportsPasswordLogin,
            supportsSmsCodeLogin = supportsSmsCodeLogin,
            supportsAutomaticRecovery = supportsAutomaticRecovery,
        ),
    ),
    authProvider = authProvider,
    courseProvider = courseProvider,
)

fun emptyWeek(week: Int = 1): CourseWeek = CourseWeek(
    courses = emptyList(),
    week = week,
    realCurrentWeek = week,
    maxWeek = 1,
    lessonTimes = emptyList(),
)

class FakeActiveDataSourceStore(
    initialId: String,
    private val knownIds: Set<String> = setOf("chaoxing", "cquet"),
) : ActiveDataSourceStore {
    private val state = MutableStateFlow(initialId)

    override val activeSourceId: StateFlow<String> = state.asStateFlow()

    override fun setActiveSource(id: String) {
        if (id in knownIds) state.value = id
    }
}

class FakeCredentialRepository : CredentialRepository {
    val credentials = mutableMapOf<String, StoredCredential>()
    var reads = 0

    override fun read(dataSourceId: String): StoredCredential? {
        reads++
        return credentials[dataSourceId]
    }

    override fun save(credential: StoredCredential) {
        credentials[credential.dataSourceId] = credential
    }

    override fun clear(dataSourceId: String) {
        credentials.remove(dataSourceId)
    }
}

class FakeCacheAvailability(var value: Boolean = false) : CacheAvailability {
    override suspend fun hasCache(dataSourceId: String): Boolean = value
}

/** In-memory repository for diagnostics/settings tests. */
class FakeCourseRepository(
    var snapshot: CourseCacheSnapshot? = null,
    var currentWeekSnapshot: CourseCacheSnapshot? = snapshot,
    var refreshResult: AppResult<CourseCacheSnapshot>? = null,
) : CourseRepository {
    var clearCalls = 0

    override suspend fun getCachedCourses(): CourseCacheSnapshot? = snapshot

    override suspend fun refreshCourses(targetWeek: Int?): AppResult<CourseCacheSnapshot> =
        refreshResult ?: snapshot?.let { AppResult.Success(it) } ?: AppResult.Failure(AppError.NoData)

    override suspend fun clearCourses() {
        clearCalls++
        snapshot = null
        currentWeekSnapshot = null
    }

    override suspend fun hasCachedCourses(): Boolean = snapshot != null

    override suspend fun getCurrentWeekCourses(): CourseCacheSnapshot? = currentWeekSnapshot
}

class FakeChaoxingApi : ChaoxingApi {
    var loginResult: AppResult<Unit> = AppResult.Success(Unit)
    var authStatusResult: AppResult<AuthStatus> = AppResult.Success(AuthStatus.VALID)
    var scheduleResult: AppResult<ChaoxingScheduleDto> =
        AppResult.Success(ChaoxingScheduleDto(emptyList()))
    var lastAccount: String? = null
    var lastPassword: String? = null
    var lastWeek: Int? = null
    var authStatusCalls = 0

    override suspend fun login(account: String, password: String): AppResult<Unit> {
        lastAccount = account
        lastPassword = password
        return loginResult
    }

    override suspend fun getAuthStatus(): AppResult<AuthStatus> {
        authStatusCalls++
        return authStatusResult
    }

    override suspend fun getMyLessons(
        curTimeMillis: Long,
        week: Int?,
    ): AppResult<ChaoxingScheduleDto> {
        lastWeek = week
        return scheduleResult
    }
}

class FakeCookieStore : CookieStore {
    var cookies: List<Cookie> = emptyList()
    var clearCalls = 0
    var loadCalls = 0

    override fun load(): List<Cookie> {
        loadCalls++
        return cookies
    }

    override fun save(cookies: List<Cookie>) {
        this.cookies = cookies
    }

    override fun clear() {
        clearCalls++
        cookies = emptyList()
    }
}

fun testCourse(
    id: String = "c1",
    day: Int = 0,
    start: Int = 1,
    span: Int = 2,
    title: String = "高等数学",
    location: String? = "A101",
    teacher: String? = "张老师",
): Course = Course(
    id = id,
    day = day,
    start = start,
    span = span,
    title = title,
    location = location,
    teacher = teacher,
)

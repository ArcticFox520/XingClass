package com.xingclass.app.domain.auth

import com.xingclass.app.core.AppError
import com.xingclass.app.core.AppResult
import com.xingclass.app.core.NoopLogger
import com.xingclass.app.domain.datasource.DataSourceRegistry
import com.xingclass.app.domain.model.AuthEvent
import com.xingclass.app.domain.model.AuthState
import com.xingclass.app.domain.model.SessionStatus
import com.xingclass.app.domain.model.StoredCredential
import com.xingclass.app.testutil.FakeActiveDataSourceStore
import com.xingclass.app.testutil.FakeAuthProvider
import com.xingclass.app.testutil.FakeCourseProvider
import com.xingclass.app.testutil.FakeCredentialRepository
import com.xingclass.app.testutil.emptyWeek
import com.xingclass.app.testutil.fakeDataSource
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AuthManagerTest {

    private class Harness(
        val manager: AuthManager,
        val active: FakeActiveDataSourceStore,
        val credentials: FakeCredentialRepository,
        val chaoxingAuth: FakeAuthProvider,
        val cquetAuth: FakeAuthProvider,
    )

    private fun harness(cached: (String) -> Boolean = { true }): Harness {
        val chaoxingAuth = FakeAuthProvider()
        val cquetAuth = FakeAuthProvider()
        val chaoxing = fakeDataSource(
            id = "chaoxing",
            isDefault = true,
            authProvider = chaoxingAuth,
            courseProvider = FakeCourseProvider(AppResult.Success(emptyWeek())),
        )
        val cquet = fakeDataSource(
            id = "cquet",
            authProvider = cquetAuth,
            courseProvider = FakeCourseProvider(AppResult.Success(emptyWeek())),
            supportsPasswordLogin = false,
            supportsSmsCodeLogin = true,
            supportsAutomaticRecovery = false,
        )
        val registry = DataSourceRegistry(listOf(chaoxing, cquet))
        val active = FakeActiveDataSourceStore("chaoxing")
        val credentials = FakeCredentialRepository()
        val manager = AuthManager(
            registry = registry,
            activeSource = active,
            credentials = credentials,
            cacheAvailability = CacheAvailability { id -> cached(id) },
            logger = NoopLogger(),
        )
        return Harness(manager, active, credentials, chaoxingAuth, cquetAuth)
    }

    private fun TestScope.collectEvents(manager: AuthManager): MutableList<AuthEvent> {
        val events = mutableListOf<AuthEvent>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            manager.events.collect { events += it }
        }
        return events
    }

    private fun passwordCredential(id: String = "chaoxing") = StoredCredential(
        dataSourceId = id,
        loginMethod = StoredCredential.METHOD_PASSWORD,
        username = "user",
        password = "pass",
    )

    @Test
    fun `bootstrap without session cache or credentials goes to login`() = runTest {
        val h = harness(cached = { false })

        assertEquals(AuthState.UNAUTHENTICATED, h.manager.bootstrap())
        assertEquals(AuthState.UNAUTHENTICATED, h.manager.state.value)
    }

    @Test
    fun `valid session authenticates without any recovery`() = runTest {
        val h = harness()
        h.chaoxingAuth.hasSession = true
        h.chaoxingAuth.sessionStatus = SessionStatus.VALID

        assertEquals(AuthState.AUTHENTICATED, h.manager.bootstrap())
        assertEquals(0, h.chaoxingAuth.loginCalls)
    }

    @Test
    fun `expired session with password credentials recovers automatically once`() = runTest {
        val h = harness()
        h.chaoxingAuth.hasSession = true
        h.chaoxingAuth.sessionStatus = SessionStatus.INVALID
        h.chaoxingAuth.loginResult = AppResult.Success(Unit)
        h.credentials.save(passwordCredential())

        assertEquals(AuthState.AUTHENTICATED, h.manager.bootstrap())
        assertEquals(1, h.chaoxingAuth.clearCalls)
        assertEquals(1, h.chaoxingAuth.loginCalls)
        assertEquals("user", h.chaoxingAuth.lastUsername)
        assertEquals("pass", h.chaoxingAuth.lastPassword)
    }

    @Test
    fun `recovery failure with a cache enters CachedOnly and emits one notice`() = runTest {
        val h = harness()
        val events = collectEvents(h.manager)
        h.chaoxingAuth.hasSession = true
        h.chaoxingAuth.sessionStatus = SessionStatus.INVALID
        h.chaoxingAuth.loginResult = AppResult.Failure(AppError.InvalidCredentials)
        h.credentials.save(passwordCredential())

        assertEquals(AuthState.CACHED_ONLY, h.manager.bootstrap())
        assertEquals(listOf<AuthEvent>(AuthEvent.LoginExpired), events)

        // A second refresh/start must not retry the login nor repeat the notice.
        assertFalse(h.manager.recoverAfterExpiry())
        assertEquals(AuthState.CACHED_ONLY, h.manager.state.value)
        assertEquals(1, h.chaoxingAuth.loginCalls)
        assertEquals(1, events.size)
    }

    @Test
    fun `unknown session shows the cache without trying to log in`() = runTest {
        val h = harness()
        h.chaoxingAuth.hasSession = true
        h.chaoxingAuth.sessionStatus = SessionStatus.UNKNOWN

        assertEquals(AuthState.CACHED_ONLY, h.manager.bootstrap())
        assertEquals(0, h.chaoxingAuth.loginCalls)
    }

    @Test
    fun `no cache and failed recovery falls back to login without a notice`() = runTest {
        val h = harness(cached = { false })
        val events = collectEvents(h.manager)
        h.chaoxingAuth.hasSession = true
        h.chaoxingAuth.sessionStatus = SessionStatus.INVALID
        h.chaoxingAuth.loginResult = AppResult.Failure(AppError.InvalidCredentials)
        h.credentials.save(passwordCredential())

        assertEquals(AuthState.UNAUTHENTICATED, h.manager.bootstrap())
        assertTrue(events.isEmpty())
    }

    @Test
    fun `no credentials with a cache enters CachedOnly without login`() = runTest {
        val h = harness()
        val events = collectEvents(h.manager)

        assertEquals(AuthState.CACHED_ONLY, h.manager.bootstrap())
        assertEquals(0, h.chaoxingAuth.loginCalls)
        assertEquals(listOf<AuthEvent>(AuthEvent.LoginExpired), events)
    }

    @Test
    fun `manual login stores the password encrypted credential and authenticates`() = runTest {
        val h = harness()

        val result = h.manager.loginWithPassword("  13800000000 ", "secret")

        assertTrue(result is AppResult.Success)
        assertEquals("13800000000", h.chaoxingAuth.lastUsername)
        assertEquals("secret", h.chaoxingAuth.lastPassword)
        val stored = h.credentials.read("chaoxing")
        assertNotNull(stored)
        assertEquals("13800000000", stored?.username)
        assertEquals("secret", stored?.password)
        assertEquals(AuthState.AUTHENTICATED, h.manager.state.value)
    }

    @Test
    fun `failed manual login does not store credentials`() = runTest {
        val h = harness()
        h.chaoxingAuth.loginResult = AppResult.Failure(AppError.InvalidCredentials)

        h.manager.loginWithPassword("user", "wrong")

        assertNull(h.credentials.read("chaoxing"))
        assertEquals(AuthState.UNAUTHENTICATED, h.manager.state.value)
    }

    @Test
    fun `logout clears the session and the current source credentials`() = runTest {
        val h = harness()
        h.chaoxingAuth.hasSession = true
        h.credentials.save(passwordCredential())
        h.credentials.save(passwordCredential("cquet"))

        h.manager.logout()

        assertEquals(1, h.chaoxingAuth.logoutCalls)
        assertNull(h.credentials.read("chaoxing"))
        assertEquals("other sources are untouched", "user", h.credentials.read("cquet")?.username)
        assertEquals(AuthState.UNAUTHENTICATED, h.manager.state.value)
    }

    @Test
    fun `switchDataSource keeps every source namespace intact`() = runTest {
        val h = harness()
        h.credentials.save(passwordCredential("chaoxing"))
        h.credentials.save(passwordCredential("cquet"))

        h.manager.switchDataSource("cquet")

        assertEquals("cquet", h.active.activeSourceId.value)
        assertEquals("user", h.credentials.read("chaoxing")?.username)
        assertEquals("user", h.credentials.read("cquet")?.username)
        assertEquals(AuthState.UNAUTHENTICATED, h.manager.state.value)
    }

    @Test
    fun `authenticated source switch is ignored`() = runTest {
        val h = harness()
        h.chaoxingAuth.hasSession = true
        h.chaoxingAuth.sessionStatus = SessionStatus.VALID
        h.manager.bootstrap()

        h.manager.switchDataSource("cquet")

        assertEquals("chaoxing", h.active.activeSourceId.value)
    }

    @Test
    fun `sms login stores only the account and authenticates`() = runTest {
        val h = harness()
        h.active.setActiveSource("cquet")
        h.cquetAuth.smsLoginResult = AppResult.Success(Unit)

        val result = h.manager.loginWithSmsCode("  202600000001  ", "123456")

        assertTrue(result is AppResult.Success)
        assertEquals("202600000001", h.cquetAuth.lastUsername)
        assertEquals("123456", h.cquetAuth.lastCode)
        val stored = h.credentials.read("cquet")
        assertEquals(StoredCredential.METHOD_SMS, stored?.loginMethod)
        assertEquals("202600000001", stored?.username)
        assertNull("no password is stored for the code-based source", stored?.password)
        assertEquals(AuthState.AUTHENTICATED, h.manager.state.value)
    }

    @Test
    fun `sms login failure returns failure and stays unauthenticated`() = runTest {
        val h = harness()
        h.active.setActiveSource("cquet")
        h.cquetAuth.smsLoginResult = AppResult.Failure(AppError.LoginFailed)

        val result = h.manager.loginWithSmsCode("202600000001", "000000")

        assertTrue(result is AppResult.Failure)
        assertEquals(AuthState.UNAUTHENTICATED, h.manager.state.value)
    }

    @Test
    fun `requesting a login code delegates to the active sms source`() = runTest {
        val h = harness()
        h.active.setActiveSource("cquet")
        h.cquetAuth.requestCodeResult = AppResult.Success(Unit)

        val result = h.manager.requestLoginCode(" 202600000001 ")

        assertTrue(result is AppResult.Success)
        assertEquals(1, h.cquetAuth.codeRequests)
        assertEquals("202600000001", h.cquetAuth.lastUsername)
    }

    @Test
    fun `sms methods reject a source without code login`() = runTest {
        val h = harness()

        assertTrue(h.manager.requestLoginCode("user") is AppResult.Failure)
        assertTrue(h.manager.loginWithSmsCode("user", "123456") is AppResult.Failure)
        assertEquals(0, h.chaoxingAuth.codeRequests)
        assertEquals(0, h.chaoxingAuth.smsLoginCalls)
    }

    @Test
    fun `recoverAfterExpiry returns true only when the automatic login succeeds`() = runTest {
        val h = harness()
        h.chaoxingAuth.hasSession = true
        h.credentials.save(passwordCredential())
        h.chaoxingAuth.loginResult = AppResult.Success(Unit)

        assertTrue(h.manager.recoverAfterExpiry())
        assertEquals(AuthState.AUTHENTICATED, h.manager.state.value)

        val h2 = harness()
        h2.chaoxingAuth.hasSession = true
        h2.credentials.save(passwordCredential())
        h2.chaoxingAuth.loginResult = AppResult.Failure(AppError.Network)

        assertFalse(h2.manager.recoverAfterExpiry())
        assertEquals(AuthState.CACHED_ONLY, h2.manager.state.value)
    }

    @Test
    fun `recovery budget is reset by a successful manual login`() = runTest {
        val h = harness()
        h.chaoxingAuth.hasSession = true
        h.chaoxingAuth.sessionStatus = SessionStatus.INVALID
        h.chaoxingAuth.loginResult = AppResult.Failure(AppError.InvalidCredentials)
        h.credentials.save(passwordCredential())
        assertEquals(AuthState.CACHED_ONLY, h.manager.bootstrap())
        assertEquals(1, h.chaoxingAuth.loginCalls)

        // The user logs in manually later; a future expiry may use one fresh automatic attempt.
        h.chaoxingAuth.loginResult = AppResult.Success(Unit)
        assertTrue(h.manager.loginWithPassword("user", "pass") is AppResult.Success)
        h.chaoxingAuth.hasSession = true
        assertTrue(h.manager.recoverAfterExpiry())
        assertEquals(3, h.chaoxingAuth.loginCalls)
    }
}

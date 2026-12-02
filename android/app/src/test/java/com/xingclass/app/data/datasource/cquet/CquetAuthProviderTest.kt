package com.xingclass.app.data.datasource.cquet

import com.xingclass.app.core.AppError
import com.xingclass.app.core.AppResult
import com.xingclass.app.data.remote.ChaoxingCookieJar
import com.xingclass.app.domain.model.SessionStatus
import com.xingclass.app.testutil.FakeCookieStore
import com.xingclass.app.testutil.FakeCquetApi
import kotlinx.coroutines.test.runTest
import okhttp3.Cookie
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CquetAuthProviderTest {

    private val cookieStore = FakeCookieStore()
    private val cookieJar = ChaoxingCookieJar(cookieStore, now = { 1_000_000L })
    private val api = FakeCquetApi()
    private val provider = CquetAuthProvider(api, cookieJar, com.xingclass.app.core.NoopLogger())

    private fun seedSessionCookie() {
        val cookie = Cookie.Builder()
            .name("JSESSIONID")
            .value("abc")
            .hostOnlyDomain("jw.cquet.edu.cn")
            .path("/")
            .build()
        cookieJar.saveFromResponse("https://jw.cquet.edu.cn/".toHttpUrl(), listOf(cookie))
    }

    @Test
    fun `requesting a code opens the oauth session then sends the enterprise WeChat code`() = runTest {
        api.openOAuthResult = AppResult.Success(Unit)
        api.smsCodeResult = AppResult.Success(Unit)

        val result = provider.requestLoginCode("  202600000001  ")

        assertTrue(result is AppResult.Success)
        assertEquals(1, api.openOAuthCalls)
        assertEquals(1, api.smsCodeCalls)
        assertEquals("202600000001", api.lastUserCode)
    }

    @Test
    fun `a failed oauth session request stops before sending the code`() = runTest {
        api.openOAuthResult = AppResult.Failure(AppError.Network)

        val result = provider.requestLoginCode("202600000001")

        assertEquals(AppError.Network, (result as AppResult.Failure).error)
        assertEquals(1, api.openOAuthCalls)
        assertEquals(0, api.smsCodeCalls)
    }

    @Test
    fun `a failed code request is reported`() = runTest {
        api.openOAuthResult = AppResult.Success(Unit)
        api.smsCodeResult = AppResult.Failure(AppError.LoginFailed)

        val result = provider.requestLoginCode("202600000001")

        assertEquals(AppError.LoginFailed, (result as AppResult.Failure).error)
        assertEquals(1, api.smsCodeCalls)
    }

    @Test
    fun `code login completes the jw oauth handshake and verifies the session`() = runTest {
        api.loginCodeResult = AppResult.Success(Unit)
        api.openJwResult = AppResult.Success(Unit)
        api.sessionStatus = SessionStatus.INVALID
        api.sessionBecomesValidOnJw = true

        val result = provider.loginWithSmsCode("202600000001", "123456")

        assertTrue(result is AppResult.Success)
        assertEquals(1, api.loginCodeCalls)
        assertEquals("202600000001", api.lastUserCode)
        assertEquals("123456", api.lastCode)
        assertEquals(1, api.openJwCalls)
        assertEquals(2, api.sessionChecks)
    }

    @Test
    fun `a login redirect that already established jw skips the second oauth`() = runTest {
        api.loginCodeResult = AppResult.Success(Unit)
        api.sessionStatus = SessionStatus.VALID

        val result = provider.loginWithSmsCode("202600000001", "123456")

        assertTrue(result is AppResult.Success)
        assertEquals(1, api.sessionChecks)
        assertEquals(0, api.openJwCalls)
    }

    @Test
    fun `a rejected code login is reported without touching the jar`() = runTest {
        api.loginCodeResult = AppResult.Failure(AppError.LoginFailed)
        seedSessionCookie()

        val result = provider.loginWithSmsCode("202600000001", "000000")

        assertEquals(AppError.LoginFailed, (result as AppResult.Failure).error)
        assertEquals(1, api.loginCodeCalls)
        assertEquals(0, api.openJwCalls)
        assertTrue("a failed attempt must not silently clear a previous session", provider.hasLocalSession())
    }

    @Test
    fun `a failed jw handshake clears the partial session`() = runTest {
        api.loginCodeResult = AppResult.Success(Unit)
        api.openJwResult = AppResult.Failure(AppError.LoginFailed)
        api.sessionStatus = SessionStatus.INVALID
        seedSessionCookie()

        val result = provider.loginWithSmsCode("202600000001", "123456")

        assertEquals(AppError.LoginHandshakeFailed, (result as AppResult.Failure).error)
        assertFalse(provider.hasLocalSession())
        assertTrue(cookieStore.cookies.isEmpty())
    }

    @Test
    fun `an invalid jw session after login is reported as expired and cleared`() = runTest {
        api.loginCodeResult = AppResult.Success(Unit)
        api.openJwResult = AppResult.Success(Unit)
        api.sessionStatus = SessionStatus.INVALID
        api.sessionBecomesValidOnJw = false
        seedSessionCookie()

        val result = provider.loginWithSmsCode("202600000001", "123456")

        assertEquals(AppError.LoginHandshakeFailed, (result as AppResult.Failure).error)
        assertFalse(provider.hasLocalSession())
    }

    @Test
    fun `password login is not supported by this source`() = runTest {
        val result = provider.loginWithPassword("user", "pass")

        assertEquals(AppError.LoginFailed, (result as AppResult.Failure).error)
        assertEquals(0, api.sessionChecks)
    }

    @Test
    fun `provider exposes no username`() {
        assertNull(provider.savedUsername())
    }

    @Test
    fun `logout clears the session`() = runTest {
        seedSessionCookie()
        assertTrue(provider.hasLocalSession())

        provider.logout()

        assertFalse(provider.hasLocalSession())
    }
}

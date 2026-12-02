package com.xingclass.app.data.datasource.cquet

import com.xingclass.app.core.AppError
import com.xingclass.app.core.AppResult
import com.xingclass.app.core.NoopLogger
import com.xingclass.app.data.remote.ChaoxingCookieJar
import com.xingclass.app.domain.model.SessionStatus
import com.xingclass.app.testutil.FakeCookieStore
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class CquetApiClientTest {

    private lateinit var server: MockWebServer
    private lateinit var api: CquetApiClient

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        val base = server.url("/")
        api = CquetApiClient(
            client = OkHttpClient.Builder()
                .cookieJar(ChaoxingCookieJar(FakeCookieStore()))
                .build(),
            logger = NoopLogger(),
            endpoints = CquetEndpoints(baseUrl = base, ssoBaseUrl = base),
        )
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `requestSmsCode fetches a device token and posts the account`() = runTest {
        server.enqueue(MockResponse().setBody("device-token"))
        server.enqueue(MockResponse().setBody("""{"code":1,"msg":"动态码已发送"}"""))

        val result = api.requestSmsCode("202600000001")

        assertTrue(result is AppResult.Success)
        val deviceRequest = server.takeRequest()
        assertEquals("GET", deviceRequest.method)
        assertTrue(deviceRequest.path.orEmpty().startsWith("/validata/deviceCode/"))
        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/oauthv2/sms/getCodeByUser", request.path?.substringBefore('?'))
        val body = request.body.readUtf8()
        assertTrue(body.contains("userCode=202600000001"))
        assertTrue(body.contains("code=302"))
    }

    @Test
    fun `requestSmsCode reports a rejected account`() = runTest {
        server.enqueue(MockResponse().setBody("device-token"))
        server.enqueue(MockResponse().setBody("""{"code":-1,"msg":"没找到用户"}"""))

        val result = api.requestSmsCode("missing")

        assertEquals(AppError.LoginFailed, (result as AppResult.Failure).error)
    }

    @Test
    fun `loginWithSmsCode fetches a device token then posts the verification code`() = runTest {
        server.enqueue(MockResponse().setBody("device-token"))
        server.enqueue(MockResponse().setBody("""{"code":1,"msg":"登录成功！"}"""))

        val result = api.loginWithSmsCode("202600000001", "123456")

        assertTrue(result is AppResult.Success)
        val tokenRequest = server.takeRequest()
        assertEquals("GET", tokenRequest.method)
        assertTrue(tokenRequest.path.orEmpty().startsWith("/validata/deviceCode/"))
        val deviceId = tokenRequest.path.orEmpty().substringAfterLast('/')

        val loginRequest = server.takeRequest()
        assertEquals("POST", loginRequest.method)
        assertEquals("/uaa/login_process", loginRequest.path?.substringBefore('?'))
        val body = loginRequest.body.readUtf8()
        assertTrue(body.contains("loginUserCode=202600000001"))
        assertTrue(body.contains("code=123456"))
        assertTrue(body.contains("deviceId=$deviceId"))
        assertTrue(body.contains("imgCode=device-token"))
        assertTrue(body.contains("type=2"))
    }

    @Test
    fun `loginWithSmsCode reports an expired code`() = runTest {
        server.enqueue(MockResponse().setBody("device-token"))
        server.enqueue(MockResponse().setBody("""{"code":"401","msg":"验证码已过期"}"""))

        val result = api.loginWithSmsCode("202600000001", "000000")

        assertEquals(AppError.InvalidLoginCode, (result as AppResult.Failure).error)
    }

    @Test
    fun `requestSmsCode surfaces the server rate limit interval`() = runTest {
        server.enqueue(MockResponse().setBody("device-token"))
        server.enqueue(MockResponse().setBody("""{"code":0,"intervalTime":38,"msg":"请在38秒后再尝试发送"}"""))

        val result = api.requestSmsCode("202600000001")

        assertEquals(AppError.RateLimited(38), (result as AppResult.Failure).error)
    }

    @Test
    fun `openOAuthSession accepts the redirect to the login page`() = runTest {
        server.enqueue(MockResponse().setResponseCode(200).setBody("<html>登录</html>"))

        assertTrue(api.openOAuthSession() is AppResult.Success)
        val request = server.takeRequest()
        assertTrue(request.path.orEmpty().startsWith("/oauth/authorize"))
    }

    @Test
    fun `openJwSession succeeds when the oauth handshake reaches the jw page`() = runTest {
        server.enqueue(MockResponse().setBody("<title>教学一体化服务平台</title>"))

        assertTrue(api.openJwSession() is AppResult.Success)
    }

    @Test
    fun `a valid jw page containing an sso link is not treated as a login redirect`() = runTest {
        server.enqueue(
            MockResponse().setBody(
                "<title>教学一体化服务平台</title>" +
                    "<a href=\"https://sso.cquet.edu.cn/logout\">退出</a>",
            ),
        )

        assertTrue(api.openJwSession() is AppResult.Success)
    }

    @Test
    fun `openJwSession fails on the sso login page`() = runTest {
        server.enqueue(MockResponse().setBody("<title>登录</title>"))

        assertEquals(AppError.LoginFailed, (api.openJwSession() as AppResult.Failure).error)
    }

    @Test
    fun `checkSession reads the jw home markers`() = runTest {
        server.enqueue(MockResponse().setBody("""<div id="li_showWeek">第1周</div>"""))
        assertEquals(SessionStatus.VALID, api.checkSession())

        server.enqueue(
            MockResponse().setBody(
                "<script>window.location.href='http://sso.cqcet.edu.cn?service=...'</script>",
            ),
        )
        assertEquals(SessionStatus.INVALID, api.checkSession())
    }
}

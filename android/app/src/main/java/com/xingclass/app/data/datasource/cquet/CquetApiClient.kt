package com.xingclass.app.data.datasource.cquet

import com.xingclass.app.core.AppError
import com.xingclass.app.core.AppResult
import com.xingclass.app.core.LogEvents
import com.xingclass.app.core.LogSanitizer
import com.xingclass.app.core.Logger
import com.xingclass.app.domain.model.SessionStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.time.LocalDate
import java.util.UUID

/** Endpoints of the school SSO + 教务 (jsxsd) system. */
data class CquetEndpoints(
    val baseUrl: HttpUrl = "https://jw.cquet.edu.cn/".toHttpUrl(),
    val ssoBaseUrl: HttpUrl = "https://sso.cquet.edu.cn/".toHttpUrl(),
) {
    val timetable: HttpUrl = baseUrl.newBuilder()
        .addPathSegments("jsxsd/framework/main_index_loadkb.jsp")
        .build()

    val home: HttpUrl = baseUrl.newBuilder()
        .addPathSegments("jsxsd/framework/xsMain_new.jsp")
        .addQueryParameter("t1", "1")
        .build()

    /** OAuth entry that ends at jw.cquet.edu.cn/Logon.do?method=logonByCqdzzy. */
    val jwOAuth: HttpUrl = ssoBaseUrl.newBuilder()
        .addPathSegments("oauth/authorize")
        .addQueryParameter("client_id", "jw-legal-web")
        .addQueryParameter(
            "redirect_uri",
            "https://jw.cquet.edu.cn/Logon.do?method=logonByCqdzzy",
        )
        .addQueryParameter("response_type", "code")
        .build()

    val smsCode: HttpUrl = ssoBaseUrl.newBuilder()
        .addPathSegments("oauthv2/sms/getCodeByUser")
        .build()

    val loginProcess: HttpUrl = ssoBaseUrl.newBuilder()
        .addPathSegments("uaa/login_process")
        .build()

    fun deviceCode(deviceId: String): HttpUrl = ssoBaseUrl.newBuilder()
        .addPathSegments("validata/deviceCode/$deviceId")
        .build()
}

/** Contract used by the CQUET course/auth providers; easy to fake in JVM tests. */
interface CquetApi {
    suspend fun fetchWeek(date: LocalDate): AppResult<CquetWeek>
    suspend fun checkSession(): SessionStatus

    /** Opens the SSO browser session that stores the jw-legal-web OAuth request. */
    suspend fun openOAuthSession(): AppResult<Unit>

    /** Completes the OAuth handshake after login and stores the jw JSESSIONID. */
    suspend fun openJwSession(): AppResult<Unit>

    /** Sends the short-lived verification code to the user's enterprise WeChat. */
    suspend fun requestSmsCode(userCode: String): AppResult<Unit>

    suspend fun loginWithSmsCode(userCode: String, code: String): AppResult<Unit>
}

/**
 * Minimal API client for the school SSO + 教务 system.
 *
 * Login is fully API based: no WebView and no password. The school sends a verification code to
 * the user's enterprise WeChat; the app posts account + code to `/uaa/login_process`, then
 * completes the `jw-legal-web` OAuth handshake and verifies the jw session.
 */
class CquetApiClient(
    private val client: OkHttpClient,
    private val logger: Logger,
    private val endpoints: CquetEndpoints = CquetEndpoints(),
) : CquetApi {

    /**
     * The school page fetches a deviceCode when the login page initializes, before it sends the
     * SMS code. Keep that same device pair for the later login_process; regenerating it after the
     * code was sent can make the server reject the code.
     */
    private var pendingDeviceId: String? = null
    private var pendingDeviceCode: String? = null

    override suspend fun fetchWeek(date: LocalDate): AppResult<CquetWeek> {
        val form = FormBody.Builder()
            .add("rq", date.toString())
            .build()
        val request = Request.Builder()
            .url(endpoints.timetable)
            .header("X-Requested-With", "XMLHttpRequest")
            .header("Accept", "text/html, */*; q=0.01")
            .header("Referer", HOME_REFERER)
            .header("Origin", ORIGIN)
            .post(form)
            .build()

        return withResponse(request) { response ->
            when {
                response.code == HTTP_UNAUTHORIZED || response.code == HTTP_FORBIDDEN ->
                    AppResult.Failure(AppError.SessionExpired)

                !response.isSuccessful -> AppResult.Failure(AppError.Server)

                else -> {
                    val body = response.body?.string().orEmpty()
                    if (CquetScheduleParser.isLoginRedirect(body)) {
                        AppResult.Failure(AppError.SessionExpired)
                    } else {
                        when (val parsed = CquetScheduleParser.parse(body)) {
                            null -> AppResult.Failure(AppError.CourseFetch)
                            else -> {
                                logger.event(
                                    LogEvents.COURSE_FETCH_SUCCESS,
                                    "week=${parsed.week} count=${parsed.courses.size}",
                                )
                                AppResult.Success(parsed)
                            }
                        }
                    }
                }
            }
        }
    }

    override suspend fun checkSession(): SessionStatus {
        val request = Request.Builder()
            .url(endpoints.home)
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            .header("Referer", HOME_REFERER)
            .get()
            .build()

        val status = withResponse(request) { response ->
            when {
                response.code == HTTP_UNAUTHORIZED || response.code == HTTP_FORBIDDEN ->
                    AppResult.Success(SessionStatus.INVALID)

                !response.isSuccessful -> AppResult.Success(SessionStatus.UNKNOWN)

                else -> {
                    val body = response.body?.string().orEmpty()
                    when {
                        body.contains("li_showWeek") || body.contains("middletopleftkb") ->
                            AppResult.Success(SessionStatus.VALID)

                        CquetScheduleParser.isLoginRedirect(body) ->
                            AppResult.Success(SessionStatus.INVALID)

                        else -> AppResult.Success(SessionStatus.UNKNOWN)
                    }
                }
            }
        }.let { result ->
            when (result) {
                is AppResult.Success -> result.value
                is AppResult.Failure -> SessionStatus.UNKNOWN
            }
        }
        logger.event(LogEvents.CQUET_SESSION_CHECK, "status=$status")
        return status
    }

    override suspend fun openOAuthSession(): AppResult<Unit> {
        val request = ssoRequest(endpoints.jwOAuth).get().build()
        return withResponse(request) { response ->
            logger.event(LogEvents.CQUET_OAUTH_SESSION, "http=${response.code}")
            if (response.isSuccessful) AppResult.Success(Unit) else AppResult.Failure(AppError.Server)
        }
    }

    override suspend fun openJwSession(): AppResult<Unit> {
        val request = ssoRequest(endpoints.jwOAuth).get().build()
        return withResponse(request) { response ->
            val finalUrl = response.request.url
            val body = response.body?.string().orEmpty()
            val reachedJw = finalUrl.host.equals(JW_HOST, ignoreCase = true) ||
                body.contains("教学一体化服务平台")
            // A valid jw main page can contain an SSO link (logout/portal), so the generic
            // isLoginRedirect() is too broad here. Use positive jw markers instead.
            val jwMarker = when {
                body.contains("教学一体化服务平台") -> "jwMain"
                body.contains("xsMainV.jsp") || body.contains("xsMain_new.jsp") -> "jwFrame"
                body.contains("jsxsd/framework") -> "jwPath"
                body.contains("li_showWeek") || body.contains("middletopleftkb") -> "jwWidget"
                body.contains("<title>登录</title>") || body.contains("用户登录") -> "login"
                else -> "unknown"
            }
            val ok = response.isSuccessful && reachedJw &&
                (jwMarker == "jwMain" || jwMarker == "jwFrame" || jwMarker == "jwPath" || jwMarker == "jwWidget")
            logger.event(
                LogEvents.CQUET_JW_SESSION,
                "host=${finalUrl.host} http=${response.code} marker=$jwMarker ok=$ok",
            )
            if (ok) AppResult.Success(Unit) else AppResult.Failure(AppError.LoginFailed)
        }
    }

    override suspend fun requestSmsCode(userCode: String): AppResult<Unit> {
        // Match the page: fetch deviceId + deviceCode before asking for the SMS code.
        val deviceId = newDeviceId()
        val deviceCode = when (val token = fetchDeviceCode(deviceId)) {
            is AppResult.Success -> token.value
            is AppResult.Failure -> return token
        }
        pendingDeviceId = deviceId
        pendingDeviceCode = deviceCode

        val form = FormBody.Builder()
            .add("userCode", userCode)
            // The school page sends the slider width; the server only uses it as a client hint.
            .add("code", "302")
            .build()
        val request = ssoRequest(endpoints.smsCode)
            .post(form)
            .build()
        return withResponse(request) { response ->
            if (!response.isSuccessful) {
                AppResult.Failure(AppError.Server)
            } else {
                val body = response.body?.string().orEmpty()
                val code = parseResultCode(body)
                val interval = parseInterval(body)
                logger.event(
                    LogEvents.CQUET_SMS_CODE,
                    "http=${response.code} code=${code ?: "?"} interval=${interval ?: "-"} " +
                        "msg=${LogSanitizer.message(parseMessage(body))}",
                )
                when (code) {
                    1 -> AppResult.Success(Unit)
                    0 -> AppResult.Failure(AppError.RateLimited(interval ?: 60))
                    else -> AppResult.Failure(AppError.LoginFailed)
                }
            }
        }
    }

    override suspend fun loginWithSmsCode(userCode: String, code: String): AppResult<Unit> {
        // Reuse the device pair captured before sending the code; fall back to a fresh one when
        // the process was restarted between requesting and entering the code.
        val deviceId = pendingDeviceId ?: newDeviceId()
        val deviceCode = pendingDeviceCode ?: when (val token = fetchDeviceCode(deviceId)) {
            is AppResult.Success -> token.value
            is AppResult.Failure -> return token
        }
        pendingDeviceId = null
        pendingDeviceCode = null
        val form = FormBody.Builder()
            .add("loginUserCode", userCode)
            .add("code", code)
            .add("deviceId", deviceId)
            .add("imgCode", deviceCode)
            .add("type", "2")
            .build()
        val request = ssoRequest(endpoints.loginProcess)
            .post(form)
            .build()
        val parsed = withResponse(request) { response ->
            if (!response.isSuccessful) {
                AppResult.Failure(AppError.Server)
            } else {
                val body = response.body?.string().orEmpty()
                val resultCode = parseResultCode(body)
                val redirect = parseRedirectUrl(body)
                logger.event(
                    LogEvents.CQUET_LOGIN_PROCESS,
                    "http=${response.code} code=${resultCode ?: "?"} " +
                        "redirectHost=${redirectHost(redirect)} " +
                        "msg=${LogSanitizer.message(parseMessage(body))}",
                )
                when (resultCode) {
                    1 -> AppResult.Success(redirect)
                    401 -> AppResult.Failure(AppError.InvalidLoginCode)
                    else -> AppResult.Failure(AppError.LoginFailed)
                }
            }
        }
        if (parsed is AppResult.Failure) return parsed
        // The server may return the OAuth URL that finishes this login. Follow it when it is the
        // jw-legal-web handshake; if it is absent/foreign we still try the explicit jw OAuth in
        // CquetAuthProvider.
        val redirect = (parsed as AppResult.Success).value
        if (redirect != null) followJwRedirect(redirect)
        return AppResult.Success(Unit)
    }

    private suspend fun followJwRedirect(redirect: String) {
        val url = runCatching { redirect.toHttpUrl() }.getOrNull() ?: return
        if (!url.host.equals("sso.cquet.edu.cn", ignoreCase = true)) return
        if (!url.toString().contains("jw-legal-web")) return
        logger.event(LogEvents.CQUET_JW_REDIRECT, "host=${url.host}")
        val request = ssoRequest(url).get().build()
        withResponse(request) { response ->
            logger.event(LogEvents.CQUET_JW_REDIRECT, "host=${url.host} http=${response.code}")
            if (response.isSuccessful) AppResult.Success(Unit) else AppResult.Failure(AppError.Server)
        }
    }

    private fun newDeviceId(): String =
        // The school page's Math.uuid() emits uppercase UUIDs; match its case.
        UUID.randomUUID().toString().uppercase()

    private suspend fun fetchDeviceCode(deviceId: String): AppResult<String> {
        val request = ssoRequest(endpoints.deviceCode(deviceId)).get().build()
        return withResponse(request) { response ->
            val token = response.body?.string()?.trim()?.trim('"').orEmpty()
            val ok = response.isSuccessful && token.isNotEmpty()
            logger.event(LogEvents.CQUET_DEVICE_CODE, "http=${response.code} ok=$ok")
            if (ok) AppResult.Success(token) else AppResult.Failure(AppError.LoginFailed)
        }
    }

    private fun ssoRequest(url: HttpUrl): Request.Builder = Request.Builder()
        .url(url)
        .header("User-Agent", MOBILE_UA)
        .header("Accept", "application/json, text/plain, */*")
        .header("X-Requested-With", "XMLHttpRequest")
        .header("Origin", ORIGIN)
        .header("Referer", "https://sso.cquet.edu.cn/login")

    private fun parseInterval(body: String): Int? {
        val obj: JsonObject = runCatching {
            json.parseToJsonElement(body).jsonObject
        }.getOrNull() ?: return null
        return (obj["intervalTime"] as? JsonPrimitive)?.contentOrNull?.toIntOrNull()
    }

    private fun parseMessage(body: String): String? {
        val obj: JsonObject = runCatching {
            json.parseToJsonElement(body).jsonObject
        }.getOrNull() ?: return null
        return (obj["msg"] as? JsonPrimitive)?.contentOrNull
    }

    private fun redirectHost(redirect: String?): String =
        redirect?.let { runCatching { it.toHttpUrl().host }.getOrNull() } ?: "-"

    private fun parseRedirectUrl(body: String): String? {
        val obj: JsonObject = runCatching {
            json.parseToJsonElement(body).jsonObject
        }.getOrNull() ?: return null
        return (obj["redirectUrl"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
    }

    private fun parseResultCode(body: String): Int? {
        val obj: JsonObject = runCatching {
            json.parseToJsonElement(body).jsonObject
        }.getOrNull() ?: return null
        val primitive = obj["code"] as? JsonPrimitive ?: return null
        return primitive.contentOrNull?.toIntOrNull()
    }

    private suspend fun <T> withResponse(
        request: Request,
        block: (Response) -> AppResult<T>,
    ): AppResult<T> = withContext(Dispatchers.IO) {
        try {
            client.newCall(request).execute().use(block)
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            logger.failure(LogEvents.CQUET_NETWORK, e)
            AppResult.Failure(AppError.Network, e)
        } catch (e: Exception) {
            logger.failure(LogEvents.CQUET_NETWORK, e)
            AppResult.Failure(AppError.Unknown, e)
        }
    }

    private companion object {
        const val HTTP_UNAUTHORIZED = 401
        const val HTTP_FORBIDDEN = 403
        const val ORIGIN = "https://sso.cquet.edu.cn"
        const val JW_HOST = "jw.cquet.edu.cn"
        const val HOME_REFERER = "https://jw.cquet.edu.cn/jsxsd/framework/xsMainV.jsp"
        const val MOBILE_UA =
            "Mozilla/5.0 (Linux; Android 14; Pixel 7) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"
        val json = Json { ignoreUnknownKeys = true; isLenient = true }
    }
}

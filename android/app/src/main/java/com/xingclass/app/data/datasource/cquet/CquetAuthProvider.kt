package com.xingclass.app.data.datasource.cquet

import com.xingclass.app.core.AppError
import com.xingclass.app.core.AppResult
import com.xingclass.app.core.LogEvents
import com.xingclass.app.core.Logger
import com.xingclass.app.data.remote.ChaoxingCookieJar
import com.xingclass.app.domain.datasource.AuthProvider
import com.xingclass.app.domain.model.SessionStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Session handling for the school 教务 system.
 *
 * Login is **API based**: the app asks the school SSO to send a short-lived code to the user's
 * enterprise WeChat, then exchanges account + code for an SSO session. It never hosts the school
 * login page and never stores a password.
 */
class CquetAuthProvider(
    private val api: CquetApi,
    private val cookieJar: ChaoxingCookieJar,
    private val logger: Logger,
) : AuthProvider {

    override suspend fun loginWithPassword(username: String, password: String): AppResult<Unit> =
        AppResult.Failure(AppError.LoginFailed)

    override suspend fun requestLoginCode(username: String): AppResult<Unit> {
        val normalized = username.trim()
        if (normalized.isEmpty()) return AppResult.Failure(AppError.LoginFailed)
        // Establish the SSO browser session first, so login_process can bind the eventual
        // jw-legal-web OAuth request to this session.
        logger.event(LogEvents.AUTH_CODE_REQUEST_STARTED)
        return when (val session = api.openOAuthSession()) {
            is AppResult.Failure -> {
                logger.event(LogEvents.AUTH_CODE_REQUEST_FAILED)
                session
            }

            is AppResult.Success -> {
                val result = api.requestSmsCode(normalized)
                logger.event(
                    if (result is AppResult.Success) {
                        LogEvents.AUTH_CODE_REQUEST_SUCCESS
                    } else {
                        LogEvents.AUTH_CODE_REQUEST_FAILED
                    },
                )
                result
            }
        }
    }

    override suspend fun loginWithSmsCode(username: String, code: String): AppResult<Unit> {
        val normalizedUser = username.trim()
        val normalizedCode = code.trim()
        if (normalizedUser.isEmpty() || normalizedCode.isEmpty()) {
            return AppResult.Failure(AppError.LoginFailed)
        }
        logger.event(LogEvents.AUTH_CODE_LOGIN_STARTED)
        return when (val login = api.loginWithSmsCode(normalizedUser, normalizedCode)) {
            is AppResult.Failure -> {
                logger.event(LogEvents.AUTH_CODE_LOGIN_FAILED)
                login
            }
            is AppResult.Success -> {
                // The login response's redirectUrl may already have completed the jw-legal-web
                // handshake. Check the jw session first; only redo the OAuth handshake when needed
                // (a second authorize can be rejected after the first code was consumed).
                if (api.checkSession() == SessionStatus.VALID) {
                    logger.event(LogEvents.AUTH_CODE_LOGIN_SUCCESS)
                    return AppResult.Success(Unit)
                }
                val result = when (val jw = api.openJwSession()) {
                    is AppResult.Failure -> {
                        withContext(Dispatchers.IO) { cookieJar.clear() }
                        AppResult.Failure(AppError.LoginHandshakeFailed)
                    }

                    is AppResult.Success -> when (api.checkSession()) {
                        SessionStatus.VALID -> AppResult.Success(Unit)
                        SessionStatus.INVALID -> {
                            withContext(Dispatchers.IO) { cookieJar.clear() }
                            AppResult.Failure(AppError.LoginHandshakeFailed)
                        }

                        SessionStatus.UNKNOWN, SessionStatus.ABSENT ->
                            AppResult.Failure(AppError.LoginHandshakeFailed)
                    }
                }
                logger.event(
                    if (result is AppResult.Success) {
                        LogEvents.AUTH_CODE_LOGIN_SUCCESS
                    } else {
                        LogEvents.AUTH_CODE_LOGIN_FAILED
                    },
                )
                result
            }
        }
    }

    override suspend fun checkSession(): SessionStatus = api.checkSession()

    override suspend fun hasLocalSession(): Boolean = withContext(Dispatchers.IO) {
        cookieJar.hasCookies()
    }

    override suspend fun logout() {
        withContext(Dispatchers.IO) { cookieJar.clear() }
        logger.event(LogEvents.SESSION_CLEARED)
    }

    override suspend fun clearSession() {
        withContext(Dispatchers.IO) { cookieJar.clear() }
        logger.event(LogEvents.SESSION_CLEARED)
    }

    override fun savedUsername(): String? = null
}

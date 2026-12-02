package com.xingclass.app.data.datasource.chaoxing

import com.xingclass.app.core.AppResult
import com.xingclass.app.core.LogEvents
import com.xingclass.app.core.Logger
import com.xingclass.app.data.remote.AuthStatus
import com.xingclass.app.data.remote.ChaoxingApi
import com.xingclass.app.data.remote.ChaoxingCookieJar
import com.xingclass.app.domain.auth.CredentialRepository
import com.xingclass.app.domain.datasource.AuthProvider
import com.xingclass.app.domain.model.SessionStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Chaoxing session lifecycle.
 *
 * A rejected session clears only the session cookies; credentials and the course cache are kept
 * so [com.xingclass.app.domain.auth.AuthManager] can try one automatic re-login.
 */
class ChaoxingAuthProvider(
    private val api: ChaoxingApi,
    private val cookieJar: ChaoxingCookieJar,
    private val credentials: CredentialRepository,
    private val logger: Logger,
) : AuthProvider {

    override suspend fun loginWithPassword(username: String, password: String): AppResult<Unit> =
        api.login(username, password)

    override suspend fun checkSession(): SessionStatus {
        if (!hasLocalSession()) return SessionStatus.ABSENT

        logger.event(LogEvents.SESSION_CHECK_STARTED)
        return when (val result = api.getAuthStatus()) {
            is AppResult.Success -> when (result.value) {
                AuthStatus.VALID -> {
                    logger.event(LogEvents.SESSION_CHECK_VALID)
                    SessionStatus.VALID
                }

                AuthStatus.INVALID -> {
                    logger.event(LogEvents.SESSION_CHECK_INVALID)
                    withContext(Dispatchers.IO) { cookieJar.clear() }
                    logger.event(LogEvents.SESSION_CLEARED)
                    SessionStatus.INVALID
                }

                AuthStatus.UNKNOWN -> {
                    logger.event(LogEvents.SESSION_CHECK_UNKNOWN)
                    SessionStatus.UNKNOWN
                }
            }

            is AppResult.Failure -> {
                // Network problems must not log the user out: the cached schedule is shown.
                logger.event(LogEvents.SESSION_CHECK_UNKNOWN)
                SessionStatus.UNKNOWN
            }
        }
    }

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

    override fun savedUsername(): String? =
        credentials.read(ChaoxingDataSource.ID)?.username
}

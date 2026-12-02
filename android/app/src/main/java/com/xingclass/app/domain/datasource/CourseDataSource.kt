package com.xingclass.app.domain.datasource

import com.xingclass.app.core.AppResult
import com.xingclass.app.domain.model.CourseWeek
import com.xingclass.app.domain.model.DataSourceDescriptor
import com.xingclass.app.domain.model.SessionStatus

/**
 * Login / session lifecycle for exactly one data source.
 *
 * Implementations own their session namespace; the core never touches cookies or credentials
 * directly. [loginWithPassword] is only called for sources whose descriptor advertises
 * [com.xingclass.app.domain.model.DataSourceCapabilities.supportsPasswordLogin].
 */
interface AuthProvider {
    suspend fun loginWithPassword(username: String, password: String): AppResult<Unit>

    /** Server-side validation of the locally persisted session. */
    suspend fun checkSession(): SessionStatus

    /** True when a local session exists, regardless of server validation. */
    suspend fun hasLocalSession(): Boolean

    /** User-initiated logout: clear the session (credentials are cleared by the core). */
    suspend fun logout()

    /** Session rejected by the server: clear only the invalid session. */
    suspend fun clearSession()

    /** Account hint used to pre-fill the login form; never a secret. */
    fun savedUsername(): String?

    /**
     * Sends a short-lived verification code to the user's school account (e.g. enterprise
     * WeChat). Sources that do not support code login keep the default failure.
     */
    suspend fun requestLoginCode(username: String): AppResult<Unit> =
        AppResult.Failure(com.xingclass.app.core.AppError.LoginFailed)

    suspend fun loginWithSmsCode(username: String, code: String): AppResult<Unit> =
        AppResult.Failure(com.xingclass.app.core.AppError.LoginFailed)
}

/** Fetches one teaching week of a source's schedule into the unified [CourseWeek] model. */
interface CourseProvider {
    /**
     * @param targetWeek 1-based teaching week, or null for the source's current week.
     */
    suspend fun fetchWeek(targetWeek: Int?): AppResult<CourseWeek>
}

/**
 * One pluggable data source. Adding a school means adding one implementation and registering it;
 * no core/UI code needs to change.
 */
interface CourseDataSource {
    val descriptor: DataSourceDescriptor
    val authProvider: AuthProvider
    val courseProvider: CourseProvider
}

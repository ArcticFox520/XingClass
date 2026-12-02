package com.xingclass.app.domain.auth

import com.xingclass.app.core.AppError
import com.xingclass.app.core.AppResult
import com.xingclass.app.core.LogEvents
import com.xingclass.app.core.Logger
import com.xingclass.app.domain.datasource.ActiveDataSourceStore
import com.xingclass.app.domain.datasource.CourseDataSource
import com.xingclass.app.domain.datasource.DataSourceRegistry
import com.xingclass.app.domain.model.AuthEvent
import com.xingclass.app.domain.model.AuthState
import com.xingclass.app.domain.model.SessionStatus
import com.xingclass.app.domain.model.StoredCredential
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The single authentication state machine. Every data source goes through it, so the UI never
 * maps a network error to "go to login" and automatic recovery can never loop.
 *
 * Bounds:
 * - at most one automatic re-login attempt per app process (reset by a successful manual login);
 * - the expiry notice is emitted at most once per expiry episode;
 * - a session that cannot be validated but has a cache is [AuthState.CACHED_ONLY], never a
 *   forced logout.
 */
class AuthManager(
    private val registry: DataSourceRegistry,
    private val activeSource: ActiveDataSourceStore,
    private val credentials: CredentialRepository,
    private val cacheAvailability: CacheAvailability,
    private val logger: Logger,
) {

    private val lock = Mutex()

    private val _state = MutableStateFlow(AuthState.CHECKING)
    val state: StateFlow<AuthState> = _state.asStateFlow()

    private val _events = MutableSharedFlow<AuthEvent>(extraBufferCapacity = EVENTS_BUFFER)
    val events: SharedFlow<AuthEvent> = _events.asSharedFlow()

    /** Set once the app has spent its one automatic re-login for this process. */
    private var automaticAttemptUsed = false

    /** Prevents repeating the 5-second notice on every refresh / recomposition. */
    private var noticePublished = false

    val activeSourceId: StateFlow<String> = activeSource.activeSourceId

    fun currentDataSource(): CourseDataSource =
        registry.require(activeSource.activeSourceId.value)

    fun dataSource(id: String): CourseDataSource = registry.require(id)

    fun savedUsername(): String? {
        val source = currentDataSource()
        return source.authProvider.savedUsername()
            ?: credentials.read(source.descriptor.id)?.username
    }

    fun savedUsername(dataSourceId: String): String? {
        val source = registry.find(dataSourceId) ?: return null
        return source.authProvider.savedUsername() ?: credentials.read(dataSourceId)?.username
    }

    suspend fun hasLocalSession(): Boolean = currentDataSource().authProvider.hasLocalSession()

    /** Startup entry point. Never leaves the user on a blank screen when a cache exists. */
    suspend fun bootstrap(): AuthState = lock.withLock {
        _state.value = AuthState.CHECKING
        val source = currentDataSource()
        val state = try {
            when {
                !source.authProvider.hasLocalSession() -> recoverOrFallbackLocked(source)
                else -> when (source.authProvider.checkSession()) {
                    SessionStatus.VALID -> {
                        logger.event(LogEvents.SESSION_CHECK_VALID)
                        automaticAttemptUsed = false
                        AuthState.AUTHENTICATED
                    }

                    SessionStatus.INVALID -> {
                        logger.event(LogEvents.SESSION_CHECK_INVALID)
                        source.authProvider.clearSession()
                        attemptRecoveryLocked(source)
                    }

                    SessionStatus.UNKNOWN -> {
                        logger.event(LogEvents.SESSION_CHECK_UNKNOWN)
                        if (cacheAvailability.hasCache(source.descriptor.id)) {
                            AuthState.CACHED_ONLY
                        } else {
                            // The network may be down and nothing is cached; the schedule screen
                            // offers retry, which is still better than a login form that cannot work.
                            AuthState.AUTHENTICATED
                        }
                    }

                    SessionStatus.ABSENT -> recoverOrFallbackLocked(source)
                }
            }
        } catch (e: Throwable) {
            logger.failure(LogEvents.SESSION_CHECK_UNKNOWN, e)
            if (cacheAvailability.hasCache(source.descriptor.id)) {
                AuthState.CACHED_ONLY
            } else {
                AuthState.UNAUTHENTICATED
            }
        }
        _state.value = state
        state
    }

    suspend fun loginWithPassword(username: String, password: String): AppResult<Unit> = lock.withLock {
        val source = currentDataSource()
        if (!source.descriptor.capabilities.supportsPasswordLogin) {
            return@withLock AppResult.Failure(AppError.LoginFailed)
        }
        val normalized = username.trim()
        val result = source.authProvider.loginWithPassword(normalized, password)
        if (result is AppResult.Success) {
            onManualLoginSucceededLocked(
                source,
                StoredCredential(
                    dataSourceId = source.descriptor.id,
                    loginMethod = StoredCredential.METHOD_PASSWORD,
                    username = normalized,
                    password = password,
                ),
            )
        } else {
            // A failed manual attempt leaves the login screen in control; the cache is untouched.
            _state.value = AuthState.UNAUTHENTICATED
        }
        result
    }

    /** Asks the current source to send a short-lived login code (e.g. enterprise WeChat). */
    suspend fun requestLoginCode(username: String): AppResult<Unit> = lock.withLock {
        val source = currentDataSource()
        if (!source.descriptor.capabilities.supportsSmsCodeLogin) {
            return@withLock AppResult.Failure(AppError.LoginFailed)
        }
        source.authProvider.requestLoginCode(username.trim())
    }

    /**
     * Completes a code-based login. Only the account hint is persisted; the code itself is
     * short-lived and is never written to disk.
     */
    suspend fun loginWithSmsCode(username: String, code: String): AppResult<Unit> = lock.withLock {
        val source = currentDataSource()
        if (!source.descriptor.capabilities.supportsSmsCodeLogin) {
            return@withLock AppResult.Failure(AppError.LoginFailed)
        }
        val normalized = username.trim()
        val result = source.authProvider.loginWithSmsCode(normalized, code.trim())
        if (result is AppResult.Success) {
            onManualLoginSucceededLocked(
                source,
                StoredCredential(
                    dataSourceId = source.descriptor.id,
                    loginMethod = StoredCredential.METHOD_SMS,
                    username = normalized,
                ),
            )
        } else {
            _state.value = AuthState.UNAUTHENTICATED
        }
        result
    }

    /**
     * Called when a course request reports an expired session. Attempts at most one automatic
     * re-login; a failure leaves the user in [AuthState.CACHED_ONLY].
     *
     * @return true when a new session was obtained, so the caller may retry the request once
     */
    suspend fun recoverAfterExpiry(): Boolean = lock.withLock {
        val source = currentDataSource()
        _state.value = AuthState.EXPIRED
        source.authProvider.clearSession()
        val result = attemptRecoveryLocked(source)
        _state.value = result
        result == AuthState.AUTHENTICATED
    }

    /** User-initiated logout. Cache clearing is the caller's responsibility (security-first). */
    suspend fun logout() = lock.withLock {
        val source = currentDataSource()
        source.authProvider.logout()
        credentials.clear(source.descriptor.id)
        automaticAttemptUsed = false
        noticePublished = false
        _state.value = AuthState.UNAUTHENTICATED
        logger.event(LogEvents.SESSION_CLEARED)
    }

    /**
     * Opens the login screen for an already-authenticated user. It deliberately keeps the
     * session, credentials and cache; it only lets the user pick another source or sign in again.
     */
    fun beginRelogin() {
        automaticAttemptUsed = false
        noticePublished = false
        _state.value = AuthState.UNAUTHENTICATED
    }

    /**
     * Switches the active source without touching any other source's data. Only meaningful on
     * the login screen; an authenticated switch is ignored.
     */
    fun switchDataSource(dataSourceId: String) {
        if (_state.value == AuthState.AUTHENTICATED) return
        val source = registry.find(dataSourceId) ?: return
        activeSource.setActiveSource(source.descriptor.id)
        automaticAttemptUsed = false
        noticePublished = false
        _state.value = AuthState.UNAUTHENTICATED
    }

    /** Background/notification check; never navigates and never clears the cache. */
    suspend fun validateSession(): SessionStatus = currentDataSource().authProvider.checkSession()

    private suspend fun recoverOrFallbackLocked(source: CourseDataSource): AuthState {
        val cached = cacheAvailability.hasCache(source.descriptor.id)
        val credential = credentials.read(source.descriptor.id)
        val canRecover = source.descriptor.capabilities.supportsAutomaticRecovery &&
            !credential?.password.isNullOrBlank()
        if (!canRecover) {
            return if (cached) {
                publishExpiryNoticeLocked()
                AuthState.CACHED_ONLY
            } else {
                AuthState.UNAUTHENTICATED
            }
        }
        return attemptRecoveryLocked(source)
    }

    private suspend fun attemptRecoveryLocked(source: CourseDataSource): AuthState {
        if (automaticAttemptUsed) {
            return if (cacheAvailability.hasCache(source.descriptor.id)) {
                publishExpiryNoticeLocked()
                AuthState.CACHED_ONLY
            } else {
                AuthState.UNAUTHENTICATED
            }
        }
        val credential = credentials.read(source.descriptor.id)
        val username = credential?.username
        val password = credential?.password
        if (username.isNullOrBlank() || password.isNullOrBlank()) {
            return if (cacheAvailability.hasCache(source.descriptor.id)) {
                publishExpiryNoticeLocked()
                AuthState.CACHED_ONLY
            } else {
                AuthState.UNAUTHENTICATED
            }
        }

        automaticAttemptUsed = true
        _state.value = AuthState.RECOVERING
        logger.event(LogEvents.AUTH_RECOVERY_STARTED)
        val result = source.authProvider.loginWithPassword(username, password)
        return when (result) {
            is AppResult.Success -> {
                logger.event(LogEvents.AUTH_RECOVERY_SUCCESS)
                _events.tryEmit(AuthEvent.Recovered(source.descriptor.id))
                AuthState.AUTHENTICATED
            }

            is AppResult.Failure -> {
                logger.failure(LogEvents.AUTH_RECOVERY_FAILED, result.cause)
                if (cacheAvailability.hasCache(source.descriptor.id)) {
                    publishExpiryNoticeLocked()
                    AuthState.CACHED_ONLY
                } else {
                    AuthState.UNAUTHENTICATED
                }
            }
        }
    }

    private fun onManualLoginSucceededLocked(source: CourseDataSource, credential: StoredCredential) {
        credentials.save(credential)
        automaticAttemptUsed = false
        noticePublished = false
        _state.value = AuthState.AUTHENTICATED
        logger.event(LogEvents.LOGIN_SUCCESS)
        _events.tryEmit(AuthEvent.Recovered(source.descriptor.id))
    }

    private fun publishExpiryNoticeLocked(): AuthState {
        if (!noticePublished) {
            noticePublished = true
            _events.tryEmit(AuthEvent.LoginExpired)
        }
        return AuthState.CACHED_ONLY
    }

    private companion object {
        const val EVENTS_BUFFER = 8
    }
}

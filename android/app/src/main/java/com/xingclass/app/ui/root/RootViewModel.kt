package com.xingclass.app.ui.root

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.xingclass.app.core.AppClock
import com.xingclass.app.domain.auth.AuthManager
import com.xingclass.app.domain.model.AuthEvent
import com.xingclass.app.domain.model.AuthState
import com.xingclass.app.domain.model.AutoTheme
import com.xingclass.app.domain.model.ThemeMode
import com.xingclass.app.domain.repository.SettingsRepository
import com.xingclass.app.ui.util.UiText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class RootDestination {
    CHECKING,
    LOGIN,
    SCHEDULE,
    SETTINGS,
}

data class RootUiState(
    val destination: RootDestination = RootDestination.CHECKING,
    val authState: AuthState = AuthState.CHECKING,
    val themeMode: ThemeMode = ThemeMode.AUTO,
    val darkTheme: Boolean = false,
    val savedAccount: String = "",
    val sessionNotice: UiText? = null,
    /** Changes when a new session starts/ends so screens get fresh ViewModels. */
    val sessionKey: Int = 0,
    /** One-shot counter: the schedule shows a 5 second notice when it changes. */
    val loginExpiredTick: Long = 0L,
)

/**
 * Owns the session gate, the appearance mode and the top level destination.
 *
 * Important: an expired/rejected session never maps to LOGIN here. The only route to LOGIN is
 * "no session and nothing cached" (first run / explicit logout / user-requested re-login).
 * Recovery failures keep the schedule visible and surface a one-shot event instead.
 */
class RootViewModel(
    private val authManager: AuthManager,
    private val settingsRepository: SettingsRepository,
    private val clock: AppClock,
    private val startup: suspend () -> Unit,
) : ViewModel() {

    private val _state = MutableStateFlow(
        RootUiState(
            themeMode = settingsRepository.themeMode.value,
        ).let { state ->
            state.copy(darkTheme = AutoTheme.isDark(state.themeMode, clock.now()))
        },
    )
    val state: StateFlow<RootUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            settingsRepository.themeMode.collect { mode ->
                _state.update {
                    it.copy(themeMode = mode, darkTheme = AutoTheme.isDark(mode, clock.now()))
                }
            }
        }
        viewModelScope.launch {
            // Auto theme only depends on the hour: re-evaluate once a minute, never per second.
            while (true) {
                delay(AUTO_THEME_TICK_MS)
                _state.update {
                    it.copy(darkTheme = AutoTheme.isDark(it.themeMode, clock.now()))
                }
            }
        }
        viewModelScope.launch {
            authManager.events.collect { event ->
                when (event) {
                    AuthEvent.LoginExpired -> _state.update {
                        it.copy(loginExpiredTick = it.loginExpiredTick + 1)
                    }

                    is AuthEvent.Recovered -> Unit
                }
            }
        }
        viewModelScope.launch {
            authManager.state.collect { authState ->
                _state.update { it.copy(authState = authState) }
            }
        }
        viewModelScope.launch { bootstrap() }
    }

    private suspend fun bootstrap() {
        _state.update { it.copy(destination = RootDestination.CHECKING) }
        try {
            startup()
        } catch (e: Throwable) {
            // Migration is best effort; a failure must not block the login/schedule path.
        }
        val savedAccount = withContext(Dispatchers.IO) { authManager.savedUsername().orEmpty() }
        _state.update { it.copy(savedAccount = savedAccount) }
        val authState = authManager.bootstrap()
        _state.update { current ->
            when (authState) {
                AuthState.UNAUTHENTICATED -> current.copy(destination = RootDestination.LOGIN)
                else -> current.copy(destination = RootDestination.SCHEDULE)
            }
        }
    }

    fun onLoginSuccess() {
        val sessionKey = _state.value.sessionKey + 1
        _state.update {
            it.copy(
                destination = RootDestination.SCHEDULE,
                sessionNotice = null,
                sessionKey = sessionKey,
                loginExpiredTick = 0L,
            )
        }
        viewModelScope.launch {
            val account = withContext(Dispatchers.IO) { authManager.savedUsername().orEmpty() }
            _state.update {
                if (it.sessionKey == sessionKey) it.copy(savedAccount = account) else it
            }
        }
    }

    /** Called by the schedule once it has started showing the one-shot login-expired notice. */
    fun consumeLoginExpired() {
        _state.update { if (it.loginExpiredTick == 0L) it else it.copy(loginExpiredTick = 0L) }
    }

    /** Opens the login screen without deleting any cache ("重新登录" / "切换数据源"). */
    fun onRelogin() {
        authManager.beginRelogin()
        _state.update {
            it.copy(
                destination = RootDestination.LOGIN,
                sessionNotice = null,
                sessionKey = it.sessionKey + 1,
                loginExpiredTick = 0L,
            )
        }
    }

    fun onOpenSettings() {
        _state.update { it.copy(destination = RootDestination.SETTINGS) }
    }

    /**
     * A course notification was tapped. If the user is in Settings, return to the schedule;
     * the schedule itself then scrolls to the real current week (see focusTodayTick).
     */
    fun onNotificationOpen() {
        if (_state.value.destination == RootDestination.SETTINGS) {
            _state.update { it.copy(destination = RootDestination.SCHEDULE) }
        }
    }

    fun onBackFromSettings() {
        _state.update { it.copy(destination = RootDestination.SCHEDULE) }
    }

    fun onLoggedOut() {
        _state.update {
            it.copy(
                destination = RootDestination.LOGIN,
                savedAccount = "",
                sessionNotice = null,
                sessionKey = it.sessionKey + 1,
                loginExpiredTick = 0L,
            )
        }
    }

    fun setThemeMode(mode: ThemeMode) {
        settingsRepository.setThemeMode(mode)
    }

    fun cycleThemeMode() {
        val next = when (_state.value.themeMode) {
            ThemeMode.AUTO -> ThemeMode.LIGHT
            ThemeMode.LIGHT -> ThemeMode.DARK
            ThemeMode.DARK -> ThemeMode.AUTO
        }
        settingsRepository.setThemeMode(next)
    }

    companion object {
        private const val AUTO_THEME_TICK_MS = 60_000L

        fun factory(
            container: com.xingclass.app.di.AppContainer,
        ): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                RootViewModel(
                    authManager = container.authManager,
                    settingsRepository = container.settingsRepository,
                    clock = container.clock,
                    startup = { container.legacyMigration.migrate() },
                )
            }
        }
    }
}

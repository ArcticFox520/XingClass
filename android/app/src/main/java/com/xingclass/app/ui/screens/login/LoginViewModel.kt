package com.xingclass.app.ui.screens.login

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.xingclass.app.R
import com.xingclass.app.core.AppError
import com.xingclass.app.core.AppResult
import com.xingclass.app.domain.auth.AuthManager
import com.xingclass.app.domain.auth.LoginDiagnostics
import com.xingclass.app.domain.datasource.DataSourceRegistry
import com.xingclass.app.domain.model.ChaoxingKey
import com.xingclass.app.domain.model.DataSourceOption
import com.xingclass.app.domain.model.LoginUiSpec
import com.xingclass.app.domain.repository.SettingsRepository
import com.xingclass.app.ui.util.UiText
import com.xingclass.app.ui.util.toUiText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class LoginUiState(
    val account: String = "",
    val password: String = "",
    val passwordVisible: Boolean = false,
    val verificationCode: String = "",
    val loading: Boolean = false,
    val requestingCode: Boolean = false,
    val codeCountdownSeconds: Int = 0,
    val codeSent: Boolean = false,
    val error: UiText? = null,
    val diagnostics: String? = null,
    val loggedIn: Boolean = false,
    val dataSources: List<DataSourceOption> = emptyList(),
    val selectedSourceId: String = "",
    val loginSpec: LoginUiSpec = LoginUiSpec.AccountPassword,
)

/**
 * Login screen state for every data source.
 *
 * The screen renders [LoginUiState.loginSpec]; it never tests the source id. Two presets exist:
 * account/password (Chaoxing) and account + short-lived code (school 教务, code delivered by
 * enterprise WeChat). Neither the password nor the code is persisted.
 */
class LoginViewModel(
    private val authManager: AuthManager,
    private val registry: DataSourceRegistry,
    private val settingsRepository: SettingsRepository,
    private val loginDiagnostics: LoginDiagnostics,
    initialAccount: String = "",
    /** Lets Core re-evaluate the notification for the newly selected source. */
    private val onSourceChanged: () -> Unit = {},
) : ViewModel() {

    private val initialSourceId = authManager.activeSourceId.value
    private val initialSource = registry.require(initialSourceId)

    private val _state = MutableStateFlow(
        LoginUiState(
            account = initialAccount,
            dataSources = registry.options,
            selectedSourceId = initialSourceId,
            loginSpec = initialSource.descriptor.login,
        ),
    )
    val state: StateFlow<LoginUiState> = _state.asStateFlow()

    private var countdownJob: Job? = null

    fun onSelectDataSource(dataSourceId: String) {
        val current = _state.value
        if (current.loading || current.requestingCode || current.selectedSourceId == dataSourceId) return
        val source = registry.find(dataSourceId) ?: return
        countdownJob?.cancel()
        authManager.switchDataSource(dataSourceId)
        onSourceChanged()
        _state.update {
            it.copy(
                selectedSourceId = dataSourceId,
                loginSpec = source.descriptor.login,
                account = "",
                password = "",
                passwordVisible = false,
                verificationCode = "",
                requestingCode = false,
                codeCountdownSeconds = 0,
                codeSent = false,
                error = null,
                diagnostics = null,
            )
        }
        viewModelScope.launch {
            val account = withContext(Dispatchers.IO) {
                authManager.savedUsername(dataSourceId).orEmpty()
            }
            _state.update {
                if (it.selectedSourceId == dataSourceId) it.copy(account = account) else it
            }
        }
    }

    fun onAccountChange(value: String) {
        _state.update { it.copy(account = value, error = null) }
    }

    fun onPasswordChange(value: String) {
        _state.update { it.copy(password = value, error = null) }
    }

    fun onCodeChange(value: String) {
        _state.update {
            it.copy(
                verificationCode = value.filter(Char::isDigit).take(CODE_LENGTH),
                error = null,
            )
        }
    }

    fun togglePasswordVisibility() {
        _state.update { it.copy(passwordVisible = !it.passwordVisible) }
    }

    /**
     * The settings page is only reachable after login, so the login screen needs its own
     * read/write path: otherwise a rotated or mistyped key would lock the user out permanently.
     */
    fun currentCryptoKey(): String = settingsRepository.cryptoKey.value

    fun saveCryptoKey(key: String): Boolean = settingsRepository.setCryptoKey(key)

    fun resetCryptoKey() {
        settingsRepository.setCryptoKey(ChaoxingKey.DEFAULT)
    }

    fun requestCode() {
        val current = _state.value
        if (current.loginSpec !is LoginUiSpec.AccountSmsCode) return
        if (current.requestingCode || current.codeCountdownSeconds > 0 || current.loading) return
        if (current.account.isBlank()) {
            _state.update { it.copy(error = UiText.res(R.string.login_error_account_required)) }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(requestingCode = true, error = null) }
            when (val result = authManager.requestLoginCode(current.account)) {
                is AppResult.Success -> {
                    _state.update {
                        it.copy(
                            requestingCode = false,
                            codeSent = true,
                            codeCountdownSeconds = RESEND_SECONDS,
                        )
                    }
                    startCountdown()
                }

                is AppResult.Failure -> {
                    val rateLimit = result.error as? AppError.RateLimited
                    _state.update {
                        it.copy(
                            requestingCode = false,
                            error = result.error.toUiText(),
                            codeCountdownSeconds =
                                rateLimit?.retryAfterSeconds ?: it.codeCountdownSeconds,
                        )
                    }
                    if (rateLimit != null && rateLimit.retryAfterSeconds > 0) {
                        startCountdown()
                    }
                }
            }
        }
    }

    /** Opens the sanitized auth log even when login itself failed. */
    fun showDiagnostics() {
        _state.update { it.copy(diagnostics = loginDiagnostics.recentText()) }
    }

    fun dismissDiagnostics() {
        _state.update { it.copy(diagnostics = null) }
    }

    fun submit() {
        val current = _state.value
        if (current.loading) return

        if (current.account.isBlank()) {
            _state.update { it.copy(error = UiText.res(R.string.login_error_account_required)) }
            return
        }

        when (current.loginSpec) {
            LoginUiSpec.AccountPassword -> {
                if (current.password.isEmpty()) {
                    _state.update { it.copy(error = UiText.res(R.string.login_error_password_required)) }
                    return
                }
                viewModelScope.launch {
                    _state.update { it.copy(loading = true, error = null) }
                    when (val result = authManager.loginWithPassword(current.account, current.password)) {
                        is AppResult.Success -> _state.update {
                            // Clear the password from memory as soon as the session exists.
                            it.copy(loading = false, loggedIn = true, password = "")
                        }

                        is AppResult.Failure -> _state.update {
                            it.copy(loading = false, error = result.error.toUiText())
                        }
                    }
                }
            }

            LoginUiSpec.AccountSmsCode -> {
                if (current.verificationCode.isBlank()) {
                    _state.update { it.copy(error = UiText.res(R.string.login_error_code_required)) }
                    return
                }
                viewModelScope.launch {
                    _state.update { it.copy(loading = true, error = null) }
                    when (
                        val result = authManager.loginWithSmsCode(
                            current.account,
                            current.verificationCode,
                        )
                    ) {
                        is AppResult.Success -> _state.update {
                            it.copy(loading = false, loggedIn = true, verificationCode = "")
                        }

                        is AppResult.Failure -> _state.update {
                            it.copy(loading = false, error = result.error.toUiText())
                        }
                    }
                }
            }
        }
    }

    private fun startCountdown() {
        countdownJob?.cancel()
        countdownJob = viewModelScope.launch {
            while (_state.value.codeCountdownSeconds > 0) {
                delay(1_000)
                _state.update {
                    if (it.codeCountdownSeconds <= 0) it
                    else it.copy(codeCountdownSeconds = it.codeCountdownSeconds - 1)
                }
            }
        }
    }

    override fun onCleared() {
        countdownJob?.cancel()
        super.onCleared()
    }

    companion object {
        private const val RESEND_SECONDS = 60
        private const val CODE_LENGTH = 8

        fun factory(
            authManager: AuthManager,
            registry: DataSourceRegistry,
            settingsRepository: SettingsRepository,
            loginDiagnostics: LoginDiagnostics,
            initialAccount: String = "",
            onSourceChanged: () -> Unit = {},
        ): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                LoginViewModel(
                    authManager = authManager,
                    registry = registry,
                    settingsRepository = settingsRepository,
                    loginDiagnostics = loginDiagnostics,
                    initialAccount = initialAccount,
                    onSourceChanged = onSourceChanged,
                )
            }
        }
    }
}

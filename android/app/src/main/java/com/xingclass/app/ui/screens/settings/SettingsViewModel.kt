package com.xingclass.app.ui.screens.settings

import android.app.Activity
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.xingclass.app.R
import com.xingclass.app.core.AppError
import com.xingclass.app.core.AppResult
import com.xingclass.app.domain.auth.AuthManager
import com.xingclass.app.domain.datasource.DataSourceRegistry
import com.xingclass.app.domain.model.AuthState
import com.xingclass.app.domain.model.ChaoxingKey
import com.xingclass.app.domain.model.ExportDocument
import com.xingclass.app.domain.model.ThemeMode
import com.xingclass.app.domain.repository.CourseRepository
import com.xingclass.app.domain.repository.DiagnosticsRepository
import com.xingclass.app.domain.repository.SettingsRepository
import com.xingclass.app.keepalive.KeepAliveManager
import com.xingclass.app.keepalive.KeepAlivePermissions
import com.xingclass.app.notification.CourseNotificationCoordinator
import com.xingclass.app.ui.util.UiText
import com.xingclass.app.ui.util.maskAccount
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class SettingsUiState(
    val themeMode: ThemeMode = ThemeMode.AUTO,
    val maskedAccount: String? = null,
    val dataSourceName: String = "",
    val dataSourceSubtitle: String = "",
    val supportsPasswordLogin: Boolean = true,
    val lastSyncedAtMillis: Long? = null,
    val versionName: String = "",
    val cryptoKey: String = ChaoxingKey.DEFAULT,
    val cryptoKeyDraft: String = ChaoxingKey.DEFAULT,
    val message: UiText? = null,
    val loggingOut: Boolean = false,
    val exportDocument: ExportDocument? = null,
    val notificationsEnabled: Boolean = true,
    val notificationPermissionGranted: Boolean = true,
    val keepAliveEnabled: Boolean = false,
    val overlayGranted: Boolean = false,
    val batteryOptimizationIgnored: Boolean = false,
)

class SettingsViewModel(
    private val authManager: AuthManager,
    private val courseRepository: CourseRepository,
    private val settingsRepository: SettingsRepository,
    private val diagnosticsRepository: DiagnosticsRepository,
    private val registry: DataSourceRegistry,
    private val notificationCoordinator: CourseNotificationCoordinator,
    private val keepAliveManager: KeepAliveManager,
    versionName: String,
) : ViewModel() {

    private val sourceDescriptor = registry.require(authManager.activeSourceId.value).descriptor

    private val _state = MutableStateFlow(
        SettingsUiState(
            themeMode = settingsRepository.themeMode.value,
            maskedAccount = null,
            dataSourceName = sourceDescriptor.displayName,
            dataSourceSubtitle = sourceDescriptor.subtitle,
            supportsPasswordLogin = sourceDescriptor.capabilities.supportsPasswordLogin,
            versionName = versionName,
            cryptoKey = settingsRepository.cryptoKey.value,
            cryptoKeyDraft = settingsRepository.cryptoKey.value,
            notificationsEnabled = settingsRepository.notificationsEnabled.value,
            keepAliveEnabled = settingsRepository.keepAliveEnabled.value,
        ),
    )
    val state: StateFlow<SettingsUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            settingsRepository.themeMode.collect { mode ->
                _state.update { it.copy(themeMode = mode) }
            }
        }
        viewModelScope.launch {
            settingsRepository.notificationsEnabled.collect { enabled ->
                _state.update { it.copy(notificationsEnabled = enabled) }
            }
        }
        viewModelScope.launch {
            settingsRepository.keepAliveEnabled.collect { enabled ->
                _state.update { it.copy(keepAliveEnabled = enabled) }
            }
        }
        viewModelScope.launch {
            val label = withContext(Dispatchers.IO) { accountLabel() }
            _state.update { it.copy(maskedAccount = label) }
        }
        viewModelScope.launch {
            val cached = try {
                courseRepository.getCachedCourses()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                null
            }
            if (cached != null) {
                _state.update { it.copy(lastSyncedAtMillis = cached.savedAtMillis) }
            }
        }
        refreshPermissions()
    }

    fun setThemeMode(mode: ThemeMode) {
        settingsRepository.setThemeMode(mode)
    }

    fun onCryptoKeyChange(value: String) {
        _state.update { it.copy(cryptoKeyDraft = value) }
    }

    fun saveCryptoKey() {
        val draft = _state.value.cryptoKeyDraft
        if (!ChaoxingKey.isValid(draft) || !settingsRepository.setCryptoKey(draft)) {
            _state.update { it.copy(message = UiText.res(R.string.settings_key_invalid)) }
            return
        }
        val stored = settingsRepository.cryptoKey.value
        _state.update {
            it.copy(
                cryptoKey = stored,
                cryptoKeyDraft = stored,
                message = UiText.res(R.string.settings_key_saved),
            )
        }
    }

    fun resetCryptoKey() {
        settingsRepository.setCryptoKey(ChaoxingKey.DEFAULT)
        val stored = settingsRepository.cryptoKey.value
        _state.update {
            it.copy(
                cryptoKey = stored,
                cryptoKeyDraft = stored,
                message = UiText.res(R.string.settings_key_reset),
            )
        }
    }

    fun clearCache() {
        viewModelScope.launch {
            courseRepository.clearCourses()
            _state.update {
                it.copy(
                    lastSyncedAtMillis = null,
                    message = UiText.res(R.string.schedule_cache_cleared),
                )
            }
        }
    }

    fun dismissMessage() {
        _state.update { it.copy(message = null) }
    }

    fun setNotificationsEnabled(enabled: Boolean) {
        settingsRepository.setNotificationsEnabled(enabled)
        notificationCoordinator.launchReevaluate()
        refreshPermissions()
    }

    fun setKeepAliveEnabled(enabled: Boolean) {
        keepAliveManager.setEnabled(enabled)
        refreshPermissions()
    }

    fun requestOverlayPermission(activity: Activity) {
        keepAliveManager.requestOverlayPermission(activity)
    }

    fun requestBatteryOptimizationExemption(activity: Activity) {
        keepAliveManager.requestBatteryOptimizationExemption(activity)
    }

    fun openAutostartSettings(activity: Activity) {
        keepAliveManager.openAutostartSettings(activity)
    }

    fun openNotificationSettings(activity: Activity) {
        keepAliveManager.openNotificationSettings(activity)
    }

    /** Called when Settings resumes, because permissions can change outside the app. */
    fun refreshPermissions() {
        // If the user just granted the overlay permission, attach the overlay now.
        keepAliveManager.applyFromSettings()
        val permissions = keepAliveManager.permissions()
        _state.update {
            it.copy(
                overlayGranted = permissions.overlayGranted,
                batteryOptimizationIgnored = permissions.batteryOptimizationIgnored,
                notificationPermissionGranted = permissions.notificationsEnabled,
            )
        }
        if (permissions.notificationsEnabled && settingsRepository.notificationsEnabled.value) {
            // Permission may have just been granted in system settings; restore the notification.
            notificationCoordinator.launchReevaluate()
        }
    }

    fun exportLogs() {
        viewModelScope.launch {
            when (val result = diagnosticsRepository.exportLogs()) {
                is AppResult.Success -> _state.update { it.copy(exportDocument = result.value) }
                is AppResult.Failure -> _state.update {
                    it.copy(message = UiText.res(R.string.settings_export_failed))
                }
            }
        }
    }

    fun exportCourses() {
        viewModelScope.launch {
            when (val result = diagnosticsRepository.exportCourses()) {
                is AppResult.Success -> _state.update { it.copy(exportDocument = result.value) }
                is AppResult.Failure -> _state.update {
                    it.copy(
                        message = if (result.error == AppError.NoData) {
                            UiText.res(R.string.settings_export_no_data)
                        } else {
                            UiText.res(R.string.settings_export_failed)
                        },
                    )
                }
            }
        }
    }

    fun consumeExport() {
        _state.update { it.copy(exportDocument = null) }
    }

    fun logout(onLoggedOut: () -> Unit) {
        if (_state.value.loggingOut) return
        _state.update { it.copy(loggingOut = true) }
        viewModelScope.launch {
            authManager.logout()
            try {
                courseRepository.clearCourses()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // Logout must still complete when the cache cannot be cleared.
            }
            _state.update { it.copy(loggingOut = false) }
            onLoggedOut()
        }
    }

    private fun accountLabel(): String? {
        val descriptor = registry.require(authManager.activeSourceId.value).descriptor
        val username = authManager.savedUsername()?.let(::maskAccount)
        if (username != null) return username
        return if (authManager.state.value == AuthState.AUTHENTICATED ||
            authManager.state.value == AuthState.CACHED_ONLY
        ) {
            descriptor.displayName
        } else {
            null
        }
    }

    fun refreshAccountLabel() {
        viewModelScope.launch {
            val label = withContext(Dispatchers.IO) { accountLabel() }
            _state.update { it.copy(maskedAccount = label) }
        }
    }

    companion object {
        fun factory(
            authManager: AuthManager,
            courseRepository: CourseRepository,
            settingsRepository: SettingsRepository,
            diagnosticsRepository: DiagnosticsRepository,
            registry: DataSourceRegistry,
            notificationCoordinator: CourseNotificationCoordinator,
            keepAliveManager: KeepAliveManager,
            versionName: String,
        ): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                SettingsViewModel(
                    authManager = authManager,
                    courseRepository = courseRepository,
                    settingsRepository = settingsRepository,
                    diagnosticsRepository = diagnosticsRepository,
                    registry = registry,
                    notificationCoordinator = notificationCoordinator,
                    keepAliveManager = keepAliveManager,
                    versionName = versionName,
                )
            }
        }
    }
}

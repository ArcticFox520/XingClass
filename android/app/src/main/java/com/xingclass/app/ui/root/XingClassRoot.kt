package com.xingclass.app.ui.root

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.xingclass.app.R
import com.xingclass.app.di.AppContainer
import com.xingclass.app.ui.components.BrandMark
import com.xingclass.app.ui.components.neumorphic.NeumorphicLoadingDots
import com.xingclass.app.ui.screens.login.LoginScreen
import com.xingclass.app.ui.screens.login.LoginViewModel
import com.xingclass.app.ui.screens.schedule.ScheduleScreen
import com.xingclass.app.ui.screens.schedule.ScheduleViewModel
import com.xingclass.app.ui.screens.settings.SettingsScreen
import com.xingclass.app.ui.screens.settings.SettingsViewModel
import com.xingclass.app.ui.theme.LocalNeumorphicColors
import com.xingclass.app.ui.theme.XingClassType
import com.xingclass.app.ui.theme.XingClassTheme
import com.xingclass.app.ui.util.findActivity

/**
 * Single activity root. Navigation is a tiny state machine (checking / login / schedule /
 * settings); no navigation library is needed for four destinations.
 */
@Composable
fun XingClassRoot(
    container: AppContainer,
    focusTodayTick: Long = 0L,
) {
    val rootViewModel: RootViewModel = viewModel(factory = RootViewModel.factory(container))
    val rootState by rootViewModel.state.collectAsStateWithLifecycle()
    val view = LocalView.current

    LaunchedEffect(focusTodayTick) {
        if (focusTodayTick > 0L) rootViewModel.onNotificationOpen()
    }

    SideEffect {
        val activity = view.context.findActivity() ?: return@SideEffect
        WindowCompat.getInsetsController(activity.window, view).apply {
            isAppearanceLightStatusBars = !rootState.darkTheme
            isAppearanceLightNavigationBars = !rootState.darkTheme
        }
    }

    XingClassTheme(darkTheme = rootState.darkTheme) {
        val colors = LocalNeumorphicColors.current
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(colors.background)
                .safeDrawingPadding(),
        ) {
            when (rootState.destination) {
                RootDestination.CHECKING -> BootScreen()

                RootDestination.LOGIN -> LoginRoute(
                    container = container,
                    rootState = rootState,
                    rootViewModel = rootViewModel,
                )

                RootDestination.SCHEDULE -> ScheduleRoute(
                    container = container,
                    rootState = rootState,
                    rootViewModel = rootViewModel,
                    focusTodayTick = focusTodayTick,
                )

                RootDestination.SETTINGS -> SettingsRoute(
                    container = container,
                    rootState = rootState,
                    rootViewModel = rootViewModel,
                )
            }
        }
    }
}

@Composable
private fun LoginRoute(
    container: AppContainer,
    rootState: RootUiState,
    rootViewModel: RootViewModel,
) {
    val viewModel: LoginViewModel = viewModel(
        key = "login-${rootState.sessionKey}",
        factory = LoginViewModel.factory(
            authManager = container.authManager,
            registry = container.dataSourceRegistry,
            settingsRepository = container.settingsRepository,
            loginDiagnostics = container.loginDiagnostics,
            initialAccount = rootState.savedAccount,
            onSourceChanged = { container.notificationCoordinator.launchReevaluate() },
        ),
    )
    val state by viewModel.state.collectAsStateWithLifecycle()

    LoginScreen(
        state = state,
        sessionNotice = rootState.sessionNotice,
        onAccountChange = viewModel::onAccountChange,
        onPasswordChange = viewModel::onPasswordChange,
        onTogglePasswordVisible = viewModel::togglePasswordVisibility,
        onCodeChange = viewModel::onCodeChange,
        onRequestCode = viewModel::requestCode,
        onSubmit = viewModel::submit,
        onLoggedIn = rootViewModel::onLoginSuccess,
        onSelectDataSource = viewModel::onSelectDataSource,
        onShowDiagnostics = viewModel::showDiagnostics,
        onDismissDiagnostics = viewModel::dismissDiagnostics,
        currentCryptoKey = viewModel::currentCryptoKey,
        onSaveCryptoKey = viewModel::saveCryptoKey,
        onResetCryptoKey = viewModel::resetCryptoKey,
    )
}

@Composable
private fun ScheduleRoute(
    container: AppContainer,
    rootState: RootUiState,
    rootViewModel: RootViewModel,
    focusTodayTick: Long,
) {
    val viewModel: ScheduleViewModel = viewModel(
        key = "schedule-${rootState.sessionKey}",
        factory = ScheduleViewModel.factory(
            courseRepository = container.courseRepository,
            authManager = container.authManager,
            clock = container.clock,
        ),
    )
    val state by viewModel.state.collectAsStateWithLifecycle()

    LaunchedEffect(focusTodayTick) {
        if (focusTodayTick > 0L) viewModel.focusToday()
    }

    ScheduleScreen(
        state = state,
        themeMode = rootState.themeMode,
        loginExpiredTick = rootState.loginExpiredTick,
        onCycleTheme = rootViewModel::cycleThemeMode,
        onRefresh = { viewModel.refresh(manual = true) },
        onSelectWeek = viewModel::selectWeek,
        onGoToCurrentWeek = viewModel::goToCurrentWeek,
        onDayTabClick = viewModel::toggleDay,
        onCourseClick = { course -> viewModel.openDay(course.day) },
        onCloseDay = viewModel::closeDay,
        onOpenSettings = rootViewModel::onOpenSettings,
        onDismissMessage = viewModel::dismissMessage,
        onLoginExpiredShown = rootViewModel::consumeLoginExpired,
    )
}

@Composable
private fun SettingsRoute(
    container: AppContainer,
    rootState: RootUiState,
    rootViewModel: RootViewModel,
) {
    val viewModel: SettingsViewModel = viewModel(
        key = "settings-${rootState.sessionKey}",
        factory = SettingsViewModel.factory(
            authManager = container.authManager,
            courseRepository = container.courseRepository,
            settingsRepository = container.settingsRepository,
            diagnosticsRepository = container.diagnosticsRepository,
            registry = container.dataSourceRegistry,
            notificationCoordinator = container.notificationCoordinator,
            keepAliveManager = container.keepAliveManager,
            versionName = container.appVersionName,
        ),
    )
    val state by viewModel.state.collectAsStateWithLifecycle()
    val today = remember { container.clock.now().toLocalDate() }
    val context = LocalContext.current
    val activity = context.findActivity()

    SettingsScreen(
        state = state,
        todayDate = today,
        onBack = rootViewModel::onBackFromSettings,
        onThemeChange = viewModel::setThemeMode,
        onCryptoKeyChange = viewModel::onCryptoKeyChange,
        onSaveCryptoKey = viewModel::saveCryptoKey,
        onResetCryptoKey = viewModel::resetCryptoKey,
        onClearCache = viewModel::clearCache,
        onRelogin = rootViewModel::onRelogin,
        onLogout = { viewModel.logout(rootViewModel::onLoggedOut) },
        onDismissMessage = viewModel::dismissMessage,
        onExportLogs = viewModel::exportLogs,
        onExportCourses = viewModel::exportCourses,
        onExportConsumed = viewModel::consumeExport,
        onToggleNotifications = viewModel::setNotificationsEnabled,
        onToggleKeepAlive = viewModel::setKeepAliveEnabled,
        onRequestOverlayPermission = { activity?.let(viewModel::requestOverlayPermission) },
        onRequestBatteryOptimization = { activity?.let(viewModel::requestBatteryOptimizationExemption) },
        onOpenAutostart = { activity?.let(viewModel::openAutostartSettings) },
        onOpenNotificationSettings = { activity?.let(viewModel::openNotificationSettings) },
        onRefresh = {
            viewModel.refreshPermissions()
            viewModel.refreshAccountLabel()
        },
    )
}

@Composable
private fun BootScreen() {
    val colors = LocalNeumorphicColors.current
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            BrandMark()
            Spacer(Modifier.height(16.dp))
            Text(
                text = stringResource(R.string.app_name),
                style = XingClassType.wordmark,
                color = colors.textPrimary,
            )
            Spacer(Modifier.height(20.dp))
            NeumorphicLoadingDots()
        }
    }
}

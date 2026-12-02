package com.xingclass.app.ui.screens.schedule

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.xingclass.app.R
import com.xingclass.app.core.AppClock
import com.xingclass.app.core.AppError
import com.xingclass.app.core.AppResult
import com.xingclass.app.domain.auth.AuthManager
import com.xingclass.app.domain.model.AuthState
import com.xingclass.app.domain.model.CourseCacheSnapshot
import com.xingclass.app.domain.repository.CourseRepository
import com.xingclass.app.ui.schedule.ScheduleUiState
import com.xingclass.app.ui.util.UiText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class ScheduleViewModel(
    private val courseRepository: CourseRepository,
    private val authManager: AuthManager,
    private val clock: AppClock,
) : ViewModel() {

    private val _state = MutableStateFlow(
        ScheduleUiState(
            todayIndex = clock.now().dayOfWeek.value - 1,
            todayDate = clock.now().toLocalDate(),
        ),
    )
    val state: StateFlow<ScheduleUiState> = _state.asStateFlow()

    private var refreshJob: Job? = null

    init {
        viewModelScope.launch {
            authManager.state.collect { authState ->
                _state.update {
                    it.copy(cachedOnly = authState == AuthState.CACHED_ONLY)
                }
            }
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
                applySnapshot(cached, fromCache = true)
            }
            // Online startup always opens the real current week. The cached week is only a
            // fallback until this request succeeds (or permanently when offline).
            launchRefresh(targetWeek = null, manual = false, switching = false)
        }
        viewModelScope.launch {
            while (true) {
                delay(DATE_TICK_MS)
                val today = clock.now().toLocalDate()
                if (today != _state.value.todayDate) {
                    _state.update {
                        it.copy(todayDate = today, todayIndex = today.dayOfWeek.value - 1)
                    }
                }
            }
        }
    }

    fun refresh(manual: Boolean = false) {
        launchRefresh(targetWeek = _state.value.week, manual = manual, switching = false)
    }

    fun selectWeek(week: Int) {
        val current = _state.value
        if (current.refreshing || current.switchingWeek) return
        val maxWeek = current.maxWeek ?: return
        val target = week.coerceIn(1, maxWeek)
        if (target == current.week) return
        launchRefresh(targetWeek = target, manual = false, switching = true)
    }

    /** Jumps back to the server's real current week (fetched without a week parameter). */
    fun goToCurrentWeek() {
        val current = _state.value
        if (current.refreshing || current.switchingWeek || current.isCurrentWeek) return
        launchRefresh(targetWeek = null, manual = false, switching = true)
    }

    /** Notification click: close any drawer and make sure the current week is on screen. */
    fun focusToday() {
        _state.update { it.copy(selectedDay = null) }
        goToCurrentWeek()
    }

    fun toggleDay(day: Int) {
        _state.update {
            it.copy(selectedDay = if (it.selectedDay == day) null else day.coerceIn(0, 6))
        }
    }

    fun openDay(day: Int) {
        _state.update { it.copy(selectedDay = day.coerceIn(0, 6)) }
    }

    fun closeDay() {
        _state.update { it.copy(selectedDay = null) }
    }

    fun dismissMessage() {
        _state.update { it.copy(message = null) }
    }

    private fun launchRefresh(targetWeek: Int?, manual: Boolean, switching: Boolean) {
        if (refreshJob?.isActive == true) return
        refreshJob = viewModelScope.launch {
            performRefresh(targetWeek = targetWeek, manual = manual, switching = switching)
        }
    }

    private suspend fun performRefresh(targetWeek: Int?, manual: Boolean, switching: Boolean) {
        _state.update {
            it.copy(
                refreshing = true,
                switchingWeek = switching,
                error = null,
                message = null,
                selectedDay = if (switching) null else it.selectedDay,
            )
        }

        when (val result = courseRepository.refreshCourses(targetWeek)) {
            is AppResult.Success -> {
                applySnapshot(result.value, fromCache = false)
                _state.update {
                    it.copy(
                        refreshing = false,
                        switchingWeek = false,
                        offline = false,
                        cachedOnly = false,
                        error = null,
                        message = if (manual) UiText.res(R.string.schedule_refresh_success) else null,
                    )
                }
            }

            is AppResult.Failure -> {
                if (result.error == AppError.SessionExpired) {
                    // Never navigate to Login: the cache stays and the one-shot alert is emitted
                    // by AuthManager. The user can keep browsing and re-login from Settings.
                    _state.update { current ->
                        current.copy(
                            refreshing = false,
                            switchingWeek = false,
                            loading = false,
                            cachedOnly = true,
                            fromCache = current.courses.isNotEmpty(),
                            error = null,
                        )
                    }
                    return
                }

                val networkError = result.error == AppError.Network
                if (switching) {
                    // Keep showing the previous week; only report that the switch failed.
                    _state.update {
                        it.copy(
                            refreshing = false,
                            switchingWeek = false,
                            offline = networkError,
                            message = if (networkError) {
                                UiText.res(R.string.schedule_switch_week_offline)
                            } else {
                                UiText.res(R.string.schedule_switch_week_failed)
                            },
                        )
                    }
                    return
                }

                _state.update { current ->
                    val keepData = current.courses.isNotEmpty()
                    current.copy(
                        refreshing = false,
                        loading = false,
                        offline = networkError,
                        error = if (keepData) null else result.error,
                        fromCache = keepData,
                        message = when {
                            keepData && networkError -> UiText.res(R.string.schedule_offline_hint)
                            manual && keepData -> UiText.res(R.string.schedule_refresh_failed_kept_cache)
                            else -> null
                        },
                    )
                }
            }
        }
    }

    private fun applySnapshot(snapshot: CourseCacheSnapshot, fromCache: Boolean) {
        _state.update {
            it.copy(
                courses = snapshot.courses,
                lastSyncedAtMillis = snapshot.savedAtMillis,
                week = snapshot.week,
                realCurrentWeek = snapshot.realCurrentWeek,
                maxWeek = snapshot.maxWeek,
                lessonTimes = snapshot.lessonTimes,
                loading = false,
                fromCache = fromCache,
                error = null,
            )
        }
    }

    companion object {
        private const val DATE_TICK_MS = 60_000L

        fun factory(
            courseRepository: CourseRepository,
            authManager: AuthManager,
            clock: AppClock,
        ): ViewModelProvider.Factory = viewModelFactory {
            initializer { ScheduleViewModel(courseRepository, authManager, clock) }
        }
    }
}

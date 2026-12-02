package com.xingclass.app.domain.repository

import com.xingclass.app.core.AppResult
import com.xingclass.app.domain.model.CourseCacheSnapshot
import com.xingclass.app.domain.model.ThemeMode
import kotlinx.coroutines.flow.StateFlow

/**
 * The only data entry point for the schedule UI and for the notification engine.
 *
 * Every method operates on the active data source; nothing here knows which school/source is
 * selected. Failures never delete a cached schedule.
 */
interface CourseRepository {
    /** Last successfully fetched snapshot of the active source (any week). */
    suspend fun getCachedCourses(): CourseCacheSnapshot?

    /**
     * Remote-first refresh; keeps the cache unchanged on failure. If the source reports an expired
     * session, the core may perform one bounded recovery and retry once.
     *
     * @param targetWeek 1-based teaching week, or null to ask for the source's current week.
     */
    suspend fun refreshCourses(targetWeek: Int?): AppResult<CourseCacheSnapshot>

    /** User-initiated cache clear (logout / settings). Also cancels the course notification. */
    suspend fun clearCourses()

    suspend fun hasCachedCourses(): Boolean

    /**
     * The last successfully fetched *current-week* schedule. Used by the notification engine so a
     * user browsing another week does not change today's notification.
     */
    suspend fun getCurrentWeekCourses(): CourseCacheSnapshot?
}

interface SettingsRepository {
    val themeMode: StateFlow<ThemeMode>

    fun setThemeMode(mode: ThemeMode)

    /**
     * Chaoxing login AES key. The default is a public constant, but it is user-overridable so a
     * server-side key rotation does not require a new app release.
     */
    val cryptoKey: StateFlow<String>

    /**
     * Persists [key] after trimming it.
     *
     * @return false unless the trimmed key is exactly
     * [com.xingclass.app.domain.model.ChaoxingKey.LENGTH] characters; nothing is written then.
     */
    fun setCryptoKey(key: String): Boolean

    /** Course notifications are on by default; the system permission is requested separately. */
    val notificationsEnabled: StateFlow<Boolean>

    fun setNotificationsEnabled(enabled: Boolean)

    /** Overlay-based background keep-alive; requires a separate system permission. */
    val keepAliveEnabled: StateFlow<Boolean>

    fun setKeepAliveEnabled(enabled: Boolean)
}

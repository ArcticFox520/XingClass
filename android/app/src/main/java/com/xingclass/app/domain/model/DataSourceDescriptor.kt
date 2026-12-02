package com.xingclass.app.domain.model

/**
 * How a data source authenticates.
 *
 * The UI only ever renders a [LoginUiSpec]; it never branches on a concrete source id. Two
 * presets are provided: account/password and account + a short-lived code.
 */
sealed interface LoginUiSpec {
    /** Built-in account + password form (the current Chaoxing login). */
    data object AccountPassword : LoginUiSpec

    /**
     * Account + a short-lived verification code sent by the school (in this deployment the code
     * arrives in the enterprise WeChat). No password is stored for this source.
     */
    data object AccountSmsCode : LoginUiSpec
}

/** How often a source is willing to be refreshed by the core scheduler. */
enum class RefreshPolicy {
    /** Refresh whenever the schedule is opened. */
    ON_OPEN,

    /** At most one automatic refresh per day. */
    DAILY,

    /** Only user-initiated refreshes. */
    MANUAL_ONLY,
}

/** Capabilities a source declares so the core never assumes a uniform login/refresh model. */
data class DataSourceCapabilities(
    val supportsPasswordLogin: Boolean,
    val supportsSmsCodeLogin: Boolean = false,
    val supportsAutomaticRecovery: Boolean,
    val supportsBackgroundRefresh: Boolean = true,
    val supportsManualRefresh: Boolean = true,
    val refreshPolicy: RefreshPolicy = RefreshPolicy.ON_OPEN,
    val minimumRefreshIntervalMillis: Long = 0L,
)

/**
 * Stable description of a data source. Persisted ids must never change: they are the namespace
 * for credentials, sessions and course caches.
 */
data class DataSourceDescriptor(
    val id: String,
    val displayName: String,
    val subtitle: String = "",
    val isDefault: Boolean = false,
    val login: LoginUiSpec,
    val capabilities: DataSourceCapabilities,
)

/** Read-only view used by the login selector; contains no secret. */
data class DataSourceOption(
    val id: String,
    val displayName: String,
    val subtitle: String,
    val isDefault: Boolean,
)

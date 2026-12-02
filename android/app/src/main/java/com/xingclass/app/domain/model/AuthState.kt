package com.xingclass.app.domain.model

/**
 * Unified authentication state machine, shared by every data source.
 *
 * The UI never decides "go to login" from a network error. Only [UNAUTHENTICATED] means the user
 * has no usable session and no cached schedule to fall back to; [CACHED_ONLY] keeps the schedule
 * visible and is paired with a one-shot notice.
 */
enum class AuthState {
    CHECKING,

    /** No session at all and nothing cached: the login screen is the only useful destination. */
    UNAUTHENTICATED,

    AUTHENTICATED,

    /** The server explicitly rejected the session; recovery has not finished yet. */
    EXPIRED,

    RECOVERING,

    /** No usable session, but a previously successful schedule is available. */
    CACHED_ONLY,
}

/** One-shot auth events. A boolean would be replayed on every recomposition. */
sealed interface AuthEvent {
    /**
     * Session expired and automatic recovery could not restore it. Emitted at most once per
     * expiry episode; the UI shows a ~5 second alert and keeps the cached schedule.
     */
    data object LoginExpired : AuthEvent

    /** Recovery succeeded; the schedule can be refreshed again. */
    data class Recovered(val dataSourceId: String) : AuthEvent
}

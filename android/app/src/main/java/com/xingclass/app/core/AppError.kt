package com.xingclass.app.core

/**
 * User-visible failure categories. Raw exceptions (IOException, JSONException, HTTP 500 …)
 * never reach the UI; they are mapped to one of these values first.
 */
sealed interface AppError {
    /** No usable network connection. The cached schedule must be kept. */
    data object Network : AppError

    /** The account / password pair was rejected by Chaoxing. */
    data object InvalidCredentials : AppError

    /** Any other login failure (server error, captcha, account locked …). */
    data object LoginFailed : AppError

    /** Cookie/session is no longer accepted; the user must log in again. */
    data object SessionExpired : AppError

    /** Logged in, but the lesson payload could not be obtained or understood. */
    data object CourseFetch : AppError

    /** Unexpected HTTP status. */
    data object Server : AppError

    /** The requested local data (e.g. courses for export) does not exist yet. */
    data object NoData : AppError

    /** The Keystore-backed credential store could not be read/written. */
    data object CredentialStoreError : AppError

    /** Session expired and the single automatic re-login attempt failed. */
    data object AuthRecoveryFailed : AppError

    /** The short-lived school verification code was wrong or expired. */
    data object InvalidLoginCode : AppError

    /** The school asked the client to wait before requesting another code. */
    data class RateLimited(val retryAfterSeconds: Int) : AppError

    /** SSO authenticated, but the jw OAuth/session handshake failed. */
    data object LoginHandshakeFailed : AppError

    /** Building/posting/cancelling the course notification failed. */
    data object NotificationError : AppError

    /** Overlay / foreground service / battery-optimization integration failed. */
    data object KeepAliveError : AppError

    data object Unknown : AppError
}

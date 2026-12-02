package com.xingclass.app.domain.auth

/**
 * A sanitized, human-readable view of the recent authentication log. It is intentionally
 * available before login so a failed school login can be diagnosed without opening Settings.
 */
interface LoginDiagnostics {
    /** Recent auth/datasource log lines, or an empty string when nothing was recorded. */
    fun recentText(): String
}

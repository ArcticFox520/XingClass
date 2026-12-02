package com.xingclass.app.data.diagnostics

import com.xingclass.app.core.DiagnosticsLog
import com.xingclass.app.domain.auth.LoginDiagnostics
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Filters the persistent diagnostics log down to authentication-related events. No value in this
 * view is secret: callers log only stage/status/sanitized server messages (see LogSanitizer).
 */
class DiagnosticsLoginDiagnostics(
    private val log: DiagnosticsLog,
) : LoginDiagnostics {

    override fun recentText(): String {
        val entries = log.snapshot()
            .filter { entry -> PREFIXES.any { entry.message.startsWith(it) } }
            .takeLast(MAX_ENTRIES)
        if (entries.isEmpty()) return ""
        return entries.joinToString("\n") { entry ->
            val time = Instant.ofEpochMilli(entry.timestampMillis)
                .atZone(ZoneId.systemDefault())
                .format(TIME_FORMAT)
            "$time ${entry.level} ${entry.message}"
        }
    }

    private companion object {
        val PREFIXES = listOf(
            "AUTH_",
            "CQUET_",
            "LOGIN_",
            "SESSION_",
            "CREDENTIALS_",
            "DATASOURCE_",
            "LEGACY_",
        )
        const val MAX_ENTRIES = 150
        val TIME_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss.SSS")
    }
}

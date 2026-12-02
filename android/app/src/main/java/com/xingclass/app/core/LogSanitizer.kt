package com.xingclass.app.core

/**
 * Keeps diagnostics useful without leaking secrets.
 *
 * Server messages can contain a phone/account, a verification code or an opaque token. Any run of
 * 4+ digits and any long alphanumeric token is replaced before the message reaches the log.
 */
object LogSanitizer {
    private val tokenPattern = Regex("[A-Za-z0-9_\\-]{16,}")
    private val digitPattern = Regex("\\d{4,}")
    private val whitespace = Regex("\\s+")

    fun message(raw: String?, maxLength: Int = 160): String =
        raw.orEmpty()
            .replace(tokenPattern, "<token>")
            .replace(digitPattern, "<num>")
            .replace(whitespace, " ")
            .trim()
            .take(maxLength)
}

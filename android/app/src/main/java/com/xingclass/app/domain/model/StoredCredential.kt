package com.xingclass.app.domain.model

import kotlinx.serialization.Serializable

/**
 * A locally persisted login credential. Values are encrypted by the Keystore-backed store; this
 * type must never be logged, exported or put into saved state.
 *
 * The shape is intentionally open: a source may add fields via [extra] without changing the
 * storage contract, and a password is only one possible secret.
 */
@Serializable
data class StoredCredential(
    val dataSourceId: String,
    val loginMethod: String,
    val username: String? = null,
    val password: String? = null,
    val extra: Map<String, String> = emptyMap(),
) {
    companion object {
        const val METHOD_PASSWORD = "password"
        const val METHOD_WEBVIEW = "webview"
        const val METHOD_SMS = "sms"
    }
}

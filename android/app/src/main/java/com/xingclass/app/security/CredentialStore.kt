package com.xingclass.app.security

import com.xingclass.app.domain.auth.CredentialRepository
import com.xingclass.app.domain.model.StoredCredential
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Keystore-backed credential persistence, namespaced per data source.
 *
 * SECURITY: the serialized value contains the password and is only ever written through
 * [SecureStorage] (Android Keystore + EncryptedSharedPreferences). It must never be logged,
 * exported, placed in SavedStateHandle or copied into a plaintext file.
 */
class CredentialStore(
    private val storage: SecureStorage,
    private val json: Json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    },
) : CredentialRepository {

    override fun read(dataSourceId: String): StoredCredential? {
        val raw = storage.getString(key(dataSourceId)) ?: return null
        return try {
            json.decodeFromString<StoredCredential>(raw)
        } catch (t: Throwable) {
            // Unreadable payload is useless and may be corrupt; drop it instead of keeping it.
            storage.remove(key(dataSourceId))
            null
        }
    }

    override fun save(credential: StoredCredential) {
        storage.putString(key(credential.dataSourceId), json.encodeToString(credential))
    }

    override fun clear(dataSourceId: String) {
        storage.remove(key(dataSourceId))
    }

    /** Legacy account hint written by XingClass <= 1.2 (no password). */
    fun legacyAccount(): String? =
        storage.getString(LEGACY_ACCOUNT_KEY)?.takeIf { it.isNotBlank() }

    fun clearLegacyAccount() {
        storage.remove(LEGACY_ACCOUNT_KEY)
    }

    private fun key(dataSourceId: String): String = "credential.$dataSourceId.v1"

    private companion object {
        const val LEGACY_ACCOUNT_KEY = "chaoxing.account"
    }
}

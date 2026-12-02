package com.xingclass.app.domain.auth

import com.xingclass.app.domain.model.StoredCredential

/**
 * Encrypted credential persistence, keyed by the data source namespace.
 *
 * Implementations must use Keystore-backed storage and must never log or export values.
 */
interface CredentialRepository {
    fun read(dataSourceId: String): StoredCredential?
    fun save(credential: StoredCredential)
    fun clear(dataSourceId: String)
}

/** Answers "is there a previously successful schedule for this source?" without exposing storage. */
fun interface CacheAvailability {
    suspend fun hasCache(dataSourceId: String): Boolean
}

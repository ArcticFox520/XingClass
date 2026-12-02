package com.xingclass.app.data.local

import com.xingclass.app.core.LogEvents
import com.xingclass.app.core.Logger
import com.xingclass.app.data.remote.EncryptedCookieStore
import com.xingclass.app.domain.model.StoredCredential
import com.xingclass.app.security.CredentialStore
import com.xingclass.app.security.SecureStorage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/**
 * One-time, idempotent migration of XingClass <= 1.2 data into the per-source namespaces.
 *
 * Rules:
 * - old data is deleted only after the new copy has been read back successfully;
 * - a failure leaves the old data untouched;
 * - running it twice is harmless.
 */
class LegacyDataMigration(
    private val secureStorage: SecureStorage,
    private val credentialStore: CredentialStore,
    private val legacyCacheFile: File,
    private val chaoxingCache: CourseCacheStore,
    private val logger: Logger,
) {

    private val mutex = Mutex()

    suspend fun migrate() = mutex.withLock {
        withContext(Dispatchers.IO) {
            migrateCredentials()
            migrateSession()
            migrateCache()
        }
    }

    private fun migrateCredentials() {
        if (credentialStore.read(CHAOXING_ID) != null) return
        val legacyAccount = credentialStore.legacyAccount() ?: return
        val credential = StoredCredential(
            dataSourceId = CHAOXING_ID,
            loginMethod = StoredCredential.METHOD_PASSWORD,
            username = legacyAccount,
            // The old app never stored a password, so nothing is recoverable until the next login.
            password = null,
        )
        credentialStore.save(credential)
        if (credentialStore.read(CHAOXING_ID)?.username == legacyAccount) {
            credentialStore.clearLegacyAccount()
            logger.event(LogEvents.LEGACY_CREDENTIALS_MIGRATED)
        } else {
            logger.failure(LogEvents.LEGACY_MIGRATION_FAILED)
        }
    }

    private fun migrateSession() {
        val legacy = secureStorage.getString(EncryptedCookieStore.LEGACY_CHAOXING_KEY)
        if (legacy.isNullOrBlank()) return
        if (secureStorage.getString(EncryptedCookieStore.CHAOXING_KEY) != null) return
        secureStorage.putString(EncryptedCookieStore.CHAOXING_KEY, legacy)
        if (secureStorage.getString(EncryptedCookieStore.CHAOXING_KEY) != null) {
            secureStorage.remove(EncryptedCookieStore.LEGACY_CHAOXING_KEY)
            logger.event(LogEvents.LEGACY_SESSION_MIGRATED)
        } else {
            logger.failure(LogEvents.LEGACY_MIGRATION_FAILED)
        }
    }

    private suspend fun migrateCache() {
        if (!legacyCacheFile.isFile) return
        if (chaoxingCache.read() != null) return
        val legacyStore = FileCourseCacheStore(
            file = legacyCacheFile,
            sourceId = CHAOXING_ID,
            deleteInvalidData = false,
        )
        val snapshot = legacyStore.read() ?: return
        chaoxingCache.write(snapshot)
        if (snapshot.week == snapshot.realCurrentWeek) {
            chaoxingCache.writeCurrentWeek(snapshot)
        }
        if (chaoxingCache.read() != null) {
            if (legacyCacheFile.delete()) {
                logger.event(LogEvents.LEGACY_CACHE_MIGRATED)
            }
        } else {
            logger.failure(LogEvents.LEGACY_MIGRATION_FAILED)
        }
    }

    private companion object {
        const val CHAOXING_ID = "chaoxing"
    }
}

package com.xingclass.app.data.local

import com.xingclass.app.core.NoopLogger
import com.xingclass.app.data.remote.EncryptedCookieStore
import com.xingclass.app.domain.model.CourseCacheSnapshot
import com.xingclass.app.security.CredentialStore
import com.xingclass.app.security.InMemorySecureStorage
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class LegacyDataMigrationTest {

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val storage = InMemorySecureStorage()
    private val credentialStore = CredentialStore(storage)

    private fun legacyCacheFile(): File {
        val file = File(temporaryFolder.root, "course-cache.json")
        file.writeText(
            """
            {
              "version": 3,
              "savedAtMillis": 99,
              "courses": [
                {"id":"old","day":0,"start":1,"span":2,"title":"旧课程"}
              ],
              "week": 5,
              "realCurrentWeek": 6,
              "maxWeek": 20,
              "lessonTimes": ["08:00-08:45"]
            }
            """.trimIndent(),
        )
        return file
    }

    private fun newStore(): FileCourseCacheStore = FileCourseCacheStore(
        file = File(temporaryFolder.root, "cache/chaoxing/course-cache.json"),
        sourceId = "chaoxing",
        ioDispatcher = UnconfinedTestDispatcher(),
    )

    private fun migration(
        legacy: File,
        cache: CourseCacheStore = newStore(),
    ) = LegacyDataMigration(
        secureStorage = storage,
        credentialStore = credentialStore,
        legacyCacheFile = legacy,
        chaoxingCache = cache,
        logger = NoopLogger(),
    )

    @Test
    fun `migrates credentials session and cache then removes the old copies`() = runTest {
        storage.putString("chaoxing.account", "13800000000")
        storage.putString(EncryptedCookieStore.LEGACY_CHAOXING_KEY, "[]")
        val legacy = legacyCacheFile()
        val cache = newStore()

        migration(legacy, cache).migrate()

        val credential = credentialStore.read("chaoxing")
        assertNotNull(credential)
        assertEquals("13800000000", credential?.username)
        assertNull("the old app never stored a password", credential?.password)
        assertNull("legacy account key removed after verification", storage.getString("chaoxing.account"))

        assertNotNull(storage.getString(EncryptedCookieStore.CHAOXING_KEY))
        assertNull(storage.getString(EncryptedCookieStore.LEGACY_CHAOXING_KEY))

        assertFalse(legacy.exists())
        assertEquals("旧课程", cache.read()?.courses?.single()?.title)
    }

    @Test
    fun `migration is idempotent`() = runTest {
        storage.putString("chaoxing.account", "13800000000")
        val legacy = legacyCacheFile()
        val cache = newStore()
        val migrator = migration(legacy, cache)

        migrator.migrate()
        storage.putString("chaoxing.account", "13800000000")
        migrator.migrate()

        assertEquals("13800000000", credentialStore.read("chaoxing")?.username)
        assertEquals("旧课程", cache.read()?.courses?.single()?.title)
    }

    @Test
    fun `a corrupt legacy cache is left untouched`() = runTest {
        val legacy = File(temporaryFolder.root, "course-cache.json")
        legacy.writeText("not-json")
        val cache = newStore()

        migration(legacy, cache).migrate()

        assertTrue("do not delete data that was not migrated", legacy.exists())
        assertNull(cache.read())
    }

    @Test
    fun `a failed new cache write keeps the legacy file`() = runTest {
        val legacy = legacyCacheFile()
        val failingCache = object : CourseCacheStore {
            override suspend fun read(): CourseCacheSnapshot? = null
            override suspend fun write(snapshot: CourseCacheSnapshot) = Unit
            override suspend fun clear() = Unit
        }

        migration(legacy, failingCache).migrate()

        assertTrue(legacy.exists())
    }
}

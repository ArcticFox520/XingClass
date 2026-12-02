package com.xingclass.app.security

import com.xingclass.app.domain.model.StoredCredential
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CredentialStoreTest {

    private val storage = InMemorySecureStorage()
    private val store = CredentialStore(storage)

    @Test
    fun `credentials are stored per data source`() {
        store.save(
            StoredCredential(
                dataSourceId = "chaoxing",
                loginMethod = StoredCredential.METHOD_PASSWORD,
                username = "cx-user",
                password = "cx-pass",
            ),
        )
        store.save(
            StoredCredential(
                dataSourceId = "cquet",
                loginMethod = StoredCredential.METHOD_WEBVIEW,
            ),
        )

        assertEquals("cx-user", store.read("chaoxing")?.username)
        assertEquals("cx-pass", store.read("chaoxing")?.password)
        assertEquals(StoredCredential.METHOD_WEBVIEW, store.read("cquet")?.loginMethod)
        assertNull(store.read("cquet")?.password)
        assertNull(store.read("missing"))
    }

    @Test
    fun `clearing one source leaves the other intact`() {
        store.save(StoredCredential("chaoxing", StoredCredential.METHOD_PASSWORD, "a", "b"))
        store.save(StoredCredential("cquet", StoredCredential.METHOD_WEBVIEW))

        store.clear("chaoxing")

        assertNull(store.read("chaoxing"))
        assertEquals(StoredCredential.METHOD_WEBVIEW, store.read("cquet")?.loginMethod)
    }

    @Test
    fun `corrupt credential payload is discarded`() {
        storage.putString("credential.chaoxing.v1", "not-json")

        assertNull(store.read("chaoxing"))
        assertNull(storage.getString("credential.chaoxing.v1"))
    }

    @Test
    fun `legacy account hint is readable and removable`() {
        storage.putString("chaoxing.account", "13800000000")

        assertEquals("13800000000", store.legacyAccount())
        store.clearLegacyAccount()
        assertNull(store.legacyAccount())
    }
}

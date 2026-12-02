package com.xingclass.app.data.remote

import com.xingclass.app.security.InMemorySecureStorage
import okhttp3.Cookie
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EncryptedCookieStoreTest {

    private val storage = InMemorySecureStorage()

    private fun cookie(name: String) = Cookie.Builder()
        .name(name)
        .value("v-$name")
        .domain("example.com")
        .path("/")
        .build()

    @Test
    fun `each data source key has an isolated session`() {
        val a = EncryptedCookieStore(storage, "session.a.cookies.v1")
        val b = EncryptedCookieStore(storage, "session.b.cookies.v1")

        a.save(listOf(cookie("a")))
        b.save(listOf(cookie("b")))

        assertEquals("a", a.load().single().name)
        assertEquals("b", b.load().single().name)

        a.clear()
        assertTrue(a.load().isEmpty())
        assertEquals("b", b.load().single().name)
    }

    @Test
    fun `session values are persisted through the secure storage abstraction`() {
        val store = EncryptedCookieStore(storage, "session.x.cookies.v1")
        store.save(listOf(cookie("x")))

        assertTrue(storage.getString("session.x.cookies.v1")!!.contains("v-x"))
    }
}

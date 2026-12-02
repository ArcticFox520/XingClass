package com.xingclass.app.data.remote

import com.xingclass.app.security.SecureStorage
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.Cookie

/** Persistence contract for the session cookie jar. Values are encrypted at rest. */
interface CookieStore {
    fun load(): List<Cookie>
    fun save(cookies: List<Cookie>)
    fun clear()
}

/**
 * Stores one data source's session cookies inside [SecureStorage].
 *
 * Cookies are bearer credentials: they are never logged, never written to the course cache and
 * never leave the device. Persisting them is what makes "reopen the app without logging in"
 * work across process deaths.
 */
class EncryptedCookieStore(
    private val storage: SecureStorage,
    /**
     * Namespaced storage key. Each data source must pass its own key so sessions never leak
     * between sources. The default keeps the legacy Chaoxing key for migration/tests.
     */
    private val storageKey: String = LEGACY_CHAOXING_KEY,
    private val json: Json = Json { ignoreUnknownKeys = true; encodeDefaults = true },
) : CookieStore {

    override fun load(): List<Cookie> {
        val raw = storage.getString(storageKey) ?: return emptyList()
        return try {
            json.decodeFromString<List<StoredCookie>>(raw).mapNotNull { it.toCookie() }
        } catch (t: Throwable) {
            // Unreadable payload is useless; drop it instead of keeping garbage around.
            storage.remove(storageKey)
            emptyList()
        }
    }

    override fun save(cookies: List<Cookie>) {
        if (cookies.isEmpty()) {
            storage.remove(storageKey)
            return
        }
        val payload = json.encodeToString(cookies.map { StoredCookie.from(it) })
        storage.putString(storageKey, payload)
    }

    override fun clear() {
        storage.remove(storageKey)
    }

    companion object {
        const val LEGACY_CHAOXING_KEY = "chaoxing.cookies.v1"
        const val CHAOXING_KEY = "session.chaoxing.cookies.v1"
        const val CQUET_KEY = "session.cquet.cookies.v1"
    }
}

@Serializable
private data class StoredCookie(
    val name: String,
    val value: String,
    val expiresAt: Long,
    val domain: String,
    val path: String,
    val secure: Boolean,
    val httpOnly: Boolean,
    val hostOnly: Boolean,
) {
    fun toCookie(): Cookie? = runCatching {
        Cookie.Builder()
            .name(name)
            .value(value)
            .apply {
                if (hostOnly) hostOnlyDomain(domain) else domain(domain)
                path(path)
                if (expiresAt != Long.MIN_VALUE) expiresAt(expiresAt)
                if (secure) secure()
                if (httpOnly) httpOnly()
            }
            .build()
    }.getOrNull()

    companion object {
        fun from(cookie: Cookie): StoredCookie = StoredCookie(
            name = cookie.name,
            value = cookie.value,
            expiresAt = cookie.expiresAt,
            domain = cookie.domain,
            path = cookie.path,
            secure = cookie.secure,
            httpOnly = cookie.httpOnly,
            hostOnly = cookie.hostOnly,
        )
    }
}

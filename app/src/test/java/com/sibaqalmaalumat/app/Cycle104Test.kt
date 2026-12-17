package com.sibaqalmaalumat.app

import android.content.Context
import android.util.Base64
import androidx.test.core.app.ApplicationProvider
import com.sibaqalmaalumat.app.data.local.SettingsStore
import com.sibaqalmaalumat.app.data.local.TokenCipher
import com.sibaqalmaalumat.app.data.remote.HttpResponse
import com.sibaqalmaalumat.app.data.remote.HttpTransport
import com.sibaqalmaalumat.app.data.remote.SupabaseAuth
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * v1.0.4 security fixes (Konan review):
 * 1. auth-callback deep link bound to an app-initiated OAuth flow
 *    (one-time nonce + freshness) and validated via GET /auth/v1/user.
 * 2. Session tokens encrypted at rest in a separate store; legacy
 *    plaintext migrated and deleted.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class Cycle104Test {

    /** Test cipher: same prefix contract, reversible without Keystore. */
    private class FakeCipher : TokenCipher {
        override fun encrypt(plaintext: String): String =
            TokenCipher.PREFIX + Base64.encodeToString(
                plaintext.reversed().toByteArray(Charsets.UTF_8), Base64.NO_WRAP,
            )

        override fun decrypt(stored: String): String? =
            if (!isEncrypted(stored)) null else String(
                Base64.decode(stored.removePrefix(TokenCipher.PREFIX), Base64.NO_WRAP),
                Charsets.UTF_8,
            ).reversed()
    }

    private class FakeTransport(var userStatus: Int = 200, var userId: String = "user-9") :
        HttpTransport {
        val requests = mutableListOf<String>()
        override fun request(
            method: String, url: String, headers: Map<String, String>, body: String?,
        ): HttpResponse {
            requests.add("$method $url")
            return if (url.contains("/auth/v1/user")) {
                if (userStatus == 200) {
                    HttpResponse(200, """{"id":"$userId","is_anonymous":false}""")
                } else {
                    HttpResponse(userStatus, """{"msg":"invalid JWT"}""")
                }
            } else {
                HttpResponse(404, "{}")
            }
        }
    }

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private val cipher = FakeCipher()

    // Isolated DataStore files per test method (see IsolatedSettingsStore):
    // the shared delegate files are deleted/poisoned across test classes.
    private val isolated = IsolatedSettingsStore(context)
    private fun settings() = isolated.create(cipher)

    @After fun tearDown() = isolated.close()

    @Before fun clear() = runBlocking {
        settings().clearSupabaseSession()
        settings().clearPendingOAuth()
    }

    private fun callback(state: String?, access: String = "access-xyz", refresh: String = "refresh-xyz"): String {
        val q = if (state == null) "" else "?state=$state"
        return "sibaqalmaalumat://auth-callback$q#access_token=$access&refresh_token=$refresh&expires_in=3600"
    }

    /** Extract the nonce the app put in the authorize URL's redirect_to. */
    private fun nonceFrom(url: String): String {
        val decoded = java.net.URLDecoder.decode(url, "UTF-8")
        return decoded.substringAfter("state=")
    }

    @Test fun `forged callback without pending flow is rejected`() = runBlocking {
        val transport = FakeTransport()
        val auth = SupabaseAuth(transport, settings())
        assertFalse(auth.handleAuthCallback(callback("deadbeef")))
        assertNull(settings().getSupabaseAccessToken())
        assertTrue(transport.requests.isEmpty()) // rejected before any call
    }

    @Test fun `forged callback with wrong or missing state does not consume the flow`() = runBlocking {
        val auth = SupabaseAuth(FakeTransport(), settings())
        val nonce = nonceFrom(auth.beginOAuthFlow())
        // A forged link (wrong state, or none) must not cancel the
        // genuine Google sign-in already in progress.
        assertFalse(auth.handleAuthCallback(callback("wrong-state")))
        assertFalse(auth.handleAuthCallback(callback(null)))
        assertNull(settings().getSupabaseAccessToken())
        assertTrue(settings().getPendingOAuth() != null)
        // The genuine callback afterwards still succeeds, and only
        // then is the flow consumed (replay fails).
        assertTrue(auth.handleAuthCallback(callback(nonce)))
        assertEquals("access-xyz", settings().getSupabaseAccessToken())
        assertNull(settings().getPendingOAuth())
        assertFalse(auth.handleAuthCallback(callback(nonce)))
    }

    @Test fun `valid flow saves session with server user id`() = runBlocking {
        val transport = FakeTransport(userId = "user-9")
        val auth = SupabaseAuth(transport, settings())
        val nonce = nonceFrom(auth.beginOAuthFlow())
        assertTrue(auth.handleAuthCallback(callback(nonce)))
        assertEquals("access-xyz", settings().getSupabaseAccessToken())
        assertEquals("user-9", settings().getSupabaseUserId())
        assertTrue(transport.requests.any { it.contains("/auth/v1/user") })
        // One-time: replaying the same callback now fails.
        assertFalse(auth.handleAuthCallback(callback(nonce)))
    }

    @Test fun `callback rejected when getUser fails`() = runBlocking {
        val auth = SupabaseAuth(FakeTransport(userStatus = 401), settings())
        val nonce = nonceFrom(auth.beginOAuthFlow())
        assertFalse(auth.handleAuthCallback(callback(nonce)))
        assertNull(settings().getSupabaseAccessToken())
    }

    @Test fun `stale pending flow is rejected`() = runBlocking {
        var now = 1_000_000L
        val auth = SupabaseAuth(FakeTransport(), settings()) { now }
        val nonce = nonceFrom(auth.beginOAuthFlow())
        now += SupabaseAuth.PENDING_OAUTH_TTL_MS + 1
        assertFalse(auth.handleAuthCallback(callback(nonce)))
        assertNull(settings().getSupabaseAccessToken())
    }

    @Test fun `tokens pass through the cipher, never stored raw`() = runBlocking {
        val seen = mutableListOf<String>()
        val recording = object : TokenCipher {
            override fun encrypt(plaintext: String): String {
                seen.add(plaintext)
                return cipher.encrypt(plaintext)
            }
            override fun decrypt(stored: String): String? = cipher.decrypt(stored)
        }
        val store = isolated.create(recording)
        store.setSupabaseSession("access-plain-123", "refresh-plain-456", "user-1", 999L, true)
        assertEquals(listOf("access-plain-123", "refresh-plain-456"), seen)
        assertEquals("access-plain-123", store.getSupabaseAccessToken())
        assertEquals("refresh-plain-456", store.getSupabaseRefreshToken())
        // Nothing token-shaped remains in the plain settings store.
        assertNull(store.getString("supabase_access_token"))
        assertNull(store.getString("supabase_refresh_token"))
    }

    @Test fun `legacy plaintext session migrates encrypted and is deleted`() = runBlocking {
        // Simulate a pre-v1.0.4 install: plaintext keys in sibaq_prefs.
        settings().clearSupabaseSession()
        assertNull(settings().getSupabaseAccessToken())
        settings().setString("supabase_access_token", "legacy-access-789")
        settings().setString("supabase_refresh_token", "legacy-refresh-789")
        settings().setString("supabase_user_id", "legacy-user")
        assertEquals("legacy-access-789", settings().getSupabaseAccessToken())
        assertEquals("legacy-refresh-789", settings().getSupabaseRefreshToken())
        assertEquals("legacy-user", settings().getSupabaseUserId())
        // Plaintext keys are gone from the settings store after migration.
        assertNull(settings().getString("supabase_access_token"))
        assertNull(settings().getString("supabase_refresh_token"))
        assertNull(settings().getString("supabase_user_id"))
    }
}

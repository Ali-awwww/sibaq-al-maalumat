package com.sibaqalmaalumat.app

import androidx.test.core.app.ApplicationProvider
import com.sibaqalmaalumat.app.data.local.SettingsStore
import com.sibaqalmaalumat.app.data.local.TokenCipher
import android.util.Base64
import com.sibaqalmaalumat.app.data.remote.HttpResponse
import com.sibaqalmaalumat.app.data.remote.HttpTransport
import com.sibaqalmaalumat.app.data.remote.SupabaseAuth
import com.sibaqalmaalumat.app.data.remote.SupabaseClient
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant

/**
 * Slice 6 client tests (SPEC §4.9, §5.2): the Supabase client against a
 * fake HTTP transport — no network, no credentials. The fake answers with
 * the exact JSON shapes PostgREST returns, so a wrong path, body or parse
 * fails here instead of on Ali's phone. Live end-to-end verification is
 * still PENDING (no live Supabase access from this VM).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class Slice6ClientTest {

    private val roomJson = """
        {"id":"room-1","code":"ABC123","host_id":"host-1","status":"waiting",
         "mode":"random","max_players":2,"question_count":10,"question_seconds":15,
         "match_seconds":null,"question_lang":"ar","created_at":"2026-12-12T00:00:00Z",
         "claimed_by":null,"daily_challenge_date":null}
    """.trimIndent()

    private inner class FakeTransport(
        var claimSucceeds: Boolean = true,
        var anonymousEnabled: Boolean = true,
    ) : HttpTransport {
        val requests = mutableListOf<Triple<String, String, String?>>()
        override fun request(method: String, url: String, headers: Map<String, String>, body: String?): HttpResponse {
            requests.add(Triple(method, url, body))
            return when {
                url.contains("/auth/v1/signup") -> if (anonymousEnabled) {
                    HttpResponse(
                        200,
                        """{"access_token":"tok-1","refresh_token":"ref-1","user":{"id":"user-1"},"expires_in":3600}""",
                    )
                } else {
                    HttpResponse(422, """{"error_code":"anonymous_provider_disabled","msg":"Anonymous sign-ins are disabled"}""")
                }
                method == "POST" && url.endsWith("/rooms") ->
                    HttpResponse(201, "[$roomJson]")
                method == "GET" && url.contains("/rooms?mode=eq.random") ->
                    HttpResponse(200, "[$roomJson]")
                method == "GET" && url.contains("/rooms?code=eq.") ->
                    HttpResponse(200, "[$roomJson]")
                method == "PATCH" && url.contains("/rooms?id=eq.") && url.contains("status=eq.waiting") ->
                    HttpResponse(200, if (claimSucceeds) "[$roomJson]" else "[]")
                method == "POST" && url.endsWith("/rpc/apply_match_elo") ->
                    HttpResponse(200, "{}")
                method == "POST" && url.endsWith("/matches") ->
                    HttpResponse(
                        201,
                        """[{"id":"match-1","room_id":"room-1","player1_id":"host-1","player2_id":"user-1",
                            "player1_score":0,"player2_score":0,"player1_question_index":0,
                            "player2_question_index":0,"status":"playing","winner_id":null,
                            "match_type":"random","question_ids":[1,2,3],"expires_at":null,
                            "challenge_date":null,"created_at":"2026-12-12T00:00:00Z"}]""",
                    )
                method == "GET" && url.contains("/matches?") ->
                    HttpResponse(
                        200,
                        """[{"id":"match-1","room_id":"room-1","player1_id":"host-1","player2_id":"user-1",
                            "player1_score":50,"player2_score":30,"player1_question_index":5,
                            "player2_question_index":4,"status":"playing","winner_id":null,
                            "match_type":"random","question_ids":[1,2,3],"expires_at":null,
                            "challenge_date":null,"created_at":"2026-12-12T00:00:00Z"}]""",
                    )
                else -> HttpResponse(404, "{}")
            }
        }
    }

    /** Robolectric has no AndroidKeyStore; same prefix contract as prod. */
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

    // Isolated DataStore files per test method (see IsolatedSettingsStore).
    private val isolated =
        IsolatedSettingsStore(ApplicationProvider.getApplicationContext())

    private fun settings() = isolated.create(FakeCipher())

    @After fun tearDown() = isolated.close()

    private fun client(transport: FakeTransport): SupabaseClient {
        val settings = settings()
        val auth = SupabaseAuth(transport, settings)
        return SupabaseClient(transport, auth)
    }

    @Test fun `createRoom posts a six-char code and parses the row`() = runBlocking {
        val transport = FakeTransport()
        val room = client(transport).createRoom(mode = "random", hostId = "host-1")
        assertNotNull(room)
        assertEquals("ABC123", room!!.code)
        assertEquals("random", room.mode)
        val (method, url, body) = transport.requests.single { it.second.endsWith("/rooms") }
        assertEquals("POST", method)
        assertTrue(body!!.contains("\"mode\":\"random\""))
        assertTrue(body.contains("\"host_id\":\"host-1\""))
        // The generated code in the request body is six chars.
        assertTrue(Regex("\"code\":\"[A-Z0-9]{6}\"").containsMatchIn(body))
    }

    @Test fun `claimRoom wins only when the server returns a row`() = runBlocking {
        val winning = FakeTransport(claimSucceeds = true)
        assertTrue(client(winning).claimRoom("room-1", "user-1"))
        val losing = FakeTransport(claimSucceeds = false)
        assertFalse(client(losing).claimRoom("room-1", "user-1"))
        // The claim is guarded by status=eq.waiting so only one racer wins.
        assertTrue(losing.requests.single { it.first == "PATCH" }.second.contains("status=eq.waiting"))
    }

    @Test fun `findRandomRooms asks for waiting rooms oldest first`() = runBlocking {
        val transport = FakeTransport()
        val rooms = client(transport).findRandomRooms("user-1", Instant.parse("2026-12-12T00:01:30Z"))
        assertEquals(1, rooms?.size)
        assertEquals("room-1", rooms?.get(0)?.id)
        val url = transport.requests.single { it.first == "GET" }.second
        assertTrue(url.contains("mode=eq.random"))
        assertTrue(url.contains("status=eq.waiting"))
        assertTrue(url.contains("host_id=neq.user-1"))
        assertTrue(url.contains("order=created_at.asc"))
        assertTrue(url.contains("limit=3"))
    }

    @Test fun `getRoomByCode parses the room`() = runBlocking {
        val room = client(FakeTransport()).getRoomByCode("ABC123")
        assertNotNull(room)
        assertEquals("ABC123", room!!.code)
    }

    @Test fun `applyElo posts null winner for a draw`() = runBlocking {
        val transport = FakeTransport()
        assertTrue(client(transport).applyElo("match-1", null))
        val body = transport.requests.single { it.second.endsWith("/rpc/apply_match_elo") }.third!!
        assertTrue(body.contains("\"p_match_id\":\"match-1\""))
        assertTrue(body.contains("\"p_winner_id\":null"))
    }

    @Test fun `applyElo posts the winner id for a win`() = runBlocking {
        val transport = FakeTransport()
        assertTrue(client(transport).applyElo("match-1", "user-1"))
        val body = transport.requests.single { it.second.endsWith("/rpc/apply_match_elo") }.third!!
        assertTrue(body.contains("\"p_winner_id\":\"user-1\""))
    }

    @Test fun `createMatch and getMatch round-trip scores`() = runBlocking {
        val c = client(FakeTransport())
        val match = c.createMatch("room-1", "host-1", "user-1", "random", listOf(1, 2, 3))
        assertNotNull(match)
        assertEquals("match-1", match!!.id)
        val fetched = c.getMatch("match-1")
        assertNotNull(fetched)
        assertEquals(50, fetched!!.player1Score)
        assertEquals(30, fetched.player2Score)
        assertEquals(5, fetched.player1QuestionIndex)
    }

    @Test fun `anonymous sign-in returns a user id when enabled`() = runBlocking {
        val transport = FakeTransport(anonymousEnabled = true)
        val settings = settings()
        settings.clearSupabaseSession()
        val auth = SupabaseAuth(transport, settings)
        assertEquals("user-1", auth.ensureAnonymous())
        assertTrue(transport.requests.any { it.second.contains("/auth/v1/signup") })
    }

    @Test fun `anonymous sign-in returns null when the provider is disabled`() = runBlocking {
        val transport = FakeTransport(anonymousEnabled = false)
        val settings = settings()
        settings.clearSupabaseSession()
        val auth = SupabaseAuth(transport, settings)
        assertNull(auth.ensureAnonymous())
    }
}

package com.sibaqalmaalumat.app

import android.content.Context
import android.util.Base64
import androidx.test.core.app.ApplicationProvider
import com.sibaqalmaalumat.app.data.local.SibaqDatabase
import com.sibaqalmaalumat.app.data.local.TokenCipher
import com.sibaqalmaalumat.app.data.remote.HttpResponse
import com.sibaqalmaalumat.app.data.remote.HttpTransport
import com.sibaqalmaalumat.app.data.remote.SupabaseAuth
import com.sibaqalmaalumat.app.data.remote.SupabaseClient
import com.sibaqalmaalumat.app.data.repository.JoinRoomOutcome
import com.sibaqalmaalumat.app.data.repository.OnlineRepository
import com.sibaqalmaalumat.app.data.repository.ProfileRepository
import com.sibaqalmaalumat.app.data.repository.RandomMatchOutcome
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant

/**
 * Claim → createMatch failure (Conan defect, Mu'adh assignment
 * 2026-12-16): claimRoom flips the room to `playing`, then a failed
 * createMatch used to leave it `playing` with no match — the host
 * waited for a race that never starts and the room could never be
 * joined again. The fake below is a stateful mini-server (room status
 * + match row), so the assertions are about the server state left
 * behind, not just about which requests were sent: after a failed
 * creation the room must be closed (rollback), after a transient
 * failure the retry must join, and an insert that landed with a lost
 * response must be adopted, never duplicated.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ClaimCreateMatchRollbackTest {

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

    /**
     * One waiting room (room-1, host-1) plus the match row created for
     * it. [createFailures] POST /matches answers 500 that many times
     * before succeeding; [landFirstInsert] makes the first failed
     * insert land server-side anyway (response lost on the wire).
     */
    private class FakeServer(
        private val mode: String,
        var createFailures: Int,
        private val landFirstInsert: Boolean = false,
    ) : HttpTransport {
        var roomStatus = "waiting"
        var claimedBy: String? = null
        var matchExists = false
        var createAttempts = 0
        var closeAttempts = 0

        // Fixed in the recent past: stamping Instant.now() at response
        // time puts created_at after the `now` findRandomMatch captured
        // before fetching, so the room's age goes negative and
        // pickRoomsToTry (age in 0 until 90 s) drops it whenever the
        // millisecond boundary is crossed — the flake that randomly
        // skipped the claim/rollback path this test exists to guard.
        private val roomCreatedAt: Instant = Instant.now().minusSeconds(5)

        private fun roomJson(id: String = "room-1", status: String = roomStatus): String =
            """{"id":"$id","code":"ABC123","host_id":"host-1","status":"$status",
                "mode":"$mode","max_players":2,"question_count":10,"question_seconds":15,
                "match_seconds":null,"question_lang":"ar","created_at":"$roomCreatedAt",
                "claimed_by":${claimedBy?.let { "\"$it\"" } ?: "null"},"daily_challenge_date":null}"""

        private fun matchJson(): String =
            """{"id":"match-1","room_id":"room-1","player1_id":"host-1","player2_id":"user-1",
                "player1_score":0,"player2_score":0,"player1_question_index":0,
                "player2_question_index":0,"status":"playing","winner_id":null,
                "match_type":"$mode","question_ids":[],"expires_at":null,
                "challenge_date":null,"created_at":"${Instant.now()}"}"""

        override fun request(
            method: String, url: String, headers: Map<String, String>, body: String?,
        ): HttpResponse = when {
            // expireStaleLiveMatches sweep before random matchmaking.
            method == "PATCH" && url.contains("/matches?status=eq.playing") ->
                HttpResponse(200, "[]")
            method == "GET" && url.contains("/rooms?mode=eq.random") ->
                HttpResponse(200, "[${roomJson()}]")
            method == "GET" && url.contains("/rooms?code=eq.") ->
                HttpResponse(200, "[${roomJson()}]")
            // Atomic claim: waiting -> playing, claimed_by recorded.
            method == "PATCH" && url.contains("/rooms?id=eq.room-1") &&
                url.contains("status=eq.waiting") -> {
                if (roomStatus != "waiting") {
                    HttpResponse(200, "[]")
                } else {
                    roomStatus = "playing"
                    claimedBy = "user-1"
                    HttpResponse(200, "[${roomJson()}]")
                }
            }
            // Rollback close: only while playing and claimed by me.
            method == "PATCH" && url.contains("/rooms?id=eq.room-1") &&
                url.contains("status=eq.playing") && url.contains("claimed_by=eq.user-1") -> {
                closeAttempts++
                if (roomStatus == "playing" && claimedBy == "user-1") {
                    roomStatus = "finished"
                    HttpResponse(200, "[${roomJson()}]")
                } else {
                    HttpResponse(200, "[]")
                }
            }
            method == "POST" && url.endsWith("/matches") -> {
                createAttempts++
                when {
                    createFailures > 0 -> {
                        createFailures--
                        if (landFirstInsert && createAttempts == 1) matchExists = true
                        HttpResponse(500, "{}")
                    }
                    else -> {
                        matchExists = true
                        HttpResponse(201, "[${matchJson()}]")
                    }
                }
            }
            method == "GET" && url.contains("/matches?room_id=eq.") ->
                HttpResponse(200, if (matchExists) "[${matchJson()}]" else "[]")
            // Creating my own room after the claimed one rolled back.
            method == "POST" && url.endsWith("/rooms") ->
                HttpResponse(201, "[${roomJson(id = "room-2", status = "waiting")}]")
            else -> HttpResponse(404, "{}")
        }
    }

    private fun context(): Context = ApplicationProvider.getApplicationContext()

    private val isolated = IsolatedSettingsStore(context())

    @After fun tearDown() = isolated.close()

    private fun online(server: FakeServer): OnlineRepository {
        val settings = isolated.create(FakeCipher())
        runBlocking {
            settings.setSupabaseSession(
                "tok", "ref", "user-1", System.currentTimeMillis() + 3_600_000, true,
            )
        }
        val db = SibaqDatabase.inMemory(context())
        val auth = SupabaseAuth(server, settings)
        return OnlineRepository(auth, SupabaseClient(server, auth), db, settings, ProfileRepository(db))
    }

    @Test fun `friend room is closed, not left playing, when createMatch keeps failing`() = runBlocking {
        val server = FakeServer(mode = "friend", createFailures = Int.MAX_VALUE)
        val outcome = online(server).joinRoomByCode("ABC123")
        assertEquals(JoinRoomOutcome.Offline, outcome)
        // The defect: room `playing` with no match. It must be closed.
        assertFalse(server.roomStatus == "playing" && !server.matchExists)
        assertEquals("finished", server.roomStatus)
        assertFalse(server.matchExists)
        assertEquals(3, server.createAttempts)
        assertEquals(1, server.closeAttempts)
    }

    @Test fun `random room is closed, not burned playing, when createMatch keeps failing`() = runBlocking {
        val server = FakeServer(mode = "random", createFailures = Int.MAX_VALUE)
        val outcome = online(server).findRandomMatch()
        // Rolled back, then fell through to hosting my own room.
        assertTrue(outcome is RandomMatchOutcome.Waiting)
        assertEquals("room-2", (outcome as RandomMatchOutcome.Waiting).room.id)
        assertFalse(server.roomStatus == "playing" && !server.matchExists)
        assertEquals("finished", server.roomStatus)
        assertEquals(3, server.createAttempts)
        assertEquals(1, server.closeAttempts)
    }

    @Test fun `transient createMatch failure retries and joins without closing`() = runBlocking {
        val server = FakeServer(mode = "friend", createFailures = 1)
        val outcome = online(server).joinRoomByCode("ABC123")
        assertTrue(outcome is JoinRoomOutcome.Joined)
        assertEquals("playing", server.roomStatus)
        assertTrue(server.matchExists)
        assertEquals(2, server.createAttempts)
        assertEquals(0, server.closeAttempts)
    }

    @Test fun `insert that landed with a lost response is adopted, not duplicated`() = runBlocking {
        val server = FakeServer(mode = "friend", createFailures = 1, landFirstInsert = true)
        val outcome = online(server).joinRoomByCode("ABC123")
        assertTrue(outcome is JoinRoomOutcome.Joined)
        assertEquals("playing", server.roomStatus)
        assertTrue(server.matchExists)
        // One insert only: the retry saw the landed row and adopted it.
        assertEquals(1, server.createAttempts)
        assertEquals(0, server.closeAttempts)
    }
}

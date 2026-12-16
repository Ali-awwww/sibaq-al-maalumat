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
import com.sibaqalmaalumat.app.data.repository.OnlineRepository
import com.sibaqalmaalumat.app.data.repository.ProfileRepository
import com.sibaqalmaalumat.app.domain.model.LiveFinishData
import com.sibaqalmaalumat.app.domain.model.LiveSession
import com.sibaqalmaalumat.app.domain.model.RaceMode
import com.sibaqalmaalumat.app.domain.usecase.ResultQueue
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Live-race finish vs a failed result insert (Conan defect, Mu'adh
 * assignment 2026-12-16): `finish()` used to ignore insertResult's
 * failure and still finish the match, close the room, clear the
 * rejoin cache and apply Elo — sealing a race whose result row was
 * never stored and destroying the local state needed to retry. The
 * fake below is a stateful mini-server, so the assertions are about
 * the state left behind: on insert failure the match stays `playing`,
 * the room stays open, the cache survives and no Elo is applied; on
 * insert success the whole finish proceeds.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LiveFinishResultGuardTest {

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

    /** One playing match in one open room; [resultFails] makes POST /results answer 500. */
    private class FakeServer(var resultFails: Boolean) : HttpTransport {
        var resultSaved = false
        var matchStatus = "playing"
        var roomStatus = "playing"
        var eloApplied = false
        var profilePushed = false

        override fun request(
            method: String, url: String, headers: Map<String, String>, body: String?,
        ): HttpResponse = when {
            method == "POST" && url.endsWith("/results") ->
                if (resultFails) {
                    HttpResponse(500, "{}")
                } else {
                    resultSaved = true
                    HttpResponse(201, "[]")
                }
            method == "PATCH" && url.contains("/matches?id=eq.match-1") -> {
                matchStatus = "finished"
                HttpResponse(200, "[]")
            }
            method == "PATCH" && url.contains("/rooms?id=eq.room-1") -> {
                roomStatus = "finished"
                HttpResponse(200, "[]")
            }
            method == "POST" && url.endsWith("/rpc/apply_match_elo") -> {
                eloApplied = true
                HttpResponse(200, "{}")
            }
            method == "GET" && url.contains("/profiles?id=eq.") ->
                HttpResponse(200, "[]")
            method == "POST" && url.contains("/profiles") -> {
                profilePushed = true
                HttpResponse(201, "[]")
            }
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

    private val session = LiveSession(
        matchId = "match-1",
        roomId = "room-1",
        roomCode = "ABC123",
        mode = RaceMode.RANDOM_ONLINE,
        isPlayer1 = true,
        myUserId = "user-1",
        opponentUserId = "user-2",
        opponentName = "خصم",
        questionIds = (1..10).toList(),
        questionCount = 10,
        questionSeconds = 15,
        matchSeconds = null,
    )

    // A plausible win (EloGuard-clean), so a successful finish applies Elo.
    private val finishData = LiveFinishData(
        playerScore = 80,
        opponentScore = 50,
        correct = 8,
        total = 10,
        bestStreak = 5,
        durationSeconds = 90,
        answersJson = "[]",
    )

    @Test fun `failed result insert leaves match, room and cache untouched`() = runBlocking {
        val server = FakeServer(resultFails = true)
        val repo = online(server)
        repo.saveMatchCache(session, questionIndex = 10, playerScore = 80)

        repo.linkFor(session).finish(finishData)

        assertFalse(server.resultSaved)
        // The defect: match finished + room closed + cache cleared +
        // Elo applied despite the result never being stored.
        assertEquals("playing", server.matchStatus)
        assertEquals("playing", server.roomStatus)
        assertFalse(server.eloApplied)
        assertFalse(server.profilePushed)
        assertNotNull(repo.rejoinableMatch())
    }

    @Test fun `saved result lets the finish proceed and clears the cache`() = runBlocking {
        val server = FakeServer(resultFails = false)
        val repo = online(server)
        repo.saveMatchCache(session, questionIndex = 10, playerScore = 80)

        repo.linkFor(session).finish(finishData)

        assertTrue(server.resultSaved)
        assertEquals("finished", server.matchStatus)
        assertEquals("finished", server.roomStatus)
        assertTrue(server.eloApplied)
        assertTrue(server.profilePushed)
        assertNull(repo.rejoinableMatch())
    }

    @Test fun `queued result drains and completes the deferred finish`() = runBlocking {
        val server = FakeServer(resultFails = true)
        val repo = online(server)
        repo.saveMatchCache(session, questionIndex = 10, playerScore = 80)

        repo.linkFor(session).finish(finishData)
        assertFalse(server.resultSaved)
        assertEquals("playing", server.matchStatus)
        assertNotNull(repo.rejoinableMatch())

        // Network back: the persistent queue lands the result and only
        // then finishes the match, closes the room, clears the cache
        // and applies Elo — nothing was lost to the transient failure.
        server.resultFails = false
        repo.drainResultQueue()

        assertTrue(server.resultSaved)
        assertEquals("finished", server.matchStatus)
        assertEquals("finished", server.roomStatus)
        assertTrue(server.eloApplied)
        assertNull(repo.rejoinableMatch())

        // Draining again is a no-op (entry consumed, no duplicate insert).
        server.resultSaved = false
        repo.drainResultQueue()
        assertFalse(server.resultSaved)
    }

    @Test fun `result queue json round-trips nested answers`() {
        val entry = ResultQueue.Entry(
            matchId = "m1", roomId = "r1", playerId = "u1", winnerId = "",
            score = 80, correct = 8, wrong = 2, bestStreak = 5,
            durationSeconds = 90,
            answersJson = "[{\"q\":1,\"chosen\":2,\"correct\":true,\"seconds\":3}]",
            plausible = true, tries = 1, firstAttemptAtMs = 1234L,
        )
        assertEquals(listOf(entry), ResultQueue.fromJson(ResultQueue.toJson(listOf(entry))))
        assertEquals(emptyList<ResultQueue.Entry>(), ResultQueue.fromJson(""))
        assertTrue(ResultQueue.shouldRetry(entry, nowMs = 2000L))
        assertFalse(
            ResultQueue.shouldRetry(
                entry.copy(tries = ResultQueue.MAX_TRIES), nowMs = 2000L,
            ),
        )
    }
}

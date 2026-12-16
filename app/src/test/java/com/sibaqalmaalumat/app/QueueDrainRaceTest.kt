package com.sibaqalmaalumat.app

import android.content.Context
import android.util.Base64
import androidx.test.core.app.ApplicationProvider
import com.sibaqalmaalumat.app.data.local.SettingsStore
import com.sibaqalmaalumat.app.data.local.SibaqDatabase
import com.sibaqalmaalumat.app.data.local.TokenCipher
import com.sibaqalmaalumat.app.data.remote.HttpResponse
import com.sibaqalmaalumat.app.data.remote.HttpTransport
import com.sibaqalmaalumat.app.data.remote.SupabaseAuth
import com.sibaqalmaalumat.app.data.remote.SupabaseClient
import com.sibaqalmaalumat.app.data.repository.OnlineRepository
import com.sibaqalmaalumat.app.data.repository.ProfileRepository
import com.sibaqalmaalumat.app.domain.usecase.EloQueue
import com.sibaqalmaalumat.app.domain.usecase.ResultQueue
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Enqueue-during-drain race (Conan defect 2026-12-16): both drains
 * read a snapshot, went to the network, then overwrote the whole
 * queue with what remained — silently erasing any entry enqueued
 * mid-drain (a race finishing while the app-start drain runs). The
 * fake transport enqueues a second entry from inside the first
 * entry's network call, which is exactly that interleaving.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class QueueDrainRaceTest {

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

    /** Fails result inserts and Elo applies; [onCall] fires once per matching call. */
    private class FakeServer : HttpTransport {
        var onResultInsert: (() -> Unit)? = null
        var onEloApply: (() -> Unit)? = null

        override fun request(
            method: String, url: String, headers: Map<String, String>, body: String?,
        ): HttpResponse = when {
            method == "POST" && url.endsWith("/results") -> {
                onResultInsert?.also { onResultInsert = null }?.invoke()
                HttpResponse(500, "{}")
            }
            method == "POST" && url.endsWith("/rpc/apply_match_elo") -> {
                onEloApply?.also { onEloApply = null }?.invoke()
                HttpResponse(500, "{}")
            }
            else -> HttpResponse(404, "{}")
        }
    }

    private fun context(): Context = ApplicationProvider.getApplicationContext()

    private val isolated = IsolatedSettingsStore(context())

    @After fun tearDown() = isolated.close()

    private fun online(server: FakeServer): Pair<OnlineRepository, SettingsStore> {
        val settings = isolated.create(FakeCipher())
        runBlocking {
            settings.setSupabaseSession(
                "tok", "ref", "user-1", System.currentTimeMillis() + 3_600_000, true,
            )
        }
        val db = SibaqDatabase.inMemory(context())
        val auth = SupabaseAuth(server, settings)
        val repo = OnlineRepository(auth, SupabaseClient(server, auth), db, settings, ProfileRepository(db))
        return repo to settings
    }

    private fun resultEntry(matchId: String) = ResultQueue.Entry(
        matchId = matchId, roomId = "room-$matchId", playerId = "user-1",
        winnerId = "user-1", score = 80, correct = 8, wrong = 2,
        bestStreak = 5, durationSeconds = 90, answersJson = "[]",
        plausible = true, tries = 0, firstAttemptAtMs = System.currentTimeMillis(),
    )

    @Test fun `result enqueued during drain survives the drain`() = runBlocking {
        val server = FakeServer()
        val (repo, settings) = online(server)
        repo.enqueueResult(resultEntry("match-1"))
        // A second race finishes (and queues its result) while the
        // drain is inside match-1's failing insert.
        server.onResultInsert = {
            runBlocking { repo.enqueueResult(resultEntry("match-2")) }
        }

        repo.drainResultQueue()

        val queue = ResultQueue.fromJson(settings.getResultRetryQueueJson())
        assertEquals(listOf("match-2", "match-1"), queue.map { it.matchId })
        // match-1 was retried and failed: its try count advanced.
        assertEquals(1, queue.first { it.matchId == "match-1" }.tries)
        assertEquals(0, queue.first { it.matchId == "match-2" }.tries)
    }

    @Test fun `elo enqueued during drain survives the drain`() = runBlocking {
        val server = FakeServer()
        val (repo, settings) = online(server)
        repo.enqueueElo("match-1", "user-1")
        server.onEloApply = {
            runBlocking { repo.enqueueElo("match-2", "user-2") }
        }

        repo.drainEloQueue()

        val queue = EloQueue.fromJson(settings.getEloRetryQueueJson())
        assertEquals(listOf("match-2", "match-1"), queue.map { it.matchId })
        assertEquals(1, queue.first { it.matchId == "match-1" }.tries)
        assertEquals(0, queue.first { it.matchId == "match-2" }.tries)
    }
}

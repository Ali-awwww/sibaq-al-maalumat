package com.sibaqalmaalumat.app

import android.content.Context
import android.os.Looper
import android.util.Base64
import androidx.test.core.app.ApplicationProvider
import com.sibaqalmaalumat.app.data.local.BankLoader
import com.sibaqalmaalumat.app.data.local.SibaqDatabase
import com.sibaqalmaalumat.app.data.local.TokenCipher
import com.sibaqalmaalumat.app.data.remote.HttpResponse
import com.sibaqalmaalumat.app.data.remote.HttpTransport
import com.sibaqalmaalumat.app.data.remote.SupabaseAuth
import com.sibaqalmaalumat.app.data.remote.SupabaseClient
import com.sibaqalmaalumat.app.data.repository.JoinRoomOutcome
import com.sibaqalmaalumat.app.data.repository.OnlineRepository
import com.sibaqalmaalumat.app.data.repository.ProfileRepository
import com.sibaqalmaalumat.app.data.repository.QuestionRepository
import com.sibaqalmaalumat.app.data.repository.RandomMatchOutcome
import com.sibaqalmaalumat.app.domain.model.LiveFinishData
import com.sibaqalmaalumat.app.domain.model.LiveRaceLink
import com.sibaqalmaalumat.app.domain.model.LiveSession
import com.sibaqalmaalumat.app.domain.model.RaceMode
import com.sibaqalmaalumat.app.domain.selection.QuestionSelection
import com.sibaqalmaalumat.app.ui.online.OnlineViewModel
import com.sibaqalmaalumat.app.ui.race.FEEDBACK_MS
import com.sibaqalmaalumat.app.ui.race.RaceViewModel
import com.sibaqalmaalumat.app.util.Haptics
import com.sibaqalmaalumat.app.util.Sounds
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Instant
import java.util.concurrent.atomic.AtomicInteger

/**
 * Verifies live question synchronization (`question_ids` persisted in POST /matches
 * and preferred by OnlineViewModel.startRace with room-code fallback),
 * optional auto-advance gating in RaceViewModel, and immediate opponent polling
 * when entering WAIT_FOR_OPPONENT.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class LiveQuestionSyncTest {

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

    private class SyncFakeServer(
        private val mode: String,
        private val roomCode: String = "SYNC42",
        private val questionCount: Int = 5,
        private val serverMatchQuestionIdsOverride: List<Int>? = null,
    ) : HttpTransport {
        var roomStatus = "waiting"
        var claimedBy: String? = null
        var lastPostMatchBody: String? = null
        private val roomCreatedAt: Instant = Instant.now().minusSeconds(5)

        private fun roomJson(id: String = "room-1", status: String = roomStatus): String =
            """{"id":"$id","code":"$roomCode","host_id":"host-1","status":"$status",
                "mode":"$mode","max_players":2,"question_count":$questionCount,"question_seconds":15,
                "match_seconds":null,"question_lang":"ar","created_at":"$roomCreatedAt",
                "claimed_by":${claimedBy?.let { "\"$it\"" } ?: "null"},"daily_challenge_date":null}"""

        private fun matchJson(ids: List<Int>): String =
            """{"id":"match-1","room_id":"room-1","player1_id":"host-1","player2_id":"user-1",
                "player1_score":0,"player2_score":0,"player1_question_index":0,
                "player2_question_index":0,"status":"playing","winner_id":null,
                "match_type":"$mode","question_ids":[${ids.joinToString(",")}],"expires_at":null,
                "challenge_date":null,"created_at":"${Instant.now()}"}"""

        override fun request(
            method: String, url: String, headers: Map<String, String>, body: String?,
        ): HttpResponse = when {
            method == "PATCH" && url.contains("/matches?status=eq.playing") ->
                HttpResponse(200, "[]")
            method == "GET" && url.contains("/rooms?mode=eq.random") ->
                HttpResponse(200, "[${roomJson()}]")
            method == "GET" && url.contains("/rooms?code=eq.") ->
                HttpResponse(200, "[${roomJson()}]")
            method == "PATCH" && url.contains("/rooms?id=eq.room-1") &&
                url.contains("status=eq.waiting") -> {
                roomStatus = "playing"
                claimedBy = "user-1"
                HttpResponse(200, "[${roomJson()}]")
            }
            method == "POST" && url.endsWith("/matches") -> {
                lastPostMatchBody = body
                val postedIds = serverMatchQuestionIdsOverride ?: parseQuestionIdsJson(body)
                HttpResponse(201, "[${matchJson(postedIds)}]")
            }
            method == "GET" && url.contains("/profiles?id=eq.") ->
                HttpResponse(200, """[{"id":"host-1","display_name":"Host"}]""")
            else -> HttpResponse(404, "{}")
        }
    }

    private fun context(): Context = ApplicationProvider.getApplicationContext()

    private val isolated = IsolatedSettingsStore(context())

    @After fun tearDown() = isolated.close()

    private fun createOnlineRepo(
        server: SyncFakeServer,
        db: SibaqDatabase,
        questionIdsForRoom: suspend (com.sibaqalmaalumat.app.data.remote.Room) -> List<Int>,
    ): OnlineRepository {
        val settings = isolated.create(FakeCipher())
        runBlocking {
            settings.setSupabaseSession(
                "tok", "ref", "user-1", System.currentTimeMillis() + 3_600_000, true,
            )
        }
        val auth = SupabaseAuth(server, settings)
        return OnlineRepository(
            auth = auth,
            client = SupabaseClient(server, auth),
            db = db,
            settings = settings,
            profiles = ProfileRepository(db),
            questionIdsForRoom = questionIdsForRoom,
        )
    }

    private fun waitUntil(timeoutMs: Long = 5_000L, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!condition() && System.currentTimeMillis() < deadline) {
            Thread.sleep(25)
            Shadows.shadowOf(Looper.getMainLooper()).idle()
        }
    }

    private fun parseQuestionIds(body: String?): List<Int> = parseQuestionIdsJson(body)

    companion object {
        private fun parseQuestionIdsJson(body: String?): List<Int> {
            if (body.isNullOrBlank()) return emptyList()
            val arr = JSONObject(body).optJSONArray("question_ids") ?: return emptyList()
            return List(arr.length()) { arr.getInt(it) }
        }
    }

    @Test
    fun `joinRoomByCode persists questionIds returned by questionIdsForRoom`() = runBlocking {
        val server = SyncFakeServer(mode = "friend", roomCode = "FRD123", questionCount = 5)
        val db = SibaqDatabase.inMemory(context())
        val expectedIds = listOf(101, 202, 303, 404, 505)
        val repo = createOnlineRepo(server, db) { expectedIds }

        val outcome = repo.joinRoomByCode("FRD123")
        assertTrue(outcome is JoinRoomOutcome.Joined)
        assertEquals(expectedIds, parseQuestionIds(server.lastPostMatchBody))
    }

    @Test
    fun `findRandomMatch persists questionIds returned by questionIdsForRoom`() = runBlocking {
        val server = SyncFakeServer(mode = "random", roomCode = "RND999", questionCount = 5)
        val db = SibaqDatabase.inMemory(context())
        val expectedIds = listOf(11, 22, 33, 44, 55)
        val repo = createOnlineRepo(server, db) { expectedIds }

        val outcome = repo.findRandomMatch()
        assertTrue(outcome is RandomMatchOutcome.Joined)
        assertEquals(expectedIds, parseQuestionIds(server.lastPostMatchBody))
    }

    @Test
    fun `OnlineViewModel startRace prefers server questionIds in exact order`() {
        val db = SibaqDatabase.inMemory(context())
        val bank = runBlocking {
            BankLoader.seedIfEmpty(context(), db)
            QuestionRepository(db).regularBank()
        }
        val expectedIds = bank.take(5).reversed().map { it.id }
        val server = SyncFakeServer(
            mode = "friend",
            roomCode = "SRV111",
            questionCount = 5,
            serverMatchQuestionIdsOverride = expectedIds,
        )
        val repo = createOnlineRepo(server, db) { expectedIds }
        val raceVm = RaceViewModel(
            QuestionRepository(db),
            ProfileRepository(db),
            Sounds(context()).also { it.enabled = false },
            Haptics(context()).also { it.enabled = false },
            timersEnabled = false,
        )
        val onlineVm = OnlineViewModel(repo, QuestionRepository(db), raceVm)

        var ready = false
        onlineVm.joinFriendRoom("SRV111") { ready = true }
        waitUntil { ready && raceVm.state.value != null }

        assertTrue("Expected race to be ready", ready)
        assertEquals(expectedIds, raceVm.state.value!!.questions.map { it.id })
    }

    @Test
    fun `OnlineViewModel startRace falls back to roomCode seeded selection when server ids empty`() {
        val db = SibaqDatabase.inMemory(context())
        val bank = runBlocking {
            BankLoader.seedIfEmpty(context(), db)
            QuestionRepository(db).regularBank()
        }
        val roomCode = "FBK222"
        val expectedFallback = QuestionSelection.onlineQuestions(bank, 5, roomCode).map { it.id }
        val server = SyncFakeServer(
            mode = "friend",
            roomCode = roomCode,
            questionCount = 5,
            serverMatchQuestionIdsOverride = emptyList(),
        )
        val repo = createOnlineRepo(server, db) { emptyList() }
        val raceVm = RaceViewModel(
            QuestionRepository(db),
            ProfileRepository(db),
            Sounds(context()).also { it.enabled = false },
            Haptics(context()).also { it.enabled = false },
            timersEnabled = false,
        )
        val onlineVm = OnlineViewModel(repo, QuestionRepository(db), raceVm)

        var ready = false
        onlineVm.joinFriendRoom(roomCode) { ready = true }
        waitUntil { ready && raceVm.state.value != null }

        assertTrue("Expected race to be ready", ready)
        assertEquals(expectedFallback, raceVm.state.value!!.questions.map { it.id })
    }

    @Test
    fun `RaceViewModel stays on feedback when autoAdvance is disabled`() {
        val context = context()
        val db = SibaqDatabase.inMemory(context)
        runBlocking { BankLoader.seedIfEmpty(context, db) }
        var autoAdvanceChecks = 0
        val raceVm = RaceViewModel(
            QuestionRepository(db),
            ProfileRepository(db),
            Sounds(context).also { it.enabled = false },
            Haptics(context).also { it.enabled = false },
            timersEnabled = true,
            isAutoAdvanceEnabled = {
                autoAdvanceChecks++
                false
            },
        )
        raceVm.start(RaceMode.TRAINING)
        waitUntil { raceVm.state.value != null }

        val firstQ = raceVm.state.value!!.currentQuestion!!
        raceVm.answer(firstQ.correctIndex ?: 0)
        waitUntil { autoAdvanceChecks > 0 }
        Thread.sleep(FEEDBACK_MS + 250L)
        Shadows.shadowOf(Looper.getMainLooper()).idle()

        assertEquals(0, raceVm.state.value!!.questionIndex)
        assertEquals(1, raceVm.state.value!!.answers.size)
        raceVm.nextEarly()
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1, raceVm.state.value!!.questionIndex)
        raceVm.quit()
    }

    @Test
    fun `RaceViewModel polls opponent immediately when entering WAIT_FOR_OPPONENT`() {
        val context = context()
        val db = SibaqDatabase.inMemory(context)
        val questions = runBlocking {
            BankLoader.seedIfEmpty(context, db)
            QuestionRepository(db).regularBank().take(2)
        }
        val pollCalls = AtomicInteger(0)
        val fakeLink = object : LiveRaceLink {
            override suspend fun pushScore(score: Int, questionIndex: Int) = Unit
            override suspend fun pollOpponent(): Pair<Int, Int>? {
                pollCalls.incrementAndGet()
                return 10 to 0
            }
            override suspend fun finish(data: LiveFinishData) = Unit
        }
        val session = LiveSession(
            matchId = "match-poll",
            roomId = "room-poll",
            roomCode = "POLL01",
            mode = RaceMode.FRIEND_ROOM,
            isPlayer1 = true,
            myUserId = "user-1",
            opponentUserId = "user-2",
            opponentName = "أحمد",
            questionIds = questions.map { it.id },
            questionCount = 2,
            questionSeconds = 15,
            matchSeconds = null,
        )
        val raceVm = RaceViewModel(
            QuestionRepository(db),
            ProfileRepository(db),
            Sounds(context).also { it.enabled = false },
            Haptics(context).also { it.enabled = false },
            timersEnabled = true,
        )
        raceVm.startOnline(session, questions, fakeLink)
        Shadows.shadowOf(Looper.getMainLooper()).idle()

        // Answer Q0 -> advance to Q1 -> answer Q1 -> finish enters WAIT_FOR_OPPONENT
        raceVm.answer(questions[0].correctIndex ?: 0)
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        raceVm.nextEarly()
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        raceVm.answer(questions[1].correctIndex ?: 0)
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        raceVm.nextEarly()
        waitUntil(timeoutMs = 1_000L) { pollCalls.get() >= 1 }

        assertTrue("Expected waitingForOpponent to be active", raceVm.state.value?.waitingForOpponent == true)
        assertTrue("Expected immediate opponent poll on wait", pollCalls.get() >= 1)
        assertFalse(raceVm.state.value == null)
        raceVm.quit()
    }
}

package com.sibaqalmaalumat.app

import android.content.Context
import android.util.Base64
import androidx.test.core.app.ApplicationProvider
import com.sibaqalmaalumat.app.data.local.BankLoader
import com.sibaqalmaalumat.app.data.local.LegacyMigration
import com.sibaqalmaalumat.app.data.local.QuestionEntity
import com.sibaqalmaalumat.app.data.local.SettingsStore
import com.sibaqalmaalumat.app.data.local.SibaqDatabase
import com.sibaqalmaalumat.app.data.local.TokenCipher
import com.sibaqalmaalumat.app.data.remote.HttpResponse
import com.sibaqalmaalumat.app.data.remote.HttpTransport
import com.sibaqalmaalumat.app.data.remote.RoomLookup
import com.sibaqalmaalumat.app.data.remote.SupabaseAuth
import com.sibaqalmaalumat.app.data.remote.SupabaseClient
import com.sibaqalmaalumat.app.data.remote.UpdateChecker
import com.sibaqalmaalumat.app.data.repository.DailyRepository
import com.sibaqalmaalumat.app.data.repository.OnlineRepository
import com.sibaqalmaalumat.app.data.repository.RemoteDailyStore
import com.sibaqalmaalumat.app.data.repository.ProfileRepository
import com.sibaqalmaalumat.app.data.repository.TeacherRepository
import com.sibaqalmaalumat.app.domain.model.Difficulty
import com.sibaqalmaalumat.app.domain.model.Profile
import com.sibaqalmaalumat.app.domain.model.Question
import com.sibaqalmaalumat.app.domain.model.QuestionType
import com.sibaqalmaalumat.app.domain.usecase.TeacherReportRules
import com.sibaqalmaalumat.app.domain.usecase.UpdateCheck
import org.json.JSONArray
import org.json.JSONObject
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.time.Instant

/**
 * Round-1 package B (data/network): regression tests for the audit fixes.
 * Fake transport only — the live Supabase findings (anonymous provider
 * disabled, teacher_sessions table missing, 1,110 active questions) are
 * documented in the code at the points they affect.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CycleBDataTest {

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

    private class RoutingTransport(
        val handler: (method: String, url: String, body: String?) -> HttpResponse,
    ) : HttpTransport {
        val requests = mutableListOf<Triple<String, String, String?>>()
        @Volatile var lastThread: String? = null
        override fun request(
            method: String, url: String, headers: Map<String, String>, body: String?,
        ): HttpResponse {
            lastThread = Thread.currentThread().name
            requests += Triple(method, url, body)
            return handler(method, url, body)
        }
    }

    private fun context(): Context = ApplicationProvider.getApplicationContext()

    // Isolated DataStore files per test method (see IsolatedSettingsStore).
    private val isolated = IsolatedSettingsStore(context())
    private fun settings() = isolated.create(FakeCipher())

    @After fun tearDown() = isolated.close()
    private fun db() = SibaqDatabase.inMemory(context())

    private val roomJson = """{"id":"room-1","code":"ABC123","host_id":"host-1","status":"waiting",
        "mode":"friend","max_players":2,"question_count":10,"question_seconds":15,
        "match_seconds":null,"question_lang":"ar","created_at":"2026-12-12T00:00:00Z",
        "claimed_by":null,"daily_challenge_date":null}"""

    @Test fun `network work runs off the caller thread`() = runBlocking {
        val transport = RoutingTransport { _, _, _ -> HttpResponse(200, "[]") }
        val client = SupabaseClient(transport, SupabaseAuth(transport, settings()))
        client.listLiveRooms(Instant.now())
        assertNotNull(transport.lastThread)
        assertNotEquals(Thread.currentThread().name, transport.lastThread)
    }

    @Test fun `room lookup distinguishes not-found from failure`() = runBlocking {
        fun clientWith(response: HttpResponse): SupabaseClient {
            val t = RoutingTransport { _, _, _ -> response }
            return SupabaseClient(t, SupabaseAuth(t, settings()))
        }
        assertEquals(
            RoomLookup.NotFound,
            clientWith(HttpResponse(200, "[]")).getRoomByCodeResult("ABC123"),
        )
        assertEquals(
            RoomLookup.Failed,
            clientWith(HttpResponse(0, "offline")).getRoomByCodeResult("ABC123"),
        )
        assertEquals(
            RoomLookup.Failed,
            clientWith(HttpResponse(500, "{}")).getRoomByCodeResult("ABC123"),
        )
        // Malformed row (missing required columns) must not crash.
        assertEquals(
            RoomLookup.Failed,
            clientWith(HttpResponse(200, """[{"id":"x"}]""")).getRoomByCodeResult("ABC123"),
        )
        val found = clientWith(HttpResponse(200, "[$roomJson]")).getRoomByCodeResult("ABC123")
        assertTrue(found is RoomLookup.Found)
    }

    @Test fun `random rooms failure is null not empty`() = runBlocking {
        val failing = RoutingTransport { _, _, _ -> HttpResponse(0, "offline") }
        assertNull(
            SupabaseClient(failing, SupabaseAuth(failing, settings()))
                .findRandomRooms("me", Instant.now()),
        )
        val empty = RoutingTransport { _, _, _ -> HttpResponse(200, "[]") }
        assertEquals(
            emptyList<Any>(),
            SupabaseClient(empty, SupabaseAuth(empty, settings()))
                .findRandomRooms("me", Instant.now()),
        )
    }

    @Test fun `malformed rows and invalid json fail as values`() = runBlocking {
        val t = RoutingTransport { method, url, _ ->
            when {
                url.contains("/rooms?status=in.") ->
                    HttpResponse(200, """[{"id":"broken"},$roomJson,42]""")
                else -> HttpResponse(201, "{}")
            }
        }
        val client = SupabaseClient(t, SupabaseAuth(t, settings()))
        assertEquals(1, client.listLiveRooms(Instant.now()).size)
        assertFalse(
            client.insertResult("m", "p", 1, 1, 0, 1, 5, "not json"),
        )
        assertFalse(client.updateTeacherSession("12345", 1, "{bad"))
    }

    @Test fun `room code collision retries with a fresh code`() = runBlocking {
        var posts = 0
        val t = RoutingTransport { method, url, _ ->
            if (method == "POST" && url.endsWith("/rooms")) {
                posts++
                if (posts == 1) HttpResponse(409, "{}") else HttpResponse(201, "[$roomJson]")
            } else {
                HttpResponse(404, "{}")
            }
        }
        val room = SupabaseClient(t, SupabaseAuth(t, settings()))
            .createRoom(mode = "friend", hostId = "host-1")
        assertNotNull(room)
        assertEquals(2, posts)
        val codes = t.requests.mapNotNull { it.third }
            .map { Regex(""""code":"([A-Z0-9]{6})"""").find(it)?.groupValues?.get(1) }
        assertEquals(2, codes.distinct().size)
    }

    @Test fun `transient refresh failure keeps identity, definitive replaces it`() = runBlocking {
        // Transient: refresh 500 -> no new anonymous user, session kept.
        val settings1 = settings()
        settings1.setSupabaseSession("old-a", "old-r", "user-old", 1L, true)
        val transient = RoutingTransport { _, url, _ ->
            when {
                url.contains("grant_type=refresh_token") -> HttpResponse(500, "{}")
                url.contains("/auth/v1/signup") -> HttpResponse(
                    200,
                    """{"access_token":"new-a","refresh_token":"new-r","user":{"id":"user-new"},"expires_in":3600}""",
                )
                else -> HttpResponse(404, "{}")
            }
        }
        val auth1 = SupabaseAuth(transient, settings1)
        assertNull(auth1.ensureAnonymous())
        assertTrue(transient.requests.none { it.second.contains("/auth/v1/signup") })
        assertEquals("user-old", settings1.getSupabaseUserId())

        // Definitive: refresh 400 -> dead session cleared, fresh signup.
        val settings2 = settings()
        settings2.setSupabaseSession("old-a", "old-r", "user-old", 1L, true)
        val definitive = RoutingTransport { _, url, _ ->
            when {
                url.contains("grant_type=refresh_token") -> HttpResponse(400, """{"msg":"invalid"}""")
                url.contains("/auth/v1/signup") -> HttpResponse(
                    200,
                    """{"access_token":"new-a","refresh_token":"new-r","user":{"id":"user-new"},"expires_in":3600}""",
                )
                else -> HttpResponse(404, "{}")
            }
        }
        val auth2 = SupabaseAuth(definitive, settings2)
        assertEquals("user-new", auth2.ensureAnonymous())
    }

    @Test fun `anonymous provider disabled is a distinct honest error`() = runBlocking {
        val t = RoutingTransport { _, _, _ ->
            HttpResponse(
                422,
                """{"code":422,"error_code":"anonymous_provider_disabled","msg":"Anonymous sign-ins are disabled"}""",
            )
        }
        val store = settings()
        store.clearSupabaseSession()
        val auth = SupabaseAuth(t, store)
        assertNull(auth.ensureAnonymous())
        assertEquals("anonymous_disabled", auth.lastError)
    }

    @Test fun `legacy migration reads string numbers and profile json`() {
        val flat = LegacyMigration.parseLegacy(
            mapOf(
                "ilmrace-xp" to "370", "ilmrace-games" to "12",
                "ilmrace-wins" to "20", "ilmrace-name" to " أبو معاذ ",
            ),
        )
        assertTrue(flat.migrated)
        assertEquals(370, flat.xp)
        assertEquals(12, flat.wins) // clamped to games
        assertEquals("أبو معاذ", flat.name)

        val blob = LegacyMigration.parseLegacy(
            mapOf(
                "sibaq-profile-v1" to """{"name":"علي","xp":900,"games":30,"wins":10,"bestStreak":7}""",
                "sibaq-campaign-v1" to """{"unlockedLevel":9}""",
            ),
        )
        assertTrue(blob.migrated)
        assertEquals(900, blob.xp)
        assertEquals(7, blob.bestStreak)
        assertEquals(9, blob.unlockedLevel)

        // Campaign-only legacy progress migrates too (Konan 2026-12-16):
        // no XP/games/name, but an unlocked level beyond the first.
        val campaignOnly = LegacyMigration.parseLegacy(
            mapOf("sibaq-campaign-v1" to """{"unlockedLevel":17}"""),
        )
        assertTrue(campaignOnly.migrated)
        assertEquals(17, campaignOnly.unlockedLevel)
        val flatCampaignOnly = LegacyMigration.parseLegacy(
            mapOf("ilmrace-unlocked-level" to "23"),
        )
        assertTrue(flatCampaignOnly.migrated)
        assertEquals(23, flatCampaignOnly.unlockedLevel)

        assertFalse(LegacyMigration.parseLegacy(emptyMap<String, Any>()).migrated)
        assertFalse(
            LegacyMigration.parseLegacy(mapOf("ilmrace-xp" to "-5")).migrated,
        )
    }

    @Test fun `bank sync restores bundled rows and removes foreign rows`() = runBlocking {
        val ctx = context()
        File(ctx.filesDir, "bank_fingerprint.txt").delete()
        val database = db()
        val (regular, hifz) = BankLoader.syncBank(ctx, database)
        assertTrue(regular > 1000)
        assertTrue(hifz > 0)
        // Unchanged assets: no rewrite.
        assertEquals(0 to 0, BankLoader.syncBank(ctx, database))

        // A foreign row + a damaged/missing bundled row. The bundled
        // bank is the sole source of truth (Mu'adh brief): foreign rows
        // are removed, never merged over the local bank.
        database.questionDao().insertAll(
            listOf(
                QuestionEntity(
                    id = 200_001, category = "القرآن", difficulty = "EASY", type = "MCQ",
                    questionText = "سؤال غريب", optionsJson = """["أ","ب"]""",
                    correctIndex = 0, correctOrderJson = null,
                    explanation = "", source = "مصدر",
                    enQuestion = null, enOptionsJson = null, enExplanation = null,
                    hifzType = null,
                ),
            ),
        )
        val bundled = database.questionDao().byId(1)!!
        database.questionDao().insertAll(listOf(bundled.copy(questionText = "تالف")))
        // Count still matches, so force the fingerprint path by removing
        // a bundled row: the next sync must restore assets and keep 200001.
        database.openHelper.writableDatabase.execSQL("DELETE FROM questions WHERE id = 2")
        File(ctx.filesDir, "bank_fingerprint.txt").delete() // simulate updated assets
        BankLoader.syncBank(ctx, database)
        assertEquals(bundled.questionText, database.questionDao().byId(1)!!.questionText)
        assertNotNull(database.questionDao().byId(2))
        assertNull(database.questionDao().byId(200_001))
    }

    @Test fun `update check compares against the built version`() {
        assertEquals(BuildConfig.VERSION_NAME, UpdateCheck.CURRENT_VERSION)
        assertFalse(UpdateCheck.isUpdateAvailable(BuildConfig.VERSION_NAME, UpdateCheck.CURRENT_VERSION))
    }

    @Test fun `update checker finds this app in the live api shape`() {
        // Live /api/latest shape: latest = newest app overall (not us),
        // apps = full list containing us. Old parser stopped at latest.
        val body = """{
            "ok": true,
            "latest": {"repo": "-AW", "tag": "v1.0.66",
              "apkUrl": "https://github.com/Ali-awwww/-AW/releases/download/v1.0.66/app-release.apk"},
            "apps": [
              {"repo": "-AW", "tag": "v1.0.66",
               "apkUrl": "https://github.com/Ali-awwww/-AW/releases/download/v1.0.66/app-release.apk"},
              {"repo": "sibaq-al-maalumat", "tag": "v9.9.9", "body": "جديد",
               "apkUrl": "https://github.com/Ali-awwww/sibaq-al-maalumat/releases/download/v9.9.9/app.apk"}
            ]
        }"""
        val t = RoutingTransport { _, _, _ -> HttpResponse(200, body) }
        val info = UpdateChecker(t).parseLatest(body)
        assertNotNull(info)
        assertEquals("9.9.9", info!!.version)
    }

    @Test fun `profile push max-merges with server totals`() = runBlocking {
        val database = db()
        val profiles = ProfileRepository(database)
        profiles.save(Profile(name = "علي", xp = 10, games = 1, wins = 0))
        val settings = settings()
        settings.setSupabaseSession(
            "tok", "ref", "user-1", System.currentTimeMillis() + 3_600_000, true,
        )
        var upsertBody: String? = null
        val t = RoutingTransport { method, url, body ->
            when {
                method == "GET" && url.contains("/profiles?id=eq.") -> HttpResponse(
                    200,
                    """[{"id":"user-1","username":"ali","display_name":"ali","total_score":5000,"games_won":40,"rating":1500}]""",
                )
                method == "POST" && url.contains("/profiles?on_conflict") -> {
                    upsertBody = body
                    HttpResponse(201, "[]")
                }
                else -> HttpResponse(404, "{}")
            }
        }
        val auth = SupabaseAuth(t, settings)
        val online = OnlineRepository(
            auth, SupabaseClient(t, auth), database, settings, profiles,
        )
        online.pushProfileTotals()
        assertNotNull(upsertBody)
        assertTrue(upsertBody!!.contains(""""total_score":5000"""))
        assertTrue(upsertBody!!.contains(""""games_won":40"""))
    }

    @Test fun `daily check never stalls offline play`() = runBlocking {
        // Remote that hangs (dead network): local key must decide quickly.
        val hanging = object : RemoteDailyStore {
            override suspend fun hasCompletedToday(date: String): Boolean? {
                kotlinx.coroutines.delay(60_000)
                return true
            }
            override suspend fun recordCompletion(
                date: String, score: Int, correct: Int, durationSeconds: Long,
            ): Boolean {
                kotlinx.coroutines.delay(60_000)
                return true
            }
        }
        val daily = DailyRepository(db(), hanging)
        val started = System.currentTimeMillis()
        assertTrue(daily.canPlayToday("2026-12-14"))
        assertTrue(daily.completeIfFirst("2026-12-14", score = 50, correct = 5))
        assertFalse(daily.canPlayToday("2026-12-14")) // local key saved
        assertTrue(System.currentTimeMillis() - started < 10_000)
    }

    @Test fun `guest progress is saved locally with no account`() = runBlocking {
        val database = db()
        val profiles = ProfileRepository(database)
        val guest = profiles.get()
        assertTrue(guest.isGuest)
        val updated = profiles.recordRace(
            profile = guest, won = true, correct = 8, answered = 10,
            xpEarned = 120, bestStreakInRace = 5,
            entry = com.sibaqalmaalumat.app.domain.model.RaceHistoryEntry(
                date = 1L, mode = "training", score = 800, correct = 8,
                total = 10, won = true, opponentName = "سراج",
            ),
        )
        assertEquals(120, updated.xp)
        // A fresh repository (next launch) reads the same local progress.
        val reread = ProfileRepository(database).get()
        assertEquals(120, reread.xp)
        assertEquals(1, reread.games)
        assertEquals(1, reread.wins)
        assertEquals(1, ProfileRepository(database).recentHistory().size)
    }

    @Test fun `teacher session retries on code collision`() = runBlocking {
        val settings = settings()
        settings.setSupabaseSession(
            "tok", "ref", "user-1", System.currentTimeMillis() + 3_600_000, true,
        )
        var posts = 0
        val t = RoutingTransport { method, url, _ ->
            if (method == "POST" && url.endsWith("/teacher_sessions")) {
                posts++
                if (posts == 1) HttpResponse(409, "{}") else HttpResponse(201, "{}")
            } else {
                HttpResponse(404, "{}")
            }
        }
        val auth = SupabaseAuth(t, settings)
        val teacher = TeacherRepository(SupabaseClient(t, auth), auth, db())
        val code = teacher.createSession()
        assertNotNull(code)
        assertEquals(5, code!!.length)
        assertEquals(2, posts)
        assertTrue(teacher.lastCreateRemoteOk)
        val codes = t.requests.mapNotNull { it.third }
            .map { Regex(""""code":"([0-9]{5})"""").find(it)?.groupValues?.get(1) }
        assertEquals(code, codes.last())
    }

    /**
     * Conan defect (2026-12-16): the teacher report kept only the last
     * question's answers, because sending a new question cleared the
     * session's answers. A two-question session must keep BOTH
     * questions' results in the report. The fake transport keeps the
     * server row and applies PATCH bodies field by field, exactly like
     * PostgREST: a field absent from the body stays untouched.
     */
    @Test fun `teacher report keeps answers from every question in the session`() = runBlocking {
        val settings = settings()
        settings.setSupabaseSession(
            "tok", "ref", "user-1", System.currentTimeMillis() + 3_600_000, true,
        )
        var serverCode: String? = null
        var serverCurrentQuestionId: Int? = null
        var serverAnswers = JSONArray()
        val t = RoutingTransport { method, url, body ->
            when {
                method == "POST" && url.endsWith("/teacher_sessions") -> {
                    serverCode = JSONObject(body!!).getString("code")
                    HttpResponse(201, "{}")
                }
                method == "GET" && url.contains("/teacher_sessions?code=eq.") -> {
                    val now = Instant.now()
                    val row = JSONObject()
                        .put("code", serverCode)
                        .put("host_id", "user-1")
                        .put("status", "active")
                        .put("current_question_id", serverCurrentQuestionId ?: JSONObject.NULL)
                        .put("answers", serverAnswers)
                        .put("created_at", now.toString())
                        .put("expires_at", now.plusSeconds(24 * 3600).toString())
                    HttpResponse(200, JSONArray().put(row).toString())
                }
                method == "PATCH" && url.contains("/teacher_sessions?code=eq.") -> {
                    val patch = JSONObject(body!!)
                    if (patch.has("answers")) serverAnswers = patch.getJSONArray("answers")
                    if (patch.has("current_question_id")) {
                        serverCurrentQuestionId = patch.getInt("current_question_id")
                    }
                    HttpResponse(200, "{}")
                }
                else -> HttpResponse(404, "{}")
            }
        }
        val auth = SupabaseAuth(t, settings)
        val teacher = TeacherRepository(SupabaseClient(t, auth), auth, db())
        fun question(id: Int) = Question(
            id = id, category = "عام", difficulty = Difficulty.EASY,
            type = QuestionType.MCQ, questionText = "سؤال $id",
            options = listOf("أ", "ب"), correctIndex = 0, correctOrder = null,
            explanation = "", source = "", enQuestion = null, enOptions = null,
            enExplanation = null, hifzType = null,
        )

        val code = teacher.createSession()!!
        assertTrue(teacher.sendQuestion(code, question(101)))
        assertTrue(teacher.submitAnswer(code, "سارة", 101, chosenIndex = 0, correct = true))
        assertTrue(teacher.submitAnswer(code, "عمر", 101, chosenIndex = 1, correct = false))

        // Sending the second question must not erase the first one's answers.
        assertTrue(teacher.sendQuestion(code, question(202)))
        val afterSecondSend = JSONArray(teacher.pollSession(code)!!.answersJson)
        assertEquals(2, afterSecondSend.length())

        assertTrue(teacher.submitAnswer(code, "سارة", 202, chosenIndex = 1, correct = false))
        assertTrue(teacher.submitAnswer(code, "عمر", 202, chosenIndex = 0, correct = true))

        val answers = JSONArray(teacher.pollSession(code)!!.answersJson)
        val report = TeacherReportRules.build(
            List(answers.length()) { i ->
                val o = answers.getJSONObject(i)
                TeacherReportRules.Answer(
                    o.getString("name"), o.getInt("question_id"), o.getBoolean("correct"),
                )
            },
        )
        // Both questions survive, each with both students and one correct.
        assertEquals(listOf(101, 202), report.questions.map { it.questionId })
        report.questions.forEach { q ->
            assertEquals(2, q.answered)
            assertEquals(1, q.correct)
        }
        // Each student is scored over the whole session, not the last question.
        assertEquals(listOf("سارة", "عمر"), report.students.map { it.name }.sorted())
        report.students.forEach { s ->
            assertEquals(2, s.answered)
            assertEquals(1, s.correct)
        }
    }
}

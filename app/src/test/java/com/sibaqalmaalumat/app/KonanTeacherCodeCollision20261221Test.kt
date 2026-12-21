package com.sibaqalmaalumat.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.sibaqalmaalumat.app.data.local.SibaqDatabase
import com.sibaqalmaalumat.app.data.local.TeacherSessionEntity
import com.sibaqalmaalumat.app.data.local.TokenCipher
import com.sibaqalmaalumat.app.data.remote.HttpResponse
import com.sibaqalmaalumat.app.data.remote.HttpTransport
import com.sibaqalmaalumat.app.data.remote.SupabaseAuth
import com.sibaqalmaalumat.app.data.remote.SupabaseClient
import com.sibaqalmaalumat.app.data.repository.TeacherRepository
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant

/**
 * Konan defect at efd4fb3 (v1.0.27): the local teacher-session row was
 * keyed by the 5-digit code alone, so a later session reusing an
 * earlier session's code on the same device REPLACEd its row and erased
 * its report and answers from the local history; joining a code the
 * device hosted also flipped the host row to student. The key is now
 * composite (code, createdAt), join keys the row by the session's own
 * createdAt, create never reuses a local code, and joining an own
 * active host code leaves the host row untouched.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class KonanTeacherCodeCollision20261221Test {

    private class FakeCipher : TokenCipher {
        override fun encrypt(plaintext: String): String = TokenCipher.PREFIX + plaintext
        override fun decrypt(stored: String): String? =
            stored.removePrefix(TokenCipher.PREFIX).takeIf { it != stored }
    }

    private fun context(): Context = ApplicationProvider.getApplicationContext()
    private val isolated = IsolatedSettingsStore(context())

    @After fun tearDown() = isolated.close()

    /** Fake server holding one teacher session whose created_at/answers
     *  the test swaps to simulate a later session reusing the code. */
    private class FakeServer {
        var createdAt: Instant = Instant.now().minusSeconds(3600)
        var answers: JSONArray = JSONArray()
        val transport = object : HttpTransport {
            override fun request(
                method: String, url: String, headers: Map<String, String>, body: String?,
            ): HttpResponse {
                if (method == "GET" && url.contains("/teacher_sessions?code=eq.")) {
                    val row = JSONObject()
                        .put("code", "12345")
                        .put("host_id", "host-1")
                        .put("status", "active")
                        .put("current_question_id", JSONObject.NULL)
                        .put("answers", answers)
                        .put("created_at", createdAt.toString())
                        .put("expires_at", createdAt.plusSeconds(24 * 3600).toString())
                    return HttpResponse(200, JSONArray().put(row).toString())
                }
                return HttpResponse(404, "{}")
            }
        }
    }

    private fun teacher(server: FakeServer, db: SibaqDatabase): TeacherRepository {
        val auth = SupabaseAuth(server.transport, isolated.create(FakeCipher()))
        return TeacherRepository(SupabaseClient(server.transport, auth), auth, db)
    }

    @Test fun `two sessions with the same code keep both reports`() = runBlocking {
        val db = SibaqDatabase.inMemory(context())
        val server = FakeServer()
        val teacher = teacher(server, db)

        // First session (an hour old) with one recorded answer.
        server.answers = JSONArray().put(
            JSONObject().put("name", "طالب").put("question_id", 1).put("correct", true),
        )
        assertTrue(teacher.joinSession("12345", "طالب"))
        val firstId = db.teacherSessionDao().all().single().studentId
        assertNotNull(firstId)

        // Rejoining the SAME session: same row, same student identity.
        assertTrue(teacher.joinSession("12345", "طالب"))
        assertEquals(1, db.teacherSessionDao().all().size)
        assertEquals(firstId, db.teacherSessionDao().all().single().studentId)

        // A later session reuses the same 5-digit code: a second row,
        // and the first session's report survives untouched.
        server.createdAt = Instant.now().minusSeconds(60)
        server.answers = JSONArray()
        assertTrue(teacher.joinSession("12345", "طالب"))

        val rows = db.teacherSessionDao().all()
        assertEquals(2, rows.size)
        val first = rows.single { it.answersJson.contains("\"question_id\":1") }
        assertEquals(firstId, first.studentId)
        val second = rows.single { it !== first }
        assertEquals("[]", second.answersJson)
        assertTrue(second.createdAt > first.createdAt)
        // byCode resolves to the newest (live) session.
        assertEquals(second.createdAt, db.teacherSessionDao().byCode("12345")!!.createdAt)
    }

    @Test fun `joining a code this device hosts keeps the host row`() = runBlocking {
        val db = SibaqDatabase.inMemory(context())
        val now = System.currentTimeMillis()
        db.teacherSessionDao().upsert(
            TeacherSessionEntity(
                code = "12345", role = "host", status = "active",
                answersJson = """[{"name":"طالب","question_id":2,"correct":false}]""",
                createdAt = now - 60_000, expiresAt = now + 24 * 3600_000L,
            ),
        )
        val server = FakeServer()
        val teacher = teacher(server, db)

        assertTrue(teacher.joinSession("12345", "المعلم"))

        val rows = db.teacherSessionDao().all()
        assertEquals(1, rows.size)
        assertEquals("host", rows.single().role)
        assertTrue(rows.single().answersJson.contains("\"question_id\":2"))
    }
}

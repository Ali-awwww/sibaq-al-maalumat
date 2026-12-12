package com.sibaqalmaalumat.app.data.repository

import com.sibaqalmaalumat.app.data.local.SibaqDatabase
import com.sibaqalmaalumat.app.data.local.TeacherSessionEntity
import com.sibaqalmaalumat.app.data.remote.SupabaseAuth
import com.sibaqalmaalumat.app.data.remote.SupabaseClient
import com.sibaqalmaalumat.app.data.remote.TeacherSession
import com.sibaqalmaalumat.app.domain.model.Question
import com.sibaqalmaalumat.app.domain.usecase.TeacherRules
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant

/**
 * Teacher sessions (SPEC §4.13, §3.6): a host creates a session (5-digit
 * code), picks questions from the bank and sends them one by one; students
 * join by code + name and answer the sent question. Transport is the
 * `teacher_sessions` Supabase table (2 s polling fallback — same as live
 * races); every session is ALSO recorded locally so it survives the app
 * closing. No auth required. A session ends after 24 hours.
 *
 * Offline (SPEC §3.6): the session runs on this device only (local record),
 * and the UI says so plainly.
 */
class TeacherRepository(
    private val client: SupabaseClient,
    private val auth: SupabaseAuth,
    private val db: SibaqDatabase,
) {

    /** Create a session; returns the code, or null when it could not be created. */
    suspend fun createSession(): String? {
        val code = TeacherRules.genCode()
        val now = System.currentTimeMillis()
        val expiresAt = Instant.ofEpochMilli(now + TeacherRules.WINDOW_MS).toString()
        val myId = auth.ensureAnonymous()
        val remoteOk = if (myId != null) client.createTeacherSession(code, myId, expiresAt) else false
        db.teacherSessionDao().upsert(
            TeacherSessionEntity(
                code = code, role = "host", status = "active",
                createdAt = now, expiresAt = now + TeacherRules.WINDOW_MS,
            ),
        )
        // Remote failure is not fatal: the session still runs locally
        // (same-device only) and the UI says so.
        return code
    }

    /** Send one question to the session (host). The local record always
     *  updates; the return value says whether the remote broadcast landed
     *  (false = local-only session, the UI shows the offline note). */
    suspend fun sendQuestion(code: String, question: Question): Boolean {
        val local = db.teacherSessionDao().byCode(code) ?: return false
        if (TeacherRules.isExpired(local.createdAt, System.currentTimeMillis())) return false
        val remoteOk = client.updateTeacherSession(code, question.id, "[]")
        db.teacherSessionDao().upsert(local.copy(currentQuestionId = question.id, answersJson = "[]"))
        return remoteOk
    }

    /** Poll the session (2 s). Returns null when the code does not exist. */
    suspend fun pollSession(code: String): TeacherSession? {
        val remote = client.getTeacherSession(code)
        if (remote != null) return remote
        // Offline fallback: the local record (same-device session).
        val local = db.teacherSessionDao().byCode(code) ?: return null
        return TeacherSession(
            code = local.code, hostId = "", status = local.status,
            currentQuestionId = local.currentQuestionId, answersJson = local.answersJson,
            createdAt = Instant.ofEpochMilli(local.createdAt).toString(),
            expiresAt = Instant.ofEpochMilli(local.expiresAt).toString(),
        )
    }

    /** A student joins by code + name; returns false when no such session exists. */
    suspend fun joinSession(code: String, studentName: String): Boolean {
        if (!TeacherRules.isValidCode(code)) return false
        val session = pollSession(code) ?: return false
        if (session.status != "active") return false
        if (TeacherRules.isExpired(Instant.parse(session.createdAt).toEpochMilli(), System.currentTimeMillis())) return false
        val now = System.currentTimeMillis()
        db.teacherSessionDao().upsert(
            TeacherSessionEntity(
                code = code, role = "student", status = "active",
                currentQuestionId = session.currentQuestionId,
                answersJson = session.answersJson,
                createdAt = now, expiresAt = now + TeacherRules.WINDOW_MS,
            ),
        )
        return true
    }

    /** A student submits an answer; appended to the session's answers JSON. */
    suspend fun submitAnswer(code: String, studentName: String, questionId: Int, chosenIndex: Int, correct: Boolean): Boolean {
        val session = pollSession(code) ?: return false
        val answers = runCatching { JSONArray(session.answersJson) }.getOrDefault(JSONArray())
        answers.put(
            JSONObject()
                .put("name", studentName)
                .put("question_id", questionId)
                .put("chosen", chosenIndex)
                .put("correct", correct),
        )
        val local = db.teacherSessionDao().byCode(code)
        if (local != null) db.teacherSessionDao().upsert(local.copy(answersJson = answers.toString()))
        return client.updateTeacherSession(code, questionId, answers.toString())
    }

    /** End the session (host). */
    suspend fun finishSession(code: String): Boolean {
        val local = db.teacherSessionDao().byCode(code)
        if (local != null) db.teacherSessionDao().upsert(local.copy(status = "finished"))
        return client.finishTeacherSession(code)
    }

    /** Sessions recorded on this device, newest first. */
    suspend fun mySessions(): List<TeacherSessionEntity> = db.teacherSessionDao().all()
}

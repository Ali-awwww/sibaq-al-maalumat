package com.sibaqalmaalumat.app.data.repository

import com.sibaqalmaalumat.app.data.local.SibaqDatabase
import com.sibaqalmaalumat.app.data.local.TeacherSessionEntity
import com.sibaqalmaalumat.app.data.remote.SupabaseAuth
import com.sibaqalmaalumat.app.data.remote.SupabaseClient
import com.sibaqalmaalumat.app.data.remote.TeacherSession
import com.sibaqalmaalumat.app.data.remote.parseServerInstant
import com.sibaqalmaalumat.app.domain.model.Question
import com.sibaqalmaalumat.app.domain.usecase.TeacherRules
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.util.UUID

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

    /**
     * Whether the last [createSession] actually reached the server.
     * False = local-only session (students on other devices cannot join
     * yet); the UI must say so instead of «الجلسة جاهزة» unconditionally.
     */
    @Volatile
    var lastCreateRemoteOk: Boolean = false
        private set

    /** Create a session; returns the code, or null when it could not be created. */
    suspend fun createSession(): String? {
        val now = System.currentTimeMillis()
        val expiresAt = Instant.ofEpochMilli(now + TeacherRules.WINDOW_MS).toString()
        val myId = auth.ensureAnonymous()
        // Never reuse a code already in the local history: the new
        // session would shadow the earlier one's report on this device.
        val localCodes = db.teacherSessionDao().all().map { it.code }.toSet()
        fun freshCode(): String {
            var candidate = SupabaseClient.genTeacherCode()
            while (candidate in localCodes) candidate = SupabaseClient.genTeacherCode()
            return candidate
        }
        var code = freshCode()
        var remoteOk = false
        if (myId != null) {
            // A 5-digit code collides far more often than a room code;
            // retry with a fresh code on collision instead of silently
            // shadowing another teacher's live session.
            for (attempt in 1..4) {
                when (client.createTeacherSessionResult(code, myId, expiresAt)) {
                    SupabaseClient.TeacherCreateResult.CREATED -> {
                        remoteOk = true
                        break
                    }
                    SupabaseClient.TeacherCreateResult.CODE_TAKEN ->
                        code = freshCode()
                    SupabaseClient.TeacherCreateResult.FAILED -> break
                }
            }
        }
        lastCreateRemoteOk = remoteOk
        db.teacherSessionDao().upsert(
            TeacherSessionEntity(
                code = code, role = "host", status = "active",
                createdAt = now, expiresAt = now + TeacherRules.WINDOW_MS,
            ),
        )
        // Remote failure is not fatal: the session still runs locally
        // (same-device only) and [lastCreateRemoteOk] tells the UI so.
        return code
    }

    /** Send one question to the session (host). The local record always
     *  updates; the return value says whether the remote broadcast landed
     *  (false = local-only session, the UI shows the offline note).
     *  Answers are NOT cleared: they accumulate for the whole session so
     *  the final report covers every question, and the live panel filters
     *  by the current question instead of deleting earlier answers. The
     *  remote patch omits the answers column entirely, because the host's
     *  local copy may be stale (students answer from other devices). */
    suspend fun sendQuestion(code: String, question: Question): Boolean {
        val local = db.teacherSessionDao().byCode(code) ?: return false
        if (TeacherRules.isExpired(local.createdAt, System.currentTimeMillis())) return false
        val remoteOk = client.updateTeacherSession(code, question.id, null)
        db.teacherSessionDao().upsert(local.copy(currentQuestionId = question.id))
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
        val createdAtMs = parseServerInstant(session.createdAt)?.toEpochMilli() ?: return false
        if (TeacherRules.isExpired(createdAtMs, System.currentTimeMillis())) return false
        val dao = db.teacherSessionDao()
        // Joining a code this device hosts must never flip the host row
        // to student (or duplicate it): the host record stays untouched.
        val ownHost = dao.all().any {
            it.code == code && it.role == "host" && it.status == "active" &&
                !TeacherRules.isExpired(it.createdAt, System.currentTimeMillis())
        }
        if (ownHost) return true
        // The row is keyed by (code, session createdAt), so joining a
        // later session that reuses an earlier session's code adds a
        // new row instead of erasing the earlier report. Rejoining the
        // SAME session lands on the same row and keeps the stable
        // student identity, so answers never split across identities.
        val existing = dao.byCodeAndCreatedAt(code, createdAtMs)
        val existingId = existing?.studentId?.takeIf { it.isNotBlank() }
        dao.upsert(
            TeacherSessionEntity(
                code = code, role = "student", status = "active",
                currentQuestionId = session.currentQuestionId,
                answersJson = session.answersJson,
                createdAt = createdAtMs,
                expiresAt = createdAtMs + TeacherRules.WINDOW_MS,
                studentId = existingId ?: UUID.randomUUID().toString(),
            ),
        )
        return true
    }

    /** A student submits an answer; appended to the session's answers JSON. */
    suspend fun submitAnswer(code: String, studentName: String, questionId: Int, chosenIndex: Int, correct: Boolean): Boolean {
        val session = pollSession(code) ?: return false
        // Identity from the local row; a pre-update join has none, so
        // generate + persist it once here and reuse it ever after.
        val localBefore = db.teacherSessionDao().byCode(code)
        val studentId = localBefore?.studentId?.takeIf { it.isNotBlank() }
            ?: UUID.randomUUID().toString()
        val answers = runCatching { JSONArray(session.answersJson) }.getOrDefault(JSONArray())
        answers.put(
            JSONObject()
                .put("name", studentName)
                .put("student_id", studentId)
                .put("question_id", questionId)
                .put("chosen", chosenIndex)
                .put("correct", correct),
        )
        if (localBefore != null) {
            db.teacherSessionDao().upsert(
                localBefore.copy(answersJson = answers.toString(), studentId = studentId),
            )
        }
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

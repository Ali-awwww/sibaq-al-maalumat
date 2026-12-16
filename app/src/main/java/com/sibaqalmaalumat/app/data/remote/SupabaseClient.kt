package com.sibaqalmaalumat.app.data.remote

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.security.SecureRandom
import java.time.Instant

/**
 * Supabase PostgREST client (SPEC §5.2, SCHEMA.md) over plain HTTPS —
 * no supabase-kt/Ktor dependency: the app already needs only PostgREST +
 * GoTrue REST + the 2 s polling fallback for Realtime (every channel has
 * one per the SPEC), so a thin stdlib client is the smallest correct
 * choice and keeps the APK small.
 *
 * Live end-to-end verification is PENDING (no live Supabase access from
 * this VM; the parent runs `confirm-*.sql` in the SQL Editor). Every call
 * here is written against the reconstructed SCHEMA.md and returns null /
 * false on any failure instead of throwing, so the UI degrades to
 * "needs internet" messages rather than crashing.
 */
class SupabaseClient(
    private val transport: HttpTransport,
    private val auth: SupabaseAuth,
) {

    private val restBase = "${SupabaseConfig.URL}/rest/v1"

    // ---- low-level helpers ----

    private suspend fun headers(): Map<String, String> {
        val token = auth.accessToken() ?: SupabaseConfig.ANON_KEY
        return mapOf(
            "apikey" to SupabaseConfig.ANON_KEY,
            "Authorization" to "Bearer $token",
            "Content-Type" to "application/json",
        )
    }

    private fun anonHeaders(): Map<String, String> = mapOf(
        "apikey" to SupabaseConfig.ANON_KEY,
        "Authorization" to "Bearer ${SupabaseConfig.ANON_KEY}",
        "Content-Type" to "application/json",
    )

    private suspend fun get(path: String): HttpResponse =
        transport.requestAsync("GET", restBase + path, headers(), null)

    private suspend fun post(path: String, body: JSONObject, prefer: String? = null): HttpResponse {
        val h = headers().toMutableMap()
        if (prefer != null) h["Prefer"] = prefer
        return transport.requestAsync("POST", restBase + path, h, body.toString())
    }

    private suspend fun patch(path: String, body: JSONObject, prefer: String? = null): HttpResponse {
        val h = headers().toMutableMap()
        if (prefer != null) h["Prefer"] = prefer
        return transport.requestAsync("PATCH", restBase + path, h, body.toString())
    }

    private fun parseRows(body: String): List<JSONObject> = try {
        val array = JSONArray(body)
        // Skip non-object elements; one malformed row must not void the rest.
        List(array.length()) { array.optJSONObject(it) }.filterNotNull()
    } catch (_: Exception) {
        emptyList()
    }

    /**
     * Map rows defensively: the row decoders use getString() for required
     * columns, so one row missing a column (schema drift, partial select)
     * used to throw out of this client and crash the caller, breaking the
     * "null/false on any failure, never throw" contract above.
     */
    private fun <T> List<JSONObject>.mapRows(mapper: (JSONObject) -> T): List<T> =
        mapNotNull { row -> try { mapper(row) } catch (_: Exception) { null } }

    private fun <T> JSONObject?.mapRow(mapper: (JSONObject) -> T): T? =
        this?.let { row -> try { mapper(row) } catch (_: Exception) { null } }

    private fun parseRow(body: String): JSONObject? = parseRows(body).firstOrNull()

    private fun enc(value: String): String = URLEncoder.encode(value, Charsets.UTF_8)

    /** Caller-supplied JSON must fail as a value, not throw (never-throw contract). */
    private fun parseJsonArrayOrNull(json: String): JSONArray? =
        try { JSONArray(json) } catch (_: Exception) { null }

    // ---- rooms (SPEC §4.9, §4.10) ----

    /** Insert a room; returns the created row (Prefer: return=representation). */
    suspend fun createRoom(
        mode: String,
        hostId: String,
        maxPlayers: Int = 2,
        questionCount: Int = 10,
        questionSeconds: Int = 15,
        matchSeconds: Int? = null,
        questionLang: String = "ar",
        dailyChallengeDate: String? = null,
    ): Room? {
        // The 6-char code is unique server-side; a collision (409) is
        // retryable with a fresh code instead of failing the whole flow.
        repeat(3) {
            val body = JSONObject()
                .put("code", genRoomCode())
                .put("host_id", hostId)
                .put("status", "waiting")
                .put("mode", mode)
                .put("max_players", maxPlayers)
                .put("question_count", questionCount)
                .put("question_seconds", questionSeconds)
                .put("question_lang", questionLang)
            if (matchSeconds != null) body.put("match_seconds", matchSeconds)
            if (dailyChallengeDate != null) body.put("daily_challenge_date", dailyChallengeDate)
            val response = post("/rooms", body, prefer = "return=representation")
            if (response.status in 200..299) return parseRow(response.body).mapRow { it.toRoom() }
            if (response.status != 409) return null
        }
        return null
    }

    /**
     * Random-match candidates: mode=random, waiting, host != me, fresh
     * (90 s), oldest first. Null = the fetch failed (offline/server);
     * an empty list = genuinely nobody waiting. Conflating the two made
     * the UI create a room (or claim throttling) while offline.
     */
    suspend fun findRandomRooms(myId: String, now: Instant): List<Room>? {
        val freshSince = now.minusSeconds(90).toString()
        val path = "/rooms?mode=eq.random&status=eq.waiting&host_id=neq.${enc(myId)}" +
            "&created_at=gt.${enc(freshSince)}&order=created_at.asc&limit=3"
        val response = get(path)
        if (response.status !in 200..299) return null
        return parseRows(response.body).mapRows { it.toRoom() }
    }

    /** Atomic claim (SPEC §4.9 step 3): only the winner of the race gets the room. */
    suspend fun claimRoom(roomId: String, myId: String): Boolean {
        val body = JSONObject()
            .put("status", "playing")
            .put("started_at", Instant.now().toString())
            .put("claimed_by", myId)
        val response = patch(
            "/rooms?id=eq.${enc(roomId)}&status=eq.waiting",
            body,
            prefer = "return=representation",
        )
        return response.status in 200..299 && parseRows(response.body).isNotEmpty()
    }

    suspend fun closeRoom(roomId: String): Boolean {
        val body = JSONObject()
            .put("status", "finished")
            .put("finished_at", Instant.now().toString())
        val response = patch("/rooms?id=eq.${enc(roomId)}", body)
        return response.status in 200..299
    }

    /**
     * Roll back a claim whose match could not be created: close the room
     * only while it is still `playing` and still claimed by [claimedBy]
     * (the rooms_update_close policy lets the claimer do exactly this —
     * migration-v1519-rooms-claim-close.sql; returning it to `waiting`
     * is not a transition the policies allow). The representation is
     * required proof: a bare 2xx PATCH also answers success when RLS
     * matched zero rows, which would leave a ghost `playing` room with
     * no match while the client believed it had rolled back.
     */
    suspend fun closeClaimedRoom(roomId: String, claimedBy: String): Boolean {
        val body = JSONObject()
            .put("status", "finished")
            .put("finished_at", Instant.now().toString())
        val response = patch(
            "/rooms?id=eq.${enc(roomId)}&status=eq.playing&claimed_by=eq.${enc(claimedBy)}",
            body,
            prefer = "return=representation",
        )
        return response.status in 200..299 && parseRows(response.body).isNotEmpty()
    }

    suspend fun getRoomByCode(code: String): Room? =
        (getRoomByCodeResult(code) as? RoomLookup.Found)?.room

    /**
     * Room-by-code with an honest failure channel: [RoomLookup.NotFound]
     * only when the server answered and no such room exists;
     * [RoomLookup.Failed] when the answer is unknown (offline, 5xx,
     * malformed row). The UI must never say «لا توجد غرفة بهذا الرمز»
     * for a network failure.
     */
    suspend fun getRoomByCodeResult(code: String): RoomLookup {
        val response = get("/rooms?code=eq.${enc(code)}&limit=1")
        if (response.status !in 200..299) return RoomLookup.Failed
        val rows = parseRows(response.body)
        if (rows.isEmpty()) return RoomLookup.NotFound
        val room = rows.first().let { row -> try { row.toRoom() } catch (_: Exception) { null } }
        return if (room != null) RoomLookup.Found(room) else RoomLookup.Failed
    }

    /** A room by id (used for rejoin). */
    suspend fun getRoom(roomId: String): Room? {
        val response = get("/rooms?id=eq.${enc(roomId)}&limit=1")
        if (response.status !in 200..299) return null
        return parseRow(response.body).mapRow { it.toRoom() }
    }

    /** Live-room browser (SPEC §2.4-7): public waiting/playing rooms, fresh (10 min). */
    suspend fun listLiveRooms(now: Instant): List<Room> {
        val freshSince = now.minusSeconds(600).toString()
        val path = "/rooms?status=in.(waiting,playing)&created_at=gt.${enc(freshSince)}" +
            "&order=created_at.desc&limit=20"
        val response = get(path)
        if (response.status !in 200..299) return emptyList()
        return parseRows(response.body).mapRows { it.toRoom() }
    }

    // ---- matches ----

    suspend fun createMatch(
        roomId: String,
        player1Id: String,
        player2Id: String?,
        matchType: String,
        questionIds: List<Int>,
        expiresAt: String? = null,
        challengeDate: String? = null,
    ): Match? {
        val body = JSONObject()
            .put("room_id", roomId)
            .put("player1_id", player1Id)
            .put("status", "playing")
            .put("match_type", matchType)
            .put("question_ids", JSONArray(questionIds))
        if (player2Id != null) body.put("player2_id", player2Id)
        if (expiresAt != null) body.put("expires_at", expiresAt)
        if (challengeDate != null) body.put("challenge_date", challengeDate)
        val response = post("/matches", body, prefer = "return=representation")
        if (response.status !in 200..299) return null
        return parseRow(response.body).mapRow { it.toMatch() }
    }

    suspend fun getMatch(matchId: String): Match? {
        val response = get("/matches?id=eq.${enc(matchId)}&limit=1")
        if (response.status !in 200..299) return null
        return parseRow(response.body).mapRow { it.toMatch() }
    }

    /** The live match for a room (used while waiting for a friend to join). */
    suspend fun getMatchForRoom(roomId: String): Match? {
        val response = get("/matches?room_id=eq.${enc(roomId)}&order=created_at.desc&limit=1")
        if (response.status !in 200..299) return null
        return parseRow(response.body).mapRow { it.toMatch() }
    }

    /** All match rows of a room — async group matches have one row per player. */
    suspend fun listMatchesForRoom(roomId: String): List<Match> {
        val response = get("/matches?room_id=eq.${enc(roomId)}&order=created_at.asc&limit=8")
        if (response.status !in 200..299) return emptyList()
        return parseRows(response.body).mapRows { it.toMatch() }
    }

    /** My matches of a type, newest first (SPEC §4.11: «مبارياتي», 20 per page). */
    suspend fun listMyMatches(myId: String, matchType: String, limit: Int = 20): List<Match> {
        val response = get(
            "/matches?or=(player1_id.eq.${enc(myId)},player2_id.eq.${enc(myId)})" +
                "&match_type=eq.${enc(matchType)}&order=created_at.desc&limit=$limit",
        )
        if (response.status !in 200..299) return emptyList()
        return parseRows(response.body).mapRows { it.toMatch() }
    }

    /** Result rows of one match — the async compare screen reads these. */
    suspend fun listResultsForMatch(matchId: String): List<ResultRow> {
        val response = get("/results?match_id=eq.${enc(matchId)}&order=created_at.asc&limit=8")
        if (response.status !in 200..299) return emptyList()
        return parseRows(response.body).mapRows { it.toResultRow() }
    }

    /** Push my score + question index after each answer (SPEC §4.9 step 6). */
    suspend fun pushScore(matchId: String, isPlayer1: Boolean, score: Int, questionIndex: Int): Boolean {
        val body = if (isPlayer1) {
            JSONObject().put("player1_score", score).put("player1_question_index", questionIndex)
        } else {
            JSONObject().put("player2_score", score).put("player2_question_index", questionIndex)
        }
        val response = patch("/matches?id=eq.${enc(matchId)}", body)
        return response.status in 200..299
    }

    suspend fun finishMatch(matchId: String, winnerId: String?): Boolean {
        val body = JSONObject().put("status", "finished")
        if (winnerId != null) body.put("winner_id", winnerId)
        val response = patch("/matches?id=eq.${enc(matchId)}", body)
        return response.status in 200..299
    }

    /** Expire abandoned live matches older than 30 min (SPEC §4.9 step 1). */
    suspend fun expireStaleLiveMatches(now: Instant): Boolean {
        val staleBefore = now.minusSeconds(30 * 60).toString()
        val body = JSONObject().put("status", "expired")
        val response = patch(
            "/matches?status=eq.playing&match_type=neq.async&created_at=lt.${enc(staleBefore)}",
            body,
        )
        return response.status in 200..299
    }

    // ---- results / Elo ----

    suspend fun insertResult(
        matchId: String,
        playerId: String,
        score: Int,
        correct: Int,
        wrong: Int,
        bestStreak: Int,
        durationSeconds: Long,
        answersJson: String,
    ): Boolean {
        val body = JSONObject()
            .put("match_id", matchId)
            .put("player_id", playerId)
            .put("score", score)
            .put("correct_answers", correct)
            .put("wrong_answers", wrong)
            .put("best_streak", bestStreak)
            .put("duration_seconds", durationSeconds)
            .put("answers", parseJsonArrayOrNull(answersJson) ?: return false)
        val response = post("/results", body)
        return response.status in 200..299
    }

    /** Elo RPC (SPEC §5.2): K=32, deduped server-side via `elo_applied`. A null winner means a draw (S=0.5). */
    suspend fun applyElo(matchId: String, winnerId: String?): Boolean {
        val body = JSONObject().put("p_match_id", matchId)
        if (winnerId == null) body.put("p_winner_id", JSONObject.NULL) else body.put("p_winner_id", winnerId)
        val response = post("/rpc/apply_match_elo", body)
        return response.status in 200..299
    }

    // ---- profiles / leaderboard ----

    suspend fun upsertProfile(
        userId: String,
        username: String,
        displayName: String,
        totalScore: Int,
        gamesPlayed: Int,
        gamesWon: Int,
        bestStreak: Int,
    ): Boolean {
        val body = JSONObject()
            .put("id", userId)
            .put("username", username)
            .put("display_name", displayName)
            .put("total_score", totalScore)
            .put("games_played", gamesPlayed)
            .put("games_won", gamesWon)
            .put("best_streak", bestStreak)
        val response = post(
            "/profiles?on_conflict=id",
            body,
            prefer = "resolution=merge-duplicates,return=representation",
        )
        return response.status in 200..299
    }

    suspend fun fetchLeaderboard(limit: Int = 25): List<LeaderboardRow> {
        val response = get("/leaderboard?order=total_score.desc,games_won.desc&limit=$limit")
        if (response.status !in 200..299) return emptyList()
        return parseRows(response.body).mapNotNull { row ->
            try {
                LeaderboardRow(
                    playerId = row.optString("player_id", row.optString("id", "")),
                    username = row.optString("username", ""),
                    displayName = row.optString("display_name", ""),
                    totalScore = row.optInt("total_score", 0),
                    gamesWon = row.optInt("games_won", 0),
                    rating = row.optInt("rating", 1200),
                )
            } catch (_: Exception) {
                null
            }
        }
    }

    /** My stored profile totals, or null when absent/unreachable. */
    suspend fun fetchProfile(userId: String): LeaderboardRow? {
        val response = get("/profiles?id=eq.${enc(userId)}&limit=1")
        if (response.status !in 200..299) return null
        return parseRow(response.body).mapRow { row ->
            LeaderboardRow(
                playerId = row.optString("id", userId),
                username = row.optString("username", ""),
                displayName = row.optString("display_name", ""),
                totalScore = row.optInt("total_score", 0),
                gamesWon = row.optInt("games_won", 0),
                rating = row.optInt("rating", 1200),
            )
        }
    }

    // ---- question reports ----

    suspend fun insertQuestionReport(
        questionId: Int,
        reason: String,
        note: String,
        reporterId: String,
    ): Boolean {
        val body = JSONObject()
            .put("question_id", questionId)
            .put("reason", reason)
            .put("note", note)
            .put("reporter_id", reporterId)
        val response = post("/question_reports", body)
        return response.status in 200..299
    }

    // ---- daily challenge (server side of the dual enforcement, SPEC §4.8) ----

    /** True when a `daily` match row exists for this user and date. */
    suspend fun hasDailyMatch(date: String, userId: String): Boolean? {
        val path = "/matches?match_type=eq.daily&challenge_date=eq.${enc(date)}" +
            "&or=(player1_id.eq.${enc(userId)},player2_id.eq.${enc(userId)})&limit=1"
        val response = get(path)
        if (response.status !in 200..299) return null
        return parseRows(response.body).isNotEmpty()
    }

    /**
     * Record a daily completion on the server (rooms + matches + results,
     * mirroring the web flow in app.js:3147-3151). Returns true when the
     * match row was written.
     */
    suspend fun recordDailyCompletion(
        date: String,
        userId: String,
        score: Int,
        correct: Int,
        durationSeconds: Long,
    ): Boolean {
        val safeCorrect = correct.coerceIn(0, 5)
        val room = createRoom(
            mode = "daily",
            hostId = userId,
            questionCount = 5,
            dailyChallengeDate = date,
        ) ?: return false
        // A daily room is created finished — it is a record, not a live room.
        closeRoom(room.id)
        val match = createMatch(
            roomId = room.id,
            player1Id = userId,
            player2Id = null,
            matchType = "daily",
            questionIds = emptyList(),
            challengeDate = date,
        ) ?: return false
        finishMatch(match.id, userId)
        insertResult(
            matchId = match.id,
            playerId = userId,
            score = score,
            correct = safeCorrect,
            wrong = 5 - safeCorrect,
            bestStreak = safeCorrect,
            durationSeconds = durationSeconds,
            answersJson = "[]",
        )
        return true
    }

    // ---- teacher sessions (SPEC §2.2-د) ----

    /** Teacher-session insert outcome: a code collision is retryable, other failures are not. */
    enum class TeacherCreateResult { CREATED, CODE_TAKEN, FAILED }

    suspend fun createTeacherSession(code: String, hostId: String, expiresAt: String): Boolean =
        createTeacherSessionResult(code, hostId, expiresAt) == TeacherCreateResult.CREATED

    suspend fun createTeacherSessionResult(
        code: String,
        hostId: String,
        expiresAt: String,
    ): TeacherCreateResult {
        val body = JSONObject()
            .put("code", code)
            .put("host_id", hostId)
            .put("status", "active")
            .put("answers", JSONArray())
            .put("expires_at", expiresAt)
        val response = post("/teacher_sessions", body)
        return when {
            response.status in 200..299 -> TeacherCreateResult.CREATED
            response.status == 409 -> TeacherCreateResult.CODE_TAKEN
            else -> TeacherCreateResult.FAILED
        }
    }

    suspend fun getTeacherSession(code: String): TeacherSession? {
        val response = get("/teacher_sessions?code=eq.${enc(code)}&limit=1")
        if (response.status !in 200..299) return null
        return parseRow(response.body).mapRow { it.toTeacherSession() }
    }

    /**
     * Patch a teacher session. A null [answersJson] leaves the stored
     * answers untouched: sending a new question must never erase the
     * answers earlier questions collected, or the session report would
     * keep only the last question's results.
     */
    suspend fun updateTeacherSession(
        code: String,
        currentQuestionId: Int?,
        answersJson: String?,
    ): Boolean {
        val body = JSONObject()
        if (answersJson != null) {
            body.put("answers", parseJsonArrayOrNull(answersJson) ?: return false)
        }
        if (currentQuestionId != null) body.put("current_question_id", currentQuestionId)
        val response = patch("/teacher_sessions?code=eq.${enc(code)}", body)
        return response.status in 200..299
    }

    suspend fun finishTeacherSession(code: String): Boolean {
        val body = JSONObject().put("status", "finished")
        val response = patch("/teacher_sessions?code=eq.${enc(code)}", body)
        return response.status in 200..299
    }

    companion object {
        private val CODE_CHARS = ('A'..'Z') + ('0'..'9')
        private val secureRandom = SecureRandom()

        /**
         * 6-character room code (SPEC §4, MAP §1.4). The code is the only
         * credential for joining a friend room, so it comes from
         * SecureRandom — kotlin.random is a predictable PRNG.
         */
        fun genRoomCode(): String =
            (1..6).map { CODE_CHARS[secureRandom.nextInt(CODE_CHARS.size)] }.joinToString("")

        /** 5-digit teacher session code (SPEC §3.6), SecureRandom for the same reason. */
        fun genTeacherCode(): String =
            (1..5).map { '0' + secureRandom.nextInt(10) }.joinToString("")
    }
}

/** Honest room-by-code outcome (see [SupabaseClient.getRoomByCodeResult]). */
sealed interface RoomLookup {
    data class Found(val room: Room) : RoomLookup
    data object NotFound : RoomLookup
    data object Failed : RoomLookup
}

package com.sibaqalmaalumat.app.data.remote

import org.json.JSONArray
import org.json.JSONObject

/** A Supabase row, decoded from PostgREST JSON. */
data class Room(
    val id: String,
    val code: String,
    val hostId: String,
    val status: String, // waiting / playing / finished
    val mode: String, // random / friend / async / daily
    val maxPlayers: Int,
    val questionCount: Int,
    val questionSeconds: Int,
    val matchSeconds: Int?,
    val questionLang: String,
    val createdAt: String,
    val claimedBy: String?,
    val dailyChallengeDate: String?,
)

data class Match(
    val id: String,
    val roomId: String,
    val player1Id: String,
    val player2Id: String?,
    val player1Score: Int,
    val player2Score: Int,
    val player1QuestionIndex: Int,
    val player2QuestionIndex: Int,
    val status: String, // playing / finished / cancelled / expired
    val winnerId: String?,
    val matchType: String,
    val questionIds: List<Int>,
    val expiresAt: String?,
    val challengeDate: String?,
    val createdAt: String,
)

data class LeaderboardRow(
    val playerId: String,
    val username: String,
    val displayName: String,
    val totalScore: Int,
    val gamesWon: Int,
    val rating: Int,
)

/** One row of the `results` table — used by the async compare screen. */
data class ResultRow(
    val matchId: String,
    val playerId: String,
    val score: Int,
    val correct: Int,
    val wrong: Int,
    val durationSeconds: Long,
    val answersJson: String,
)
data class TeacherSession(
    val code: String,
    val hostId: String,
    val status: String, // active / finished
    val currentQuestionId: Int?,
    val answersJson: String,
    val createdAt: String,
    val expiresAt: String,
)

internal fun JSONObject.toRoom(): Room = Room(
    id = getString("id"),
    code = getString("code"),
    hostId = getString("host_id"),
    status = getString("status"),
    mode = optString("mode", "friend"),
    maxPlayers = optInt("max_players", 2),
    questionCount = optInt("question_count", 10),
    questionSeconds = optInt("question_seconds", 15),
    matchSeconds = if (isNull("match_seconds")) null else optInt("match_seconds"),
    questionLang = optString("question_lang", "ar"),
    createdAt = optString("created_at", ""),
    claimedBy = if (isNull("claimed_by")) null else optString("claimed_by"),
    dailyChallengeDate = if (isNull("daily_challenge_date")) null else optString("daily_challenge_date"),
)

internal fun JSONObject.toMatch(): Match {
    val ids = opt("question_ids")
    val questionIds: List<Int> = when (ids) {
        is JSONArray -> List(ids.length()) { ids.optInt(it) }
        else -> emptyList()
    }
    return Match(
        id = getString("id"),
        roomId = getString("room_id"),
        player1Id = getString("player1_id"),
        player2Id = if (isNull("player2_id")) null else optString("player2_id"),
        player1Score = optInt("player1_score", 0),
        player2Score = optInt("player2_score", 0),
        player1QuestionIndex = optInt("player1_question_index", 0),
        player2QuestionIndex = optInt("player2_question_index", 0),
        status = optString("status", "playing"),
        winnerId = if (isNull("winner_id")) null else optString("winner_id"),
        matchType = optString("match_type", "friend"),
        questionIds = questionIds,
        expiresAt = if (isNull("expires_at")) null else optString("expires_at"),
        challengeDate = if (isNull("challenge_date")) null else optString("challenge_date"),
        createdAt = optString("created_at", ""),
    )
}

internal fun JSONObject.toResultRow(): ResultRow = ResultRow(
    matchId = optString("match_id", ""),
    playerId = optString("player_id", ""),
    score = optInt("score", 0),
    correct = optInt("correct_answers", 0),
    wrong = optInt("wrong_answers", 0),
    durationSeconds = optLong("duration_seconds", 0L),
    answersJson = opt("answers")?.toString() ?: "[]",
)

internal fun JSONObject.toTeacherSession(): TeacherSession = TeacherSession(
    code = getString("code"),
    hostId = optString("host_id", ""),
    status = optString("status", "active"),
    currentQuestionId = if (isNull("current_question_id")) null else optInt("current_question_id"),
    answersJson = opt("answers")?.toString() ?: "[]",
    createdAt = optString("created_at", ""),
    expiresAt = optString("expires_at", ""),
)

/**
 * Parse a server timestamp, or null when missing/malformed. Repositories
 * must never Instant.parse() a server string directly: an empty or
 * drifted `created_at` used to crash matchmaking/join instead of
 * degrading to an honest failure.
 */
fun parseServerInstant(value: String?): java.time.Instant? =
    value?.takeIf { it.isNotBlank() }?.let {
        try { java.time.Instant.parse(it) } catch (_: Exception) { null }
    }

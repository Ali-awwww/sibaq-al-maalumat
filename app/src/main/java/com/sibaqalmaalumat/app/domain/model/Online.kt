package com.sibaqalmaalumat.app.domain.model

/** A live online race session (SPEC §4.9, §4.10). */
data class LiveSession(
    val matchId: String,
    val roomId: String,
    val roomCode: String,
    val mode: RaceMode, // RANDOM_ONLINE or FRIEND_ROOM
    val isPlayer1: Boolean,
    val myUserId: String,
    val opponentUserId: String?,
    val opponentName: String,
    val questionIds: List<Int>,
    val questionCount: Int,
    val questionSeconds: Int,
    val matchSeconds: Int?,
)

/** What the race engine hands the live link when a live race finishes. */
data class LiveFinishData(
    val playerScore: Int,
    val opponentScore: Int,
    val correct: Int,
    val total: Int,
    val bestStreak: Int,
    val durationSeconds: Long,
    val answersJson: String,
)

/**
 * The live-race link the race engine talks to (SPEC §4.9 steps 6-7).
 * Implemented by the online repository over Supabase; the race engine
 * never touches HTTP directly. The 2 s polling fallback (SPEC §5.2) is
 * the only opponent feed — no Realtime websocket in v1.
 */
interface LiveRaceLink {
    /** Push my score + question index after each answer. */
    suspend fun pushScore(score: Int, questionIndex: Int)

    /** Poll the opponent's (score, questionIndex); null = no update / offline. */
    suspend fun pollOpponent(): Pair<Int, Int>?

    /** Finish the match on the server (result row, Elo, room close). */
    suspend fun finish(data: LiveFinishData)
}

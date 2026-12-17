package com.sibaqalmaalumat.app.data.repository

import com.sibaqalmaalumat.app.data.local.AsyncMatchCacheEntity
import com.sibaqalmaalumat.app.data.local.SettingsStore
import com.sibaqalmaalumat.app.data.local.SibaqDatabase
import com.sibaqalmaalumat.app.data.remote.Match
import com.sibaqalmaalumat.app.data.remote.ResultRow
import com.sibaqalmaalumat.app.data.remote.Room
import com.sibaqalmaalumat.app.data.remote.SupabaseAuth
import com.sibaqalmaalumat.app.data.remote.SupabaseClient
import com.sibaqalmaalumat.app.data.remote.parseServerInstant
import com.sibaqalmaalumat.app.domain.model.Question
import com.sibaqalmaalumat.app.domain.selection.QuestionSelection
import com.sibaqalmaalumat.app.domain.usecase.AsyncRules
import com.sibaqalmaalumat.app.domain.usecase.GhostLink
import java.time.Instant

/**
 * Async matches (SPEC §4.11): 2/4/6/8 players, 48 hours, everyone plays
 * the same room-seeded set. One `matches` row per player (player2 is null);
 * the compare screen reads the `results` rows. A local cache keeps «مبارياتي»
 * readable offline.
 */
class AsyncRepository(
    private val client: SupabaseClient,
    private val auth: SupabaseAuth,
    private val settings: SettingsStore,
    private val db: SibaqDatabase,
) {

    /** Create an async room + my match row; returns the room and my match row, or null offline. */
    suspend fun createMatch(
        bank: List<Question>,
        playerCount: Int,
        questionCount: Int = 10,
        questionSeconds: Int = 15,
    ): Pair<Room, Match?>? {
        if (!AsyncRules.isValidPlayerCount(playerCount)) return null
        val myId = auth.ensureAnonymous() ?: return null
        val room = client.createRoom(
            mode = "async",
            hostId = myId,
            maxPlayers = playerCount,
            questionCount = questionCount,
            questionSeconds = questionSeconds,
        ) ?: return null
        val expiresAt = Instant.now().plusMillis(AsyncRules.WINDOW_MS).toString()
        val questionIds = seededQuestions(bank, questionCount, room.code).map { it.id }
        val match = client.createMatch(
            roomId = room.id,
            player1Id = myId,
            player2Id = null,
            matchType = "async",
            questionIds = questionIds,
            expiresAt = expiresAt,
        )
        // No match row = nothing to submit against later. Fail honestly
        // now instead of letting the player finish a turn whose result
        // can never be recorded.
        if (match == null) {
            client.closeRoom(room.id)
            return null
        }
        cacheRoom(room, match.id, myScore = 0, mySubmitted = false)
        return room to match
    }

    /** Join an async room by code; returns the room and my match row, or null when expired/missing/full. */
    suspend fun joinMatch(code: String): Pair<Room, Match?>? {
        val myId = auth.ensureAnonymous() ?: return null
        val room = client.getRoomByCode(code) ?: return null
        if (room.mode != "async" || room.status != "waiting") return null
        val createdAtMs = parseServerInstant(room.createdAt)?.toEpochMilli() ?: return null
        if (AsyncRules.isExpired(createdAtMs, System.currentTimeMillis())) return null
        val existing = client.listMatchesForRoom(room.id)
        if (existing.size >= room.maxPlayers) return null
        val mine = existing.firstOrNull { it.player1Id == myId }
        if (mine != null) return room to mine // already joined
        val expiresAt = Instant.now().plusMillis(AsyncRules.WINDOW_MS).toString()
        val match = client.createMatch(
            roomId = room.id,
            player1Id = myId,
            player2Id = null,
            matchType = "async",
            questionIds = existing.firstOrNull()?.questionIds ?: emptyList(),
            expiresAt = expiresAt,
        ) ?: return null // no match row: a played turn could never be submitted
        cacheRoom(room, match.id, myScore = 0, mySubmitted = false)
        return room to match
    }

    /** A room by id (for resuming a turn from «مبارياتي»). */
    suspend fun getRoom(roomId: String): Room? = client.getRoom(roomId)

    /** The seeded question set for a room (same for every player, SPEC §4.11). */
    fun questionsForRoom(bank: List<Question>, room: Room): List<Question> =
        seededQuestions(bank, room.questionCount, room.code)

    companion object {
        /**
         * The one async question set, used both when storing `question_ids`
         * at creation and when playing immediately after create/join, so
         * both paths play exactly the same questions. Async has no live
         * tiebreak, so the 3 spare questions [QuestionSelection.onlineQuestions]
         * appends for live races are trimmed here — playing them would give
         * the immediate player a higher score ceiling than a player who
         * resumes from «مبارياتي» (stored ids only).
         */
        fun seededQuestions(bank: List<Question>, questionCount: Int, roomCode: String): List<Question> =
            QuestionSelection.onlineQuestions(bank, questionCount, roomCode).take(questionCount)

        /** Past the 48-hour window? The single expiry judgment for a match row. */
        fun isExpired(match: Match, nowMs: Long = System.currentTimeMillis()): Boolean =
            AsyncRules.isExpiredBy(
                expiresAtMs = parseServerInstant(match.expiresAt)?.toEpochMilli(),
                createdAtMs = parseServerInstant(match.createdAt)?.toEpochMilli(),
                nowMs = nowMs,
            )

        /**
         * «دورك» for one match row — the turn counter, the «مبارياتي» card
         * and the play-turn guard all call this, so an expired waiting
         * match can never show «دورك — العب» while the counter excludes
         * it (Konan defect at a835cc6).
         */
        fun isMyTurn(match: Match, nowMs: Long = System.currentTimeMillis()): Boolean =
            AsyncRules.isMyTurn(
                mySubmitted = match.status == "finished",
                status = match.status,
                expired = isExpired(match, nowMs),
            )

        /** Status label source: an expired waiting/playing row reads «منتهية». */
        fun effectiveStatus(match: Match, nowMs: Long = System.currentTimeMillis()): String =
            AsyncRules.effectiveStatus(match.status, isExpired(match, nowMs))
    }

    /** Submit my turn: score + result row, then mark my match row finished. */
    suspend fun submitTurn(
        matchId: String,
        score: Int,
        correct: Int,
        wrong: Int,
        bestStreak: Int,
        durationSeconds: Long,
        answersJson: String,
    ): Boolean {
        val myId = auth.currentUserId() ?: return false
        val okResult = client.insertResult(matchId, myId, score, correct, wrong, bestStreak, durationSeconds, answersJson)
        val okMatch = client.finishMatch(matchId, winnerId = null)
        if (okResult && okMatch) {
            db.asyncMatchCacheDao().byId(matchId)?.let {
                db.asyncMatchCacheDao().upsert(it.copy(myScore = score, mySubmitted = true, status = "finished", updatedAt = System.currentTimeMillis()))
            }
        }
        return okResult && okMatch
    }

    /** My async matches, newest first; offline falls back to the local cache. */
    suspend fun myMatches(): List<Match> {
        val myId = auth.currentUserId()
        if (myId != null) {
            val remote = client.listMyMatches(myId, "async")
            if (remote.isNotEmpty()) return remote
        }
        return db.asyncMatchCacheDao().recent().map {
            Match(
                id = it.matchId, roomId = "", player1Id = myId ?: "", player2Id = null,
                player1Score = it.myScore, player2Score = 0,
                player1QuestionIndex = 0, player2QuestionIndex = 0,
                status = it.status, winnerId = null, matchType = "async",
                questionIds = emptyList(), expiresAt = null, challengeDate = null,
                createdAt = Instant.ofEpochMilli(it.updatedAt).toString(),
            )
        }
    }

    /** Matches still waiting for my turn — the «🔴 دورك» badge source. */
    suspend fun myTurnMatches(): List<Match> {
        val myId = auth.currentUserId() ?: return emptyList()
        val now = System.currentTimeMillis()
        return client.listMyMatches(myId, "async").filter { m -> isMyTurn(m, now) }
    }

    /** All players' rows for one room (compare + group board). */
    suspend fun roomMatches(roomId: String): List<Match> = client.listMatchesForRoom(roomId)

    /** Result rows for the compare screen. */
    suspend fun resultsForMatch(matchId: String): List<ResultRow> = client.listResultsForMatch(matchId)

    /** My signed-in (anonymous) user id, or null when there is no session. */
    suspend fun currentUserId(): String? = auth.currentUserId()

    /** The winner of a finished room: highest score, then lowest duration. */
    suspend fun winnerOfRoom(roomId: String): AsyncRules.PlayerScore? {
        val matches = client.listMatchesForRoom(roomId)
        if (matches.isEmpty()) return null
        val results = matches.flatMap { m ->
            client.listResultsForMatch(m.id).map { r ->
                AsyncRules.PlayerScore(r.playerId, r.score, r.durationSeconds * 1000)
            }
        }
        if (results.isEmpty()) {
            // Nobody submitted a result row yet: fall back to match scores.
            return AsyncRules.winner(matches.map { AsyncRules.PlayerScore(it.player1Id, it.player1Score, 0L) })
        }
        return AsyncRules.winner(results)
    }

    /** Cancel: creator only, before any opponent joined (SPEC §4.11). */
    suspend fun cancelMatch(room: Room, myMatchId: String?): Boolean {
        val myId = auth.currentUserId() ?: return false
        if (room.hostId != myId) return false
        val joined = client.listMatchesForRoom(room.id).size
        if (!AsyncRules.canCancel(isCreator = true, joinedCount = joined)) return false
        if (myMatchId != null) client.finishMatch(myMatchId, winnerId = null)
        return client.closeRoom(room.id)
    }

    /** A new async match against the same opponent, with only my wrong questions. */
    suspend fun wrongQuestionRematch(
        opponentMatch: Match,
        wrongQuestionIds: List<Int>,
        bank: List<Question>,
    ): Pair<Room, Match?>? {
        if (wrongQuestionIds.isEmpty()) return null
        val myId = auth.ensureAnonymous() ?: return null
        val room = client.createRoom(mode = "async", hostId = myId, maxPlayers = 2, questionCount = wrongQuestionIds.size, questionSeconds = 15)
            ?: return null
        val expiresAt = Instant.now().plusMillis(AsyncRules.WINDOW_MS).toString()
        val match = client.createMatch(
            roomId = room.id, player1Id = myId, player2Id = opponentMatch.player1Id,
            matchType = "async", questionIds = wrongQuestionIds, expiresAt = expiresAt,
        ) ?: run {
            client.closeRoom(room.id)
            return null
        }
        return room to match
    }

    /** Series vs one opponent: wins–losses, stored in DataStore (`async_series_<oppId>`). */
    suspend fun recordSeriesResult(opponentId: String, won: Boolean) {
        val key = "async_series_$opponentId"
        val current = settings.getString(key) ?: "0-0"
        val (w, l) = current.split("-").mapNotNull { it.toIntOrNull() }.let {
            (it.getOrNull(0) ?: 0) to (it.getOrNull(1) ?: 0)
        }
        settings.setString(key, if (won) "${w + 1}-$l" else "$w-${l + 1}")
    }

    suspend fun seriesVs(opponentId: String): Pair<Int, Int> {
        val current = settings.getString("async_series_$opponentId") ?: "0-0"
        val parts = current.split("-").mapNotNull { it.toIntOrNull() }
        return (parts.getOrNull(0) ?: 0) to (parts.getOrNull(1) ?: 0)
    }

    /** Reminder text for a match, throttled to one per match (SPEC §4.11). */
    suspend fun reminderText(roomCode: String, opponentName: String): String? {
        val key = SettingsStore.ASYNC_REMIND_PREFIX + roomCode
        val last = settings.getLong(key) ?: 0L
        if (System.currentTimeMillis() - last < AsyncRules.WINDOW_MS) return null
        settings.setLong(key, System.currentTimeMillis())
        return "دورك في سباق المعلومات! الغرفة $roomCode بانتظارك يا $opponentName — العب جولتك قبل انتهاء الـ 48 ساعة."
    }

    /**
     * Ghost link for a finished round (SPEC §4.11). Carries only the total
     * score (v2) — no chosen options, no per-question correctness.
     */
    fun ghostLink(matchId: String, playerName: String, questionIds: List<Int>, ghostScore: Int): String =
        GhostLink.encode(GhostLink.Payload(matchId, playerName, questionIds, ghostScore))

    private suspend fun cacheRoom(room: Room, matchId: String?, myScore: Int, mySubmitted: Boolean) {
        runCatching {
            db.asyncMatchCacheDao().upsert(
                AsyncMatchCacheEntity(
                    matchId = matchId ?: room.id,
                    code = room.code,
                    status = room.status,
                    myScore = myScore,
                    mySubmitted = mySubmitted,
                    updatedAt = System.currentTimeMillis(),
                    expiresAt = System.currentTimeMillis() + AsyncRules.WINDOW_MS,
                ),
            )
        }
    }
}

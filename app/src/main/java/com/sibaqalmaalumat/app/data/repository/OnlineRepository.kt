package com.sibaqalmaalumat.app.data.repository

import com.sibaqalmaalumat.app.data.local.MatchCacheEntity
import com.sibaqalmaalumat.app.data.local.SettingsStore
import com.sibaqalmaalumat.app.data.local.SibaqDatabase
import com.sibaqalmaalumat.app.data.remote.Match
import com.sibaqalmaalumat.app.data.remote.Room
import com.sibaqalmaalumat.app.data.remote.RoomLookup
import com.sibaqalmaalumat.app.data.remote.parseServerInstant
import com.sibaqalmaalumat.app.data.remote.SupabaseAuth
import com.sibaqalmaalumat.app.data.remote.SupabaseClient
import com.sibaqalmaalumat.app.domain.model.LiveFinishData
import com.sibaqalmaalumat.app.domain.model.LiveRaceLink
import com.sibaqalmaalumat.app.domain.model.LiveSession
import com.sibaqalmaalumat.app.domain.model.RaceMode
import com.sibaqalmaalumat.app.domain.scoring.Scoring
import com.sibaqalmaalumat.app.domain.usecase.EloGuard
import com.sibaqalmaalumat.app.domain.usecase.EloQueue
import com.sibaqalmaalumat.app.domain.usecase.Matchmaking
import com.sibaqalmaalumat.app.domain.usecase.RoomRules
import org.json.JSONArray
import org.json.JSONObject
import java.time.Duration
import java.time.Instant

/** Outcome of a random-match attempt (SPEC §4.9). */
sealed class RandomMatchOutcome {
    data class Joined(val session: LiveSession) : RandomMatchOutcome()
    data class Waiting(val room: Room) : RandomMatchOutcome()
    data object Offline : RandomMatchOutcome()
    data object Throttled : RandomMatchOutcome()
}

/** Outcome of joining a friend room by code (SPEC §4.10). */
sealed class JoinRoomOutcome {
    data class Joined(val session: LiveSession) : JoinRoomOutcome()
    data object NotFound : JoinRoomOutcome()
    data object Expired : JoinRoomOutcome()
    data object Offline : JoinRoomOutcome()
}

/**
 * Online orchestration (slice 6) over the Supabase client: anonymous
 * sign-in, random matchmaking, friend rooms, Elo with retry queue,
 * profile push, pending report flush, and mid-race rejoin cache.
 * Every method degrades to a failure value (never throws) when offline.
 */
class OnlineRepository(
    private val auth: SupabaseAuth,
    private val client: SupabaseClient,
    private val db: SibaqDatabase,
    private val settings: SettingsStore,
    private val profiles: ProfileRepository,
) {

    /** Anonymous user id, or null when offline / the provider is disabled. */
    suspend fun ensureUser(): String? = auth.ensureAnonymous()

    // ---- random matchmaking (SPEC §4.9) ----

    suspend fun findRandomMatch(): RandomMatchOutcome {
        val myId = ensureUser() ?: return RandomMatchOutcome.Offline
        if (!RoomRules.canCreateRoom(settings.getRoomLastCreatedAt()?.let { Instant.ofEpochMilli(it) }, Instant.now())) {
            // Throttle applies to creating rooms; joining an existing room
            // is still allowed, so only the create path checks it below.
        }
        client.expireStaleLiveMatches(Instant.now())
        val now = Instant.now()
        // Null = fetch failed. Say so (Offline) instead of falling into
        // the create path and blaming throttling/connection misleadingly.
        val candidates = client.findRandomRooms(myId, now) ?: return RandomMatchOutcome.Offline
        val picks = Matchmaking.pickRoomsToTry(
            candidates.mapNotNull { room ->
                parseServerInstant(room.createdAt)?.let {
                    Matchmaking.RoomCandidate(room.id, it.toEpochMilli(), room.hostId)
                }
            },
            now.toEpochMilli(),
            myId,
        )
        for (pick in picks) {
            if (client.claimRoom(pick.id, myId)) {
                val room = candidates.first { it.id == pick.id }
                val match = client.createMatch(
                    roomId = room.id,
                    player1Id = room.hostId,
                    player2Id = myId,
                    matchType = "random",
                    questionIds = emptyList(),
                ) ?: continue
                return RandomMatchOutcome.Joined(
                    buildSession(match, room, isPlayer1 = false, myId = myId),
                )
            }
        }
        // No room to join: create my own (throttled to one per 2 minutes).
        val lastCreated = settings.getRoomLastCreatedAt()?.let { Instant.ofEpochMilli(it) }
        if (!RoomRules.canCreateRoom(lastCreated, Instant.now())) return RandomMatchOutcome.Throttled
        val room = client.createRoom(mode = "random", hostId = myId) ?: return RandomMatchOutcome.Offline
        settings.setRoomLastCreatedAt(Instant.now().toEpochMilli())
        return RandomMatchOutcome.Waiting(room)
    }

    /** Poll until someone joins my room (60 s, every 2 s) or the wait ends. */
    suspend fun waitForJoin(roomId: String, timeoutMs: Long = 60_000L, isCancelled: () -> Boolean = { false }): Match? {
        val started = System.currentTimeMillis()
        while (System.currentTimeMillis() - started < timeoutMs) {
            if (isCancelled()) return null
            val match = client.getMatchForRoom(roomId)
            if (match != null && match.player2Id != null) return match
            kotlinx.coroutines.delay(RoomRules.POLL_INTERVAL_MS)
        }
        return null
    }

    suspend fun closeRoom(roomId: String): Boolean = client.closeRoom(roomId)

    /** Create a friend room (throttled to one per 2 minutes, SPEC §4). */
    suspend fun createFriendRoom(
        hostId: String,
        questionCount: Int = 10,
        questionSeconds: Int = 15,
        matchSeconds: Int? = null,
    ): Room? {
        val lastCreated = settings.getRoomLastCreatedAt()?.let { Instant.ofEpochMilli(it) }
        if (!RoomRules.canCreateRoom(lastCreated, Instant.now())) return null
        val room = client.createRoom(
            mode = "friend",
            hostId = hostId,
            maxPlayers = 2,
            questionCount = questionCount,
            questionSeconds = questionSeconds,
            matchSeconds = matchSeconds,
        ) ?: return null
        settings.setRoomLastCreatedAt(Instant.now().toEpochMilli())
        return room
    }

    suspend fun getMatch(matchId: String): Match? = client.getMatch(matchId)

    suspend fun getRoom(roomId: String): Room? = client.getRoom(roomId)

    // ---- friend rooms (SPEC §4.10) ----

    suspend fun joinRoomByCode(code: String): JoinRoomOutcome {
        val myId = ensureUser() ?: return JoinRoomOutcome.Offline
        // Honest outcomes: NotFound only when the server answered "no
        // such room"; a network/server failure is Offline, never
        // «لا توجد غرفة بهذا الرمز».
        val room = when (val lookup = client.getRoomByCodeResult(code)) {
            is RoomLookup.Found -> lookup.room
            RoomLookup.NotFound -> return JoinRoomOutcome.NotFound
            RoomLookup.Failed -> return JoinRoomOutcome.Offline
        }
        // An unparsable created_at is not proof of freshness: treat the
        // room as expired rather than joining a possibly stale room.
        val createdAt = parseServerInstant(room.createdAt) ?: return JoinRoomOutcome.Expired
        if (RoomRules.isRoomExpired(createdAt, Instant.now())) return JoinRoomOutcome.Expired
        // Already started/finished: the room existed but is over — that
        // is Expired's message, not "no such room".
        if (room.status != "waiting") return JoinRoomOutcome.Expired
        if (!client.claimRoom(room.id, myId)) return JoinRoomOutcome.Expired
        val match = client.createMatch(
            roomId = room.id,
            player1Id = room.hostId,
            player2Id = myId,
            matchType = "friend",
            questionIds = emptyList(),
        ) ?: return JoinRoomOutcome.Offline
        return JoinRoomOutcome.Joined(buildSession(match, room, isPlayer1 = false, myId = myId))
    }

    suspend fun hostSession(room: Room, match: Match, myId: String): LiveSession =
        buildSession(match, room, isPlayer1 = true, myId = myId)

    private fun buildSession(match: Match, room: Room, isPlayer1: Boolean, myId: String): LiveSession {
        val opponentId = if (isPlayer1) match.player2Id else match.player1Id
        return LiveSession(
            matchId = match.id,
            roomId = room.id,
            roomCode = room.code,
            mode = if (room.mode == "random") RaceMode.RANDOM_ONLINE else RaceMode.FRIEND_ROOM,
            isPlayer1 = isPlayer1,
            myUserId = myId,
            opponentUserId = opponentId,
            opponentName = "خصم",
            questionIds = match.questionIds,
            questionCount = room.questionCount,
            questionSeconds = room.questionSeconds,
            matchSeconds = room.matchSeconds,
        )
    }

    // ---- live-room browser + spectating (SPEC §2.4-7) ----

    suspend fun listLiveRooms(): List<Room> = client.listLiveRooms(Instant.now())

    suspend fun spectateMatch(room: Room): Match? = client.getMatchForRoom(room.id)

    // ---- Elo retry queue (SPEC §5.2) ----

    suspend fun enqueueElo(matchId: String, winnerId: String) {
        val entries = EloQueue.fromJson(settings.getEloRetryQueueJson()).toMutableList()
        if (entries.none { it.matchId == matchId }) {
            entries += EloQueue.Entry(matchId, winnerId, tries = 0, firstAttemptAtMs = System.currentTimeMillis())
            settings.setEloRetryQueueJson(EloQueue.toJson(entries))
        }
    }

    /** Retry every pending Elo application; drops exhausted / stale entries. */
    suspend fun drainEloQueue() {
        val now = System.currentTimeMillis()
        val entries = EloQueue.fromJson(settings.getEloRetryQueueJson())
        val remaining = mutableListOf<EloQueue.Entry>()
        for (entry in entries) {
            if (!EloQueue.shouldRetry(entry, now)) continue
            val ok = client.applyElo(entry.matchId, entry.winnerId)
            if (!ok) remaining += entry.copy(tries = entry.tries + 1)
        }
        settings.setEloRetryQueueJson(EloQueue.toJson(remaining))
    }

    // ---- profile push (best effort, SPEC §5.3) ----

    suspend fun pushProfileTotals() {
        val myId = auth.currentUserId() ?: return
        val profile = profiles.get()
        // Max-merge with the server row: a fresh/reinstalled device must
        // not overwrite higher totals earned elsewhere with its local
        // (smaller) numbers. games_played is not in the leaderboard row
        // shape, so it pushes local as before.
        val remote = client.fetchProfile(myId)
        client.upsertProfile(
            userId = myId,
            username = profile.name,
            displayName = profile.name,
            totalScore = maxOf(profile.xp, remote?.totalScore ?: 0),
            gamesPlayed = profile.games,
            gamesWon = maxOf(profile.wins, remote?.gamesWon ?: 0),
            bestStreak = profile.bestStreak,
        )
    }

    suspend fun fetchLeaderboard() = client.fetchLeaderboard()

    // ---- pending question reports (SPEC §4.14) ----

    suspend fun flushPendingReports() {
        val myId = auth.currentUserId() ?: return
        for (report in db.pendingReportDao().all()) {
            val ok = client.insertQuestionReport(report.questionId, report.reason, report.note, myId)
            if (ok) db.pendingReportDao().delete(report.id)
        }
    }

    // ---- mid-race rejoin cache (SPEC §2.2-أ) ----

    suspend fun saveMatchCache(session: LiveSession, questionIndex: Int, playerScore: Int) {
        db.matchCacheDao().upsert(
            MatchCacheEntity(
                matchId = session.matchId,
                mode = session.mode.id,
                currentQuestionIndex = questionIndex,
                playerScore = playerScore,
                questionIdsJson = JSONArray(session.questionIds).toString(),
                updatedAt = System.currentTimeMillis(),
            ),
        )
    }

    /** The latest cached live match, when it is still inside the 10-minute window. */
    suspend fun rejoinableMatch(): MatchCacheEntity? {
        val cache = db.matchCacheDao().latest() ?: return null
        val age = Duration.ofMillis(System.currentTimeMillis() - cache.updatedAt)
        return if (age <= RoomRules.ROOM_MAX_AGE) cache else null
    }

    suspend fun clearMatchCache(matchId: String) = db.matchCacheDao().delete(matchId)

    // ---- the live link the race engine uses ----

    fun linkFor(session: LiveSession): LiveRaceLink = object : LiveRaceLink {
        override suspend fun pushScore(score: Int, questionIndex: Int) {
            client.pushScore(session.matchId, session.isPlayer1, score, questionIndex)
            saveMatchCache(session, questionIndex, score)
        }

        override suspend fun pollOpponent(): Pair<Int, Int>? {
            val match = client.getMatch(session.matchId) ?: return null
            return if (session.isPlayer1) {
                match.player2Score to match.player2QuestionIndex
            } else {
                match.player1Score to match.player1QuestionIndex
            }
        }

        override suspend fun finish(data: LiveFinishData) {
            val myId = session.myUserId
            val oppId = session.opponentUserId
            val winnerId = when {
                data.playerScore > data.opponentScore -> myId
                data.playerScore < data.opponentScore -> oppId
                else -> null // draw: Elo S=0.5
            }
            // Anti-cheat guards (SPEC §2.2-ب): never apply Elo for an
            // impossible result; the match still finishes honestly.
            val plausible = EloGuard.isPlausibleResult(
                questionCount = session.questionCount,
                questionSeconds = session.questionSeconds,
                score = data.playerScore,
                durationSeconds = data.durationSeconds,
            )
            val answersJson = data.answersJson
            client.insertResult(
                matchId = session.matchId,
                playerId = myId,
                score = data.playerScore,
                correct = data.correct,
                wrong = data.total - data.correct,
                bestStreak = data.bestStreak,
                durationSeconds = data.durationSeconds,
                answersJson = answersJson,
            )
            client.finishMatch(session.matchId, winnerId)
            client.closeRoom(session.roomId)
            clearMatchCache(session.matchId)
            if (plausible && winnerId != null) {
                if (!client.applyElo(session.matchId, winnerId)) {
                    enqueueElo(session.matchId, winnerId)
                }
            } else if (plausible && winnerId == null) {
                // Draw: Elo RPC with a null winner records S=0.5 for both;
                // a failed draw application is not retried (the rating
                // change for a draw is ~0 against an equal opponent).
                client.applyElo(session.matchId, null)
            }
            pushProfileTotals()
        }
    }

    companion object {
        /** Encode answer records for the `results.answers` jsonb column. */
        fun answersToJson(answers: List<com.sibaqalmaalumat.app.domain.model.AnswerRecord>): String {
            val array = JSONArray()
            answers.forEach { a ->
                array.put(
                    JSONObject()
                        .put("q", a.question.id)
                        .put("chosen", a.chosenIndex ?: -1)
                        .put("correct", a.correct)
                        .put("seconds", (a.answerTimeMs / 1000).toInt()),
                )
            }
            return array.toString()
        }
    }
}

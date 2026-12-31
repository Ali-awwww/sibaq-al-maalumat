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
import com.sibaqalmaalumat.app.domain.usecase.ResultQueue
import com.sibaqalmaalumat.app.domain.usecase.RoomRules
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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
    private val questionIdsForRoom: suspend (Room) -> List<Int> = { emptyList() },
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
                // A failed createMatch after a won claim must not burn
                // the room: createMatchAfterClaim retries, then rolls
                // the claim back (closes the room) before we move on.
                val match = createMatchAfterClaim(room, myId, matchType = "random") ?: continue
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
        // Same rollback as the random path: without it the friend room
        // stayed `playing` with no match, the host waited for a race
        // that never starts, and re-joining by the same code read
        // «انتهت هذه الغرفة».
        val match = createMatchAfterClaim(room, myId, matchType = "friend")
            ?: return JoinRoomOutcome.Offline
        return JoinRoomOutcome.Joined(buildSession(match, room, isPlayer1 = false, myId = myId))
    }

    /**
     * Create the match for a room this device just claimed
     * (`waiting` → `playing`, claimed_by = me), or leave no ghost room
     * behind. The claim and the insert are two requests, so a failure
     * between them used to strand the room `playing` with no match:
     * the host waited out the full timeout and the room could never be
     * joined again. Now: retry the insert (adopting the row instead
     * when an insert landed but its response was lost — a blind retry
     * would create a duplicate match, there is no unique constraint on
     * matches.room_id for live types), and when creation still fails,
     * roll the claim back by closing the room as its claimer (the
     * rooms_update_close policy allows exactly that; `waiting` is not
     * a transition the policies allow). The whole post-claim section
     * is NonCancellable: cancelling the search UI mid-flight must not
     * abandon a claimed room either. Bounded attempts throughout; if
     * the network is fully down the close can still fail, and the
     * host's own wait timeout closing the room is the last backstop.
     */
    private suspend fun createMatchAfterClaim(room: Room, myId: String, matchType: String): Match? =
        kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
            // Compute the room's question IDs (including tiebreak spares) once
            // and store them on the server match row so both players receive
            // the exact same questions even across different app versions.
            val questionIds = runCatching { questionIdsForRoom(room) }.getOrDefault(emptyList())
            repeat(CREATE_MATCH_ATTEMPTS) { attempt ->
                client.createMatch(
                    roomId = room.id,
                    player1Id = room.hostId,
                    player2Id = myId,
                    matchType = matchType,
                    questionIds = questionIds,
                )?.let { return@withContext it }
                // The insert may have landed while its response was
                // lost or unparsable: adopt that row, never duplicate.
                client.getMatchForRoom(room.id)
                    ?.takeIf { it.player1Id == room.hostId && it.player2Id == myId }
                    ?.let { return@withContext it }
                if (attempt < CREATE_MATCH_ATTEMPTS - 1) {
                    kotlinx.coroutines.delay(CLAIM_RETRY_DELAY_MS)
                }
            }
            // Creation failed for good: roll the claim back. Re-check
            // for a landed match before each close so a room that did
            // get its match is never closed under the host.
            repeat(CLOSE_CLAIMED_ATTEMPTS) { attempt ->
                client.getMatchForRoom(room.id)
                    ?.takeIf { it.player1Id == room.hostId && it.player2Id == myId }
                    ?.let { return@withContext it }
                if (client.closeClaimedRoom(room.id, myId)) return@withContext null
                if (attempt < CLOSE_CLAIMED_ATTEMPTS - 1) {
                    kotlinx.coroutines.delay(CLAIM_RETRY_DELAY_MS)
                }
            }
            null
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

    // Queue read-modify-write is serialized per queue, and a drain's
    // final write merges instead of overwriting: an entry enqueued
    // while a drain is on the network must survive that drain (Conan
    // defect 2026-12-16 — the overwrite silently erased it).
    private val eloQueueMutex = Mutex()
    private val eloDrainMutex = Mutex()
    private val resultQueueMutex = Mutex()
    private val resultDrainMutex = Mutex()

    suspend fun enqueueElo(matchId: String, winnerId: String) {
        eloQueueMutex.withLock {
            val entries = EloQueue.fromJson(settings.getEloRetryQueueJson()).toMutableList()
            if (entries.none { it.matchId == matchId }) {
                entries += EloQueue.Entry(matchId, winnerId, tries = 0, firstAttemptAtMs = System.currentTimeMillis())
                settings.setEloRetryQueueJson(EloQueue.toJson(entries))
            }
        }
    }

    /** Retry every pending Elo application; drops exhausted / stale entries. */
    suspend fun drainEloQueue() {
        if (!eloDrainMutex.tryLock()) return
        try {
            val now = System.currentTimeMillis()
            val entries = eloQueueMutex.withLock {
                EloQueue.fromJson(settings.getEloRetryQueueJson())
            }
            val remaining = mutableListOf<EloQueue.Entry>()
            for (entry in entries) {
                if (!EloQueue.shouldRetry(entry, now)) continue
                val ok = client.applyElo(entry.matchId, entry.winnerId)
                if (!ok) remaining += entry.copy(tries = entry.tries + 1)
            }
            val processed = entries.mapTo(mutableSetOf()) { it.matchId }
            eloQueueMutex.withLock {
                val current = EloQueue.fromJson(settings.getEloRetryQueueJson())
                val merged = current.filter { it.matchId !in processed } + remaining
                settings.setEloRetryQueueJson(EloQueue.toJson(merged))
            }
        } finally {
            eloDrainMutex.unlock()
        }
    }

    // ---- live-result retry queue (EloQueue pattern, Conan 2026-12-16) ----

    suspend fun enqueueResult(entry: ResultQueue.Entry) {
        resultQueueMutex.withLock {
            val entries = ResultQueue.fromJson(settings.getResultRetryQueueJson()).toMutableList()
            if (entries.none { it.matchId == entry.matchId && it.playerId == entry.playerId }) {
                entries += entry
                settings.setResultRetryQueueJson(ResultQueue.toJson(entries))
            }
        }
    }

    /**
     * Retry every queued live-result insert; on success complete the
     * finish that was deferred (finish match, close room, clear the
     * rejoin cache, apply Elo / enqueue it, push profile). Drops
     * exhausted / stale entries like [drainEloQueue].
     */
    suspend fun drainResultQueue() {
        if (!resultDrainMutex.tryLock()) return
        try {
        val now = System.currentTimeMillis()
        val entries = resultQueueMutex.withLock {
            ResultQueue.fromJson(settings.getResultRetryQueueJson())
        }
        if (entries.isEmpty()) return
        val remaining = mutableListOf<ResultQueue.Entry>()
        for (entry in entries) {
            if (!ResultQueue.shouldRetry(entry, now)) continue
            val saved = client.insertResult(
                matchId = entry.matchId,
                playerId = entry.playerId,
                score = entry.score,
                correct = entry.correct,
                wrong = entry.wrong,
                bestStreak = entry.bestStreak,
                durationSeconds = entry.durationSeconds,
                answersJson = entry.answersJson,
            )
            if (!saved) {
                remaining += entry.copy(tries = entry.tries + 1)
                continue
            }
            val winnerId = entry.winnerId.ifBlank { null }
            client.finishMatch(entry.matchId, winnerId)
            if (entry.roomId.isNotBlank()) client.closeRoom(entry.roomId)
            clearMatchCache(entry.matchId)
            if (entry.plausible && winnerId != null) {
                if (!client.applyElo(entry.matchId, winnerId)) {
                    enqueueElo(entry.matchId, winnerId)
                }
            } else if (entry.plausible && winnerId == null) {
                client.applyElo(entry.matchId, null)
            }
            pushProfileTotals()
        }
        // Merge, never overwrite: entries enqueued during this drain
        // (a race finishing mid-drain) are not in [entries] and must
        // survive; only the processed keys are replaced by [remaining].
        val processed = entries.mapTo(mutableSetOf()) { it.matchId to it.playerId }
        resultQueueMutex.withLock {
            val current = ResultQueue.fromJson(settings.getResultRetryQueueJson())
            val merged = current.filter { (it.matchId to it.playerId) !in processed } + remaining
            settings.setResultRetryQueueJson(ResultQueue.toJson(merged))
        }
        } finally {
            resultDrainMutex.unlock()
        }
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
            // The result row is the record of the race: if saving it
            // fails, nothing else may proceed — finishing the match,
            // closing the room, clearing the rejoin cache or applying
            // Elo would seal a race whose result was never stored and
            // destroy the local state needed to retry/rejoin. Queue the
            // whole finish payload in the persistent ResultQueue
            // (EloQueue pattern) and leave match, room and cache
            // untouched; drainResultQueue completes the finish once
            // the result row lands.
            val saved = client.insertResult(
                matchId = session.matchId,
                playerId = myId,
                score = data.playerScore,
                correct = data.correct,
                wrong = data.total - data.correct,
                bestStreak = data.bestStreak,
                durationSeconds = data.durationSeconds,
                answersJson = answersJson,
            )
            if (!saved) {
                enqueueResult(
                    ResultQueue.Entry(
                        matchId = session.matchId,
                        roomId = session.roomId,
                        playerId = myId,
                        winnerId = winnerId ?: "",
                        score = data.playerScore,
                        correct = data.correct,
                        wrong = data.total - data.correct,
                        bestStreak = data.bestStreak,
                        durationSeconds = data.durationSeconds,
                        answersJson = answersJson,
                        plausible = plausible,
                        tries = 0,
                        firstAttemptAtMs = System.currentTimeMillis(),
                    ),
                )
                return
            }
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
        /** Insert attempts after a won claim before rolling it back. */
        private const val CREATE_MATCH_ATTEMPTS = 3

        /** Verified-close attempts when rolling a claim back. */
        private const val CLOSE_CLAIMED_ATTEMPTS = 3

        private const val CLAIM_RETRY_DELAY_MS = 300L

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

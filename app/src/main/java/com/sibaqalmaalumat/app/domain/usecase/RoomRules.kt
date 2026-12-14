package com.sibaqalmaalumat.app.domain.usecase

import java.time.Duration
import java.time.Instant

/**
 * Room / match window rules (SPEC §4, MAP §1.4) — pure time logic.
 */
object RoomRules {

    /** Room creation throttle: one room per 2 minutes. */
    val ROOM_THROTTLE: Duration = Duration.ofMinutes(2)

    /** Live-room discovery window: rooms created within the last 90 s. */
    val LIVE_ROOM_WINDOW: Duration = Duration.ofSeconds(90)

    /** Maximum room age: rooms older than 10 minutes are expired. */
    val ROOM_MAX_AGE: Duration = Duration.ofMinutes(10)

    /** Host wait in a friend room: 2 minutes. */
    val HOST_WAIT: Duration = Duration.ofMinutes(2)

    /** Random-match wait: 60 seconds. */
    val RANDOM_MATCH_WAIT: Duration = Duration.ofSeconds(60)

    /** Async match expiry: 48 hours. */
    val ASYNC_EXPIRY: Duration = Duration.ofHours(48)

    /** Stale live match expiry: 30 minutes. */
    val STALE_LIVE_MATCH: Duration = Duration.ofMinutes(30)

    /** Wait-polling interval: every 2 seconds. */
    val POLL_INTERVAL_MS: Long = 2000L

    /** Max rooms tried in random matching: 3. */
    const val MAX_MATCH_ROOMS = 3

    /** Room code length: 6 characters. */
    const val ROOM_CODE_LENGTH = 6

    /** Teacher session code length: 5 digits. */
    const val TEACHER_CODE_LENGTH = 5

    /** Maximum sudden-death tiebreak rounds in live races (SPEC §4.1). */
    const val MAX_TIEBREAK_ROUNDS = 3

    /** Can the player create a room now? */
    fun canCreateRoom(lastCreatedAt: Instant?, now: Instant): Boolean =
        lastCreatedAt == null || Duration.between(lastCreatedAt, now) >= ROOM_THROTTLE

    /** Time left before the player may create another room. */
    fun throttleRemaining(lastCreatedAt: Instant?, now: Instant): Duration {
        if (lastCreatedAt == null) return Duration.ZERO
        val elapsed = Duration.between(lastCreatedAt, now)
        return if (elapsed >= ROOM_THROTTLE) Duration.ZERO else ROOM_THROTTLE.minus(elapsed)
    }

    /** Is a room still discoverable as live? */
    fun isLiveRoom(createdAt: Instant, now: Instant): Boolean =
        !createdAt.isAfter(now) && Duration.between(createdAt, now) < LIVE_ROOM_WINDOW

    /** Is a room expired (older than 10 minutes)? */
    fun isRoomExpired(createdAt: Instant, now: Instant): Boolean =
        Duration.between(createdAt, now) > ROOM_MAX_AGE

    /** Is an async match expired (older than 48 hours)? */
    fun isAsyncExpired(createdAt: Instant, now: Instant): Boolean =
        Duration.between(createdAt, now) > ASYNC_EXPIRY

    /** Is a live match stale (no activity for 30 minutes)? */
    fun isLiveMatchStale(lastActivityAt: Instant, now: Instant): Boolean =
        Duration.between(lastActivityAt, now) > STALE_LIVE_MATCH

    /** A room code is exactly 6 characters (letters/digits). */
    fun isValidRoomCode(code: String): Boolean =
        code.length == ROOM_CODE_LENGTH &&
            code.all { it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9' }

    /** A teacher code is exactly 5 digits. */
    fun isValidTeacherCode(code: String): Boolean =
        code.length == TEACHER_CODE_LENGTH && code.all { it in '0'..'9' }
}

/**
 * Fair live-result decision (v1.0.2): a live race is decided only after
 * BOTH players have answered the same last question. Before that, the
 * opponent's late answer can still tie or overtake, so declaring a win
 * from a stale polled score is unfair — the race waits instead.
 *
 * Sudden death: tied after both answered -> one more question, up to
 * [RoomRules.MAX_TIEBREAK_ROUNDS] rounds; still tied after that is a draw.
 * Each round is also decided only after both answered it, and a decided
 * round finishes at once (no extra spare questions are played).
 */
object LiveResultRules {

    enum class Decision { WAIT_FOR_OPPONENT, NEXT_TIEBREAK, FINISH }

    /**
     * @param myAnsweredIndex index of the last question I answered
     * @param opponentAnsweredIndex index of the last question the opponent
     *   is known to have answered (from polling)
     * @param tiebreakRound sudden-death rounds already played (0 = regular)
     * @param spareAvailable a spare tiebreak question exists to play
     * @param waitExpired the bounded wait for the opponent ran out (or the
     *   match clock ended): finish with the last known score, labelled so
     */
    fun decide(
        playerScore: Int,
        opponentScore: Int,
        myAnsweredIndex: Int,
        opponentAnsweredIndex: Int,
        tiebreakRound: Int,
        spareAvailable: Boolean,
        waitExpired: Boolean,
    ): Decision {
        if (opponentAnsweredIndex < myAnsweredIndex) {
            // Wait expired: finish with the last known score — even when
            // tied. Going to sudden death while the opponent still owes
            // a regular answer desyncs both clients.
            return if (waitExpired) Decision.FINISH else Decision.WAIT_FOR_OPPONENT
        }
        if (playerScore == opponentScore &&
            tiebreakRound < RoomRules.MAX_TIEBREAK_ROUNDS && spareAvailable
        ) {
            return Decision.NEXT_TIEBREAK
        }
        return Decision.FINISH
    }
}

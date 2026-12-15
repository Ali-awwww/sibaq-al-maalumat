package com.sibaqalmaalumat.app

import com.sibaqalmaalumat.app.domain.usecase.EloGuard
import com.sibaqalmaalumat.app.domain.usecase.EloQueue
import com.sibaqalmaalumat.app.domain.usecase.Matchmaking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Slice 6 pure rules: anti-cheat guards, Elo retry queue, matchmaking picks. */
class Slice6RulesTest {

    // ---- Elo guards (SPEC §2.2-ب) ----

    @Test fun `duration below one second per question is rejected`() {
        assertFalse(EloGuard.isPlausibleResult(questionCount = 10, questionSeconds = 15, score = 80, durationSeconds = 9))
    }

    @Test fun `duration above the longest legit race is rejected`() {
        // Wall-clock duration includes 3 s feedback per answer, up to 3
        // tiebreak questions, one extra-time grant (+8 at 15 s), and the
        // opponent wait: the longest legit 10x15 race is
        // 13*18 + 8 + 30 = 272 s. A slow-but-honest 170 s (answering at
        // 14 s of 15, plus feedback) must pass, and so must a race that
        // spends extra-time on the last question and answers at the
        // extended deadline (272 s) — without the grant term it would
        // cross the old 264 s cap and silently lose Elo.
        assertTrue(EloGuard.isPlausibleResult(questionCount = 10, questionSeconds = 15, score = 80, durationSeconds = 170))
        assertTrue(EloGuard.isPlausibleResult(questionCount = 10, questionSeconds = 15, score = 80, durationSeconds = 272))
        assertFalse(EloGuard.isPlausibleResult(questionCount = 10, questionSeconds = 15, score = 80, durationSeconds = 273))
    }

    @Test fun `score above double the maximum is rejected`() {
        assertFalse(EloGuard.isPlausibleResult(questionCount = 10, questionSeconds = 15, score = 201, durationSeconds = 120))
    }

    @Test fun `a normal result passes both guards`() {
        assertTrue(EloGuard.isPlausibleResult(questionCount = 10, questionSeconds = 15, score = 80, durationSeconds = 120))
        assertTrue(EloGuard.isPlausibleResult(questionCount = 10, questionSeconds = 15, score = 200, durationSeconds = 150))
        assertTrue(EloGuard.isPlausibleResult(questionCount = 5, questionSeconds = 10, score = 50, durationSeconds = 5))
    }

    // ---- Elo retry queue (SPEC §5.2: max 5 tries, 7-day max age) ----

    @Test fun `queue keeps an entry until five tries or seven days`() {
        val entry = EloQueue.Entry("m1", "w1", tries = 0, firstAttemptAtMs = 0L)
        assertTrue(EloQueue.shouldRetry(entry, nowMs = 1000L))
        val exhausted = entry.copy(tries = 5)
        assertFalse(EloQueue.shouldRetry(exhausted, nowMs = 1000L))
        val stale = entry.copy(firstAttemptAtMs = 0L)
        assertFalse(EloQueue.shouldRetry(stale, nowMs = 8L * 24 * 60 * 60 * 1000))
        assertTrue(EloQueue.shouldRetry(stale, nowMs = 6L * 24 * 60 * 60 * 1000))
    }

    @Test fun `queue json round-trips`() {
        val entries = listOf(EloQueue.Entry("m1", "w1", 2, 1000L), EloQueue.Entry("m2", "w2", 0, 2000L))
        val json = EloQueue.toJson(entries)
        assertEquals(entries, EloQueue.fromJson(json))
        assertEquals(emptyList<EloQueue.Entry>(), EloQueue.fromJson(""))
        assertEquals(emptyList<EloQueue.Entry>(), EloQueue.fromJson("not json"))
    }

    // ---- Matchmaking picks (SPEC §4.9) ----

    @Test fun `random matching tries at most three rooms oldest first`() {
        val rooms = listOf(
            Matchmaking.RoomCandidate("r3", createdAtMs = 3000L),
            Matchmaking.RoomCandidate("r1", createdAtMs = 1000L),
            Matchmaking.RoomCandidate("r2", createdAtMs = 2000L),
        )
        val picks = Matchmaking.pickRoomsToTry(rooms, nowMs = 5000L, myId = "me")
        assertEquals(listOf("r1", "r2", "r3"), picks.map { it.id })
    }

    @Test fun `rooms older than ninety seconds are not matchable`() {
        val rooms = listOf(
            Matchmaking.RoomCandidate("old", createdAtMs = 0L),
            Matchmaking.RoomCandidate("fresh", createdAtMs = 85_000L),
        )
        val picks = Matchmaking.pickRoomsToTry(rooms, nowMs = 90_000L, myId = "me")
        assertEquals(listOf("fresh"), picks.map { it.id })
    }

    @Test fun `own rooms are never picked`() {
        val rooms = listOf(Matchmaking.RoomCandidate("mine", createdAtMs = 1000L, hostId = "me"))
        assertTrue(Matchmaking.pickRoomsToTry(rooms, nowMs = 5000L, myId = "me").isEmpty())
    }

    @Test fun `claim result is decided by the returned row count`() {
        assertTrue(Matchmaking.claimWon(rowsUpdated = 1))
        assertFalse(Matchmaking.claimWon(rowsUpdated = 0))
    }
}

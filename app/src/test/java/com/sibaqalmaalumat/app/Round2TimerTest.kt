package com.sibaqalmaalumat.app

import com.sibaqalmaalumat.app.domain.model.Bot
import com.sibaqalmaalumat.app.domain.model.Difficulty
import com.sibaqalmaalumat.app.domain.model.Question
import com.sibaqalmaalumat.app.domain.model.QuestionType
import com.sibaqalmaalumat.app.domain.model.RaceMode
import com.sibaqalmaalumat.app.domain.scoring.Scoring
import com.sibaqalmaalumat.app.domain.selection.Mulberry32
import com.sibaqalmaalumat.app.domain.usecase.BotEngine
import com.sibaqalmaalumat.app.domain.usecase.CampaignRules
import com.sibaqalmaalumat.app.domain.usecase.EloGuard
import com.sibaqalmaalumat.app.domain.usecase.QuestionTimer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Round 2 batch A: difficulty timer (easy 15 / medium 10 / hard 5 s)
 * for every offline mode, room timer untouched online, and the
 * calibrations that hang off the question window (bot delay, freeze,
 * campaign pass thresholds, async first half, ghost half-question,
 * Elo guard cap).
 */
class Round2TimerTest {

    private fun question(difficulty: Difficulty): Question = Question(
        id = 1,
        category = "القرآن",
        difficulty = difficulty,
        type = QuestionType.MCQ,
        questionText = "سؤال؟",
        options = listOf("أ", "ب", "ج", "د"),
        correctIndex = 0,
        correctOrder = null,
        explanation = "",
        source = "مصدر",
        enQuestion = null,
        enOptions = null,
        enExplanation = null,
        hifzType = null,
    )

    // ---- The difficulty timer itself ----

    @Test fun `easy 15 medium 10 hard 5`() {
        assertEquals(15, QuestionTimer.secondsFor(Difficulty.EASY))
        assertEquals(10, QuestionTimer.secondsFor(Difficulty.MEDIUM))
        assertEquals(5, QuestionTimer.secondsFor(Difficulty.HARD))
    }

    @Test fun `every offline mode uses the difficulty timer`() {
        val offline = listOf(
            RaceMode.TRAINING, RaceMode.SURVIVAL,
            RaceMode.TIME_TRIAL_60, RaceMode.TIME_TRIAL_120,
            RaceMode.CAMPAIGN, RaceMode.HIFZ, RaceMode.TOURNAMENT,
            RaceMode.DAILY, RaceMode.GHOST, RaceMode.TEAM_BATTLE,
        )
        for (mode in offline) {
            assertTrue("$mode", QuestionTimer.usesDifficultyTimer(mode))
            assertEquals("$mode easy", 15,
                QuestionTimer.effectiveSeconds(mode, question(Difficulty.EASY), roomSeconds = 30))
            assertEquals("$mode medium", 10,
                QuestionTimer.effectiveSeconds(mode, question(Difficulty.MEDIUM), roomSeconds = 30))
            assertEquals("$mode hard", 5,
                QuestionTimer.effectiveSeconds(mode, question(Difficulty.HARD), roomSeconds = 30))
        }
    }

    @Test fun `friend rooms and online keep the agreed room timer`() {
        val roomModes = listOf(
            RaceMode.FRIEND_ROOM, RaceMode.RANDOM_ONLINE,
            RaceMode.ASYNC, RaceMode.TEACHER,
        )
        for (mode in roomModes) {
            assertFalse("$mode", QuestionTimer.usesDifficultyTimer(mode))
            // Whatever the difficulty, the room's agreed seconds stand.
            for (roomSeconds in listOf(10, 15, 20, 30)) {
                for (difficulty in Difficulty.entries) {
                    assertEquals(
                        "$mode room=$roomSeconds $difficulty",
                        roomSeconds,
                        QuestionTimer.effectiveSeconds(mode, question(difficulty), roomSeconds),
                    )
                }
            }
        }
    }

    @Test fun `missing question or bad room value falls back to 15 never zero`() {
        assertEquals(15, QuestionTimer.effectiveSeconds(RaceMode.TRAINING, null, roomSeconds = 15))
        assertEquals(15, QuestionTimer.effectiveSeconds(RaceMode.FRIEND_ROOM, question(Difficulty.HARD), 0))
        assertEquals(15, QuestionTimer.effectiveSeconds(RaceMode.FRIEND_ROOM, question(Difficulty.HARD), -5))
    }

    // ---- Bot delay calibration ----

    @Test fun `bot delay ranges unchanged on easy scaled on medium and hard`() {
        // Easy = the original 15 s calibration, byte for byte.
        assertEquals(2200L..6100L, BotEngine.delayRangeMs(Bot.SIRAJ, 15))
        assertEquals(1800L..5000L, BotEngine.delayRangeMs(Bot.HAFIZ, 15))
        assertEquals(1400L..4200L, BotEngine.delayRangeMs(Bot.QARI, 15))
        // Medium (10 s) = x2/3, hard (5 s) = x1/3.
        assertEquals(1466L..4066L, BotEngine.delayRangeMs(Bot.SIRAJ, 10))
        assertEquals(733L..2033L, BotEngine.delayRangeMs(Bot.SIRAJ, 5))
        assertEquals(600L..1666L, BotEngine.delayRangeMs(Bot.HAFIZ, 5))
        assertEquals(466L..1400L, BotEngine.delayRangeMs(Bot.QARI, 5))
    }

    @Test fun `bot always answers inside the question window`() {
        for (bot in Bot.entries) {
            for (seconds in listOf(5, 10, 15)) {
                val rng = Mulberry32(42)
                repeat(500) {
                    val delay = BotEngine.answerDelayMs(rng, bot, seconds)
                    assertTrue("$bot ${seconds}s delay=$delay", delay in 1 until seconds * 1000L)
                }
                // Even frozen, the bot lands inside the window.
                assertTrue(
                    "$bot ${seconds}s frozen",
                    BotEngine.delayRangeMs(bot, seconds).last + BotEngine.freezeDelayMs(seconds) <
                        seconds * 1000L,
                )
            }
        }
    }

    @Test fun `freeze is a third of the window as it was at 15 seconds`() {
        assertEquals(5000L, BotEngine.freezeDelayMs(15))
        assertEquals(3333L, BotEngine.freezeDelayMs(10))
        assertEquals(1666L, BotEngine.freezeDelayMs(5))
    }

    // ---- Campaign thresholds ----

    @Test fun `campaign chapters 3 to 5 need one fewer correct answer`() {
        // Unchanged: ch1 all easy (15 s), ch2 easy->medium mix.
        assertEquals(3, CampaignRules.neededToPass(1))
        assertEquals(4, CampaignRules.neededToPass(11))
        // Calibrated for 10 s / 5 s questions: was 5 / 6 / 8 at 15 s.
        assertEquals(4, CampaignRules.neededToPass(21))
        assertEquals(5, CampaignRules.neededToPass(31))
        assertEquals(7, CampaignRules.neededToPass(41))
        assertTrue(CampaignRules.passed(4, 21))
        assertFalse(CampaignRules.passed(3, 21))
        assertTrue(CampaignRules.passed(5, 31))
        assertFalse(CampaignRules.passed(4, 31))
        assertTrue(CampaignRules.passed(7, 41))
        assertFalse(CampaignRules.passed(6, 41))
    }

    // ---- Async first half (room timer, unchanged numbers) ----

    @Test fun `async first half is half the room time exactly as before`() {
        // Async rooms store 15 s: boundary stays 7.5 s inclusive.
        assertTrue(QuestionTimer.asyncFirstHalf(0, 15))
        assertTrue(QuestionTimer.asyncFirstHalf(7500, 15))
        assertFalse(QuestionTimer.asyncFirstHalf(7501, 15))
        assertEquals(10, Scoring.pointsForAsyncAnswer(true, QuestionTimer.asyncFirstHalf(7500, 15)))
        assertEquals(5, Scoring.pointsForAsyncAnswer(true, QuestionTimer.asyncFirstHalf(7501, 15)))
        // Derived from the effective seconds, not hard-coded to 15.
        assertTrue(QuestionTimer.asyncFirstHalf(5000, 10))
        assertFalse(QuestionTimer.asyncFirstHalf(5001, 10))
    }

    // ---- Ghost half-question (difficulty timer) ----

    @Test fun `ghost answers halfway through the difficulty window`() {
        assertEquals(7500L, QuestionTimer.ghostDelayMs(QuestionTimer.secondsFor(Difficulty.EASY)))
        assertEquals(5000L, QuestionTimer.ghostDelayMs(QuestionTimer.secondsFor(Difficulty.MEDIUM)))
        assertEquals(2500L, QuestionTimer.ghostDelayMs(QuestionTimer.secondsFor(Difficulty.HARD)))
    }

    // ---- Elo guard cap (online room timer, unchanged) ----

    @Test fun `elo guard cap unchanged for every room timer`() {
        // Online/friend rooms keep the agreed timer, so the longest
        // legit race — and the anti-cheat cap — do not move at all.
        assertEquals(264L, EloGuard.maxDurationSeconds(10, 15))
        assertEquals(194L, EloGuard.maxDurationSeconds(10, 10))
        assertEquals(334L, EloGuard.maxDurationSeconds(10, 20))
        assertEquals(474L, EloGuard.maxDurationSeconds(10, 30))
        assertTrue(EloGuard.isPlausibleResult(10, 15, score = 80, durationSeconds = 264))
        assertFalse(EloGuard.isPlausibleResult(10, 15, score = 80, durationSeconds = 265))
    }
}

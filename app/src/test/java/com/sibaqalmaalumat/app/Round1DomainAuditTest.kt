package com.sibaqalmaalumat.app

import com.sibaqalmaalumat.app.domain.model.Bot
import com.sibaqalmaalumat.app.domain.model.Difficulty
import com.sibaqalmaalumat.app.domain.model.Question
import com.sibaqalmaalumat.app.domain.model.QuestionType
import com.sibaqalmaalumat.app.domain.model.League
import com.sibaqalmaalumat.app.domain.scoring.Scoring
import com.sibaqalmaalumat.app.domain.selection.Mulberry32
import com.sibaqalmaalumat.app.domain.selection.QuestionSelection
import com.sibaqalmaalumat.app.domain.usecase.AsyncRules
import com.sibaqalmaalumat.app.domain.usecase.BotEngine
import com.sibaqalmaalumat.app.domain.usecase.CampaignRules
import com.sibaqalmaalumat.app.domain.usecase.DiscoverRules
import com.sibaqalmaalumat.app.domain.usecase.EloGuard
import com.sibaqalmaalumat.app.domain.usecase.EloQueue
import com.sibaqalmaalumat.app.domain.usecase.GhostLink
import com.sibaqalmaalumat.app.domain.usecase.LiveResultRules
import com.sibaqalmaalumat.app.domain.usecase.PowerInventory
import com.sibaqalmaalumat.app.domain.usecase.RoomRules
import com.sibaqalmaalumat.app.domain.usecase.SeenQuestionsRules
import com.sibaqalmaalumat.app.domain.usecase.StreakRules
import com.sibaqalmaalumat.app.domain.usecase.TournamentRules
import com.sibaqalmaalumat.app.domain.usecase.UpdateCheck
import com.sibaqalmaalumat.app.domain.usecase.WeeklyLeague
import com.sibaqalmaalumat.app.domain.model.Power
import java.time.Instant
import java.time.LocalDate
import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Round-1 domain audit (package A): every fixed defect gets a regression
 * test here, grouped by the rule it pins.
 */
class Round1DomainAuditTest {

    private fun question(difficulty: Difficulty) = Question(
        id = 1, category = "القرآن", difficulty = difficulty, type = QuestionType.MCQ,
        questionText = "سؤال؟", options = listOf("أ", "ب"), correctIndex = 0,
        correctOrder = null, explanation = "", source = "",
        enQuestion = null, enOptions = null, enExplanation = null, hifzType = null,
    )

    // ---- Bot difficulty levels: the choice must change strength ----

    @Test fun `bot levels escalate in accuracy at every question difficulty`() {
        for (difficulty in Difficulty.entries) {
            val siraj = BotEngine.accuracyFor(difficulty, Bot.SIRAJ)
            val hafiz = BotEngine.accuracyFor(difficulty, Bot.HAFIZ)
            val qari = BotEngine.accuracyFor(difficulty, Bot.QARI)
            assertTrue("$difficulty: $siraj < $hafiz < $qari", siraj < hafiz && hafiz < qari)
        }
        // سراج keeps the original SPEC numbers.
        assertEquals(0.85, BotEngine.accuracyFor(Difficulty.EASY, Bot.SIRAJ), 0.0)
        assertEquals(0.65, BotEngine.accuracyFor(Difficulty.MEDIUM, Bot.SIRAJ), 0.0)
        assertEquals(0.45, BotEngine.accuracyFor(Difficulty.HARD, Bot.SIRAJ), 0.0)
        assertEquals(0.65, BotEngine.accuracyFor(Difficulty.HARD, Bot.QARI), 0.0)
    }

    @Test fun `bot levels escalate in speed and stay in range`() {
        assertTrue(BotEngine.delayRangeMs(Bot.QARI).last < BotEngine.delayRangeMs(Bot.SIRAJ).last)
        assertTrue(BotEngine.delayRangeMs(Bot.HAFIZ).first < BotEngine.delayRangeMs(Bot.SIRAJ).first)
        for (bot in Bot.entries) {
            val rng = Mulberry32(7)
            repeat(200) {
                assertTrue(BotEngine.answerDelayMs(rng, bot) in BotEngine.delayRangeMs(bot))
            }
        }
    }

    @Test fun `harder bot answers more questions correctly over many draws`() {
        val hard = question(Difficulty.HARD)
        fun correctCount(bot: Bot): Int {
            val rng = Mulberry32(99)
            return (1..2000).count { BotEngine.answersCorrectly(hard, rng, bot) }
        }
        assertTrue(correctCount(Bot.QARI) > correctCount(Bot.HAFIZ))
        assertTrue(correctCount(Bot.HAFIZ) > correctCount(Bot.SIRAJ))
    }

    // ---- League promotion: thresholds promote to the NEXT league ----

    @Test fun `league promotion is not one league low and champion is reachable`() {
        assertEquals(League.IRON, League.forPoints(0))
        assertEquals(League.IRON, League.forPoints(99))
        assertEquals(League.BRONZE, League.forPoints(100))
        assertEquals(League.SILVER, League.forPoints(140))
        assertEquals(League.GOLD, League.forPoints(180))
        assertEquals(League.PLATINUM, League.forPoints(220))
        assertEquals(League.DIAMOND, League.forPoints(260))
        assertEquals(League.MASTER, League.forPoints(320))
        assertEquals(League.MASTER, League.forPoints(399))
        assertEquals(League.CHAMPION, League.forPoints(400))
        assertEquals(League.CHAMPION, League.forPoints(10_000))
        assertEquals(League.IRON, League.forPoints(-50))
    }

    // ---- Mulberry32: same seed, same sequence as the web app ----

    @Test fun `mulberry32 matches the web implementation exactly`() {
        // Reference values from app.js mulberry32 (full 32-bit / 2^32).
        val rng = Mulberry32(42)
        assertEquals(0.6011037519201636, rng.nextDouble(), 0.0)
        assertEquals(0.44829055899754167, rng.nextDouble(), 0.0)
        assertEquals(0.8524657934904099, rng.nextDouble(), 0.0)
        assertEquals(0.26642920868471265, Mulberry32(0).nextDouble(), 0.0)
    }

    // ---- Kids selection: the kids constraint is never dropped ----

    @Test fun `kids training never falls back to hard questions`() {
        fun q(id: Int, category: String, difficulty: Difficulty, len: Int) = Question(
            id = id, category = category, difficulty = difficulty, type = QuestionType.MCQ,
            questionText = "س".repeat(len), options = listOf("أ", "ب"), correctIndex = 0,
            correctOrder = null, explanation = "", source = "",
            enQuestion = null, enOptions = null, enExplanation = null, hifzType = null,
        )
        val bank = listOf(
            q(1, "الفقه", Difficulty.EASY, 10),
            q(2, "الفقه", Difficulty.HARD, 200),
            q(3, "القرآن", Difficulty.EASY, 10),
            q(4, "القرآن", Difficulty.EASY, 10),
            q(5, "القرآن", Difficulty.HARD, 200),
        )
        // الفقه has one kids question; a 3-question kids race fills from
        // other categories' kids questions, never from hard ones.
        val picked = QuestionSelection.trainingQuestions(
            bank, count = 3, seed = 5, category = "الفقه", kidsMode = true,
        )
        assertEquals(3, picked.size)
        assertTrue(picked.all { QuestionSelection.kidsFilter(it) })
        assertEquals(1, picked.first().id)
        // A category with no kids questions at all still stays kids-only.
        val noKidsInCategory = QuestionSelection.trainingQuestions(
            bank, count = 2, seed = 5, category = "التاريخ", kidsMode = true,
        )
        assertTrue(noKidsInCategory.all { QuestionSelection.kidsFilter(it) })
        assertTrue(QuestionSelection.trainingQuestions(bank, 0, seed = 5).isEmpty())
        assertTrue(QuestionSelection.onlineQuestions(bank, 0, "ABC123").isEmpty())
    }

    // ---- English completeness ----

    @Test fun `partial english translation counts as untranslated`() {
        val base = question(Difficulty.EASY)
        val blank = base.copy(enQuestion = "  ", enOptions = listOf("a", "b"))
        assertFalse(blank.hasEnglish)
        assertEquals(base.questionText, blank.displayQuestion(english = true))
        val shortOptions = base.copy(enQuestion = "Q?", enOptions = listOf("a"))
        assertFalse(shortOptions.hasEnglish)
        assertEquals(base.options, shortOptions.displayOptions(english = true))
        val complete = base.copy(enQuestion = "Q?", enOptions = listOf("a", "b"))
        assertTrue(complete.hasEnglish)
        assertEquals("Q?", complete.displayQuestion(english = true))
    }

    // ---- Scoring guards ----

    @Test fun `scoring clamps impossible inputs instead of rewarding them`() {
        assertEquals(3, Scoring.campaignStars(correct = 99, total = 10, passThreshold = 0.8))
        assertFalse(Scoring.campaignPassed(correct = 10, total = 10, passThreshold = Double.NaN))
        assertEquals(0, Scoring.campaignStars(correct = 10, total = 10, passThreshold = 1.5))
        assertEquals(1200, Scoring.eloAfterMatch(1200, 1200, Double.NaN)) // NaN counts as a draw
        assertEquals(1216, Scoring.eloAfterMatch(1200, 1200, 5.0))
    }

    // ---- Update check: no self-update loop ----

    @Test fun `current version matches the shipped version and is not offered to itself`() {
        // CURRENT_VERSION is BuildConfig.VERSION_NAME, so it tracks the
        // shipped version automatically; never hard-code a release here
        // or every version bump breaks this test (v1.0.35/36 did).
        assertEquals(
            com.sibaqalmaalumat.app.BuildConfig.VERSION_NAME,
            UpdateCheck.CURRENT_VERSION,
        )
        assertFalse(
            UpdateCheck.isUpdateAvailable(
                UpdateCheck.CURRENT_VERSION, UpdateCheck.CURRENT_VERSION,
            ),
        )
        assertTrue(UpdateCheck.isUpdateAvailable("99.0.0", UpdateCheck.CURRENT_VERSION))
        assertTrue(UpdateCheck.compareVersions("1.0.7-beta", "1.0.5") > 0)
        assertFalse(
            UpdateCheck.isTrustedApkUrl(
                "https://github.com/Ali-awwww/sibaq-al-maalumat/releases/download/v1.0.8%2f..%2fapp.apk",
            ),
        )
    }

    // ---- Live result / Elo guard ----

    @Test fun `expired wait with a tie finishes instead of sudden death`() {
        assertEquals(
            LiveResultRules.Decision.FINISH,
            LiveResultRules.decide(80, 80, 9, 8, 0, spareAvailable = true, waitExpired = true),
        )
        // Both answered and tied: sudden death still starts.
        assertEquals(
            LiveResultRules.Decision.NEXT_TIEBREAK,
            LiveResultRules.decide(80, 80, 9, 9, 0, spareAvailable = true, waitExpired = true),
        )
    }

    @Test fun `elo guard accepts a slow honest race`() {
        // 10 questions, answering at 14 s of 15 + 3 s feedback = 170 s.
        assertTrue(EloGuard.isPlausibleResult(10, 15, score = 80, durationSeconds = 170))
        // 13 questions (incl. tiebreaks) x 18 s + one extra-time grant
        // (+8) + opponent wait 30 s = 272 s.
        assertEquals(272L, EloGuard.maxDurationSeconds(10, 15))
    }

    @Test fun `elo queue decode dedupes and drops blank ids`() {
        val json = EloQueue.toJson(
            listOf(
                EloQueue.Entry("m1", "w1", 0, 1000L),
                EloQueue.Entry("m1", "w1", 0, 1000L),
                EloQueue.Entry("", "w2", 0, 1000L),
            ),
        )
        assertEquals(listOf("m1"), EloQueue.fromJson(json).map { it.matchId })
    }

    // ---- Async / ghost ----

    @Test fun `cancelled async match is never my turn`() {
        assertFalse(AsyncRules.isMyTurn(false, "cancelled", expired = false))
        assertFalse(AsyncRules.isMyTurn(false, "unknown-status", expired = false))
        assertTrue(AsyncRules.isMyTurn(false, "playing", expired = false))
    }

    @Test fun `ghost link rejects impossible scores and repeated questions`() {
        fun link(raw: String): String =
            Base64.getUrlEncoder().withoutPadding().encodeToString(raw.toByteArray())
        assertEquals(null, GhostLink.decode(link("v2|m1|أحمد|1,2,3|9999")))
        assertEquals(null, GhostLink.decode(link("v2|m1|أحمد|1,1,2|20")))
        assertEquals(null, GhostLink.decode(link("v2|m1|أحمد|1,-2,3|20")))
        assertEquals(20, GhostLink.decode(link("v2|m1|أحمد|1,2,3|20"))?.ghostScore)
    }

    // ---- Streak / powers / discover / seen ----

    @Test fun `clock moved back does not re-grant the daily gift`() {
        val today = LocalDate.of(2026, 12, 14)
        assertFalse(StreakRules.giftAvailable(today.plusDays(1), today))
        assertFalse(StreakRules.dailyAvailable(today.plusDays(1), today))
        assertTrue(StreakRules.giftAvailable(today.minusDays(1), today))
    }

    @Test fun `power inventory never goes negative`() {
        val inv = PowerInventory.add(emptyMap(), Power.SKIP, amount = -3)
        assertEquals(0, PowerInventory.count(inv, Power.SKIP))
    }

    @Test fun `discover ignores non-positive counts and bad limits`() {
        assertEquals(
            listOf("القرآن" to 3),
            DiscoverRules.topCategories("القرآن=3,الفقه=0,التاريخ=-2", limit = 3),
        )
        assertTrue(DiscoverRules.topCategories("القرآن=3", limit = 0).isEmpty())
        assertEquals("القرآن=3", DiscoverRules.recordPlay("القرآن=3", ""))
    }

    @Test fun `seen questions decode is distinct and positive`() {
        assertEquals(listOf(1, 2), SeenQuestionsRules.decode("1,1,-3,2,0"))
        assertTrue(SeenQuestionsRules.mergeRecent(listOf(1), listOf(2), cap = 0).isEmpty())
        assertEquals(1, SeenQuestionsRules.newQuestionsCount(listOf(1, 1, 2), listOf(2)))
    }

    // ---- Campaign / tournament / rooms / week id ----

    @Test fun `campaign level clamps instead of throwing`() {
        assertEquals(5, CampaignRules.questionCountForLevel(0))
        assertEquals(10, CampaignRules.questionCountForLevel(51))
        assertEquals(50, CampaignRules.nextLevel(51))
        assertEquals(2, CampaignRules.nextLevel(0))
    }

    @Test fun `finished tournament cannot advance again`() {
        val lost = TournamentRules.afterRound(TournamentRules.start(), won = false)
        assertTrue(lost.over)
        assertEquals(lost, TournamentRules.afterRound(lost, won = true))
    }

    @Test fun `room codes are ascii and live window boundary matches matchmaking`() {
        assertFalse(RoomRules.isValidRoomCode("أبج123"))
        assertTrue(RoomRules.isValidRoomCode("ABC123"))
        assertFalse(RoomRules.isValidTeacherCode("١٢٣٤٥"))
        val now = Instant.parse("2026-12-14T10:00:00Z")
        assertFalse(RoomRules.isLiveRoom(now.minusSeconds(90), now))
        assertTrue(RoomRules.isLiveRoom(now.minusSeconds(89), now))
    }

    @Test fun `week id digits do not depend on phone language`() {
        val previous = java.util.Locale.getDefault()
        try {
            java.util.Locale.setDefault(java.util.Locale.forLanguageTag("ar-EG"))
            assertEquals("2026-W50", WeeklyLeague.weekIdFor(LocalDate.of(2026, 12, 12)))
        } finally {
            java.util.Locale.setDefault(previous)
        }
    }
}

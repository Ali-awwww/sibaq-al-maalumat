package com.sibaqalmaalumat.app

import com.sibaqalmaalumat.app.domain.model.RaceMode
import com.sibaqalmaalumat.app.domain.scoring.Scoring
import org.junit.Assert.assertEquals
import org.junit.Test

class ScoringTest {

    @Test fun `correct before bot is 10`() {
        assertEquals(10, Scoring.pointsForAnswer(correct = true, beforeBot = true))
    }

    @Test fun `correct after bot is 5`() {
        assertEquals(5, Scoring.pointsForAnswer(correct = true, beforeBot = false))
    }

    @Test fun `wrong answer is 0`() {
        assertEquals(0, Scoring.pointsForAnswer(correct = false, beforeBot = true))
        assertEquals(0, Scoring.pointsForAnswer(correct = false, beforeBot = false))
    }

    @Test fun `doubled correct before bot is 20`() {
        assertEquals(20, Scoring.pointsForAnswer(correct = true, beforeBot = true, doubled = true))
    }

    @Test fun `doubled correct after bot is 10`() {
        assertEquals(10, Scoring.pointsForAnswer(correct = true, beforeBot = false, doubled = true))
    }

    @Test fun `async first half is 10 second half is 5`() {
        assertEquals(10, Scoring.pointsForAsyncAnswer(correct = true, answeredInFirstHalf = true))
        assertEquals(5, Scoring.pointsForAsyncAnswer(correct = true, answeredInFirstHalf = false))
        assertEquals(0, Scoring.pointsForAsyncAnswer(correct = false, answeredInFirstHalf = true))
    }

    @Test fun `team battle ally points are 3 on correct`() {
        assertEquals(3, Scoring.allyPointsForAnswer(true))
        assertEquals(0, Scoring.allyPointsForAnswer(false))
    }

    @Test fun `xp for training win is points plus 15`() {
        assertEquals(115, Scoring.xpForRace(RaceMode.TRAINING, 100, won = true))
        assertEquals(105, Scoring.xpForRace(RaceMode.TRAINING, 100, won = false))
    }

    @Test fun `xp for campaign pass includes stars`() {
        // 80 points, passed with 2 stars: 80 + 30 + 20 = 130
        assertEquals(130, Scoring.xpForRace(RaceMode.CAMPAIGN, 80, won = true, stars = 2, passed = true))
        assertEquals(88, Scoring.xpForRace(RaceMode.CAMPAIGN, 80, won = false, passed = false))
    }

    @Test fun `xp for hifz pass is points plus 25`() {
        assertEquals(125, Scoring.xpForRace(RaceMode.HIFZ, 100, won = true, passed = true))
        assertEquals(108, Scoring.xpForRace(RaceMode.HIFZ, 100, won = false, passed = false))
    }

    @Test fun `level is floor xp over 250 plus 1`() {
        assertEquals(1, Scoring.levelForXp(0))
        assertEquals(1, Scoring.levelForXp(249))
        assertEquals(2, Scoring.levelForXp(250))
        assertEquals(3, Scoring.levelForXp(500))
        assertEquals(9, Scoring.levelForXp(2000))
    }

    @Test fun `xp in level and to next level`() {
        assertEquals(120, Scoring.xpInLevel(370))
        assertEquals(130, Scoring.xpToNextLevel(370))
        assertEquals(0, Scoring.xpInLevel(500))
        assertEquals(250, Scoring.xpToNextLevel(500))
    }

    @Test fun `campaign stars 3 for perfect 2 for 80 percent 1 for pass 0 for fail`() {
        assertEquals(3, Scoring.campaignStars(correct = 5, total = 5, passThreshold = 0.60))
        assertEquals(2, Scoring.campaignStars(correct = 8, total = 10, passThreshold = 0.80))
        assertEquals(1, Scoring.campaignStars(correct = 6, total = 10, passThreshold = 0.60))
        assertEquals(0, Scoring.campaignStars(correct = 5, total = 10, passThreshold = 0.60))
    }

    @Test fun `campaign pass needs ceil of threshold`() {
        // 5 questions at 60%: need 3. 10 at 80%: need 8.
        assertEquals(true, Scoring.campaignPassed(3, 5, 0.60))
        assertEquals(false, Scoring.campaignPassed(2, 5, 0.60))
        assertEquals(true, Scoring.campaignPassed(8, 10, 0.80))
        assertEquals(false, Scoring.campaignPassed(7, 10, 0.80))
    }

    @Test fun `hifz pass is 60 percent accuracy`() {
        assertEquals(true, Scoring.hifzPassed(6, 10))
        assertEquals(false, Scoring.hifzPassed(5, 10))
    }

    @Test fun `elo equal players winner gains 16`() {
        // E = 0.5, S = 1 -> 1200 + 32 * 0.5 = 1216
        assertEquals(1216, Scoring.eloAfterMatch(1200, 1200, 1.0))
        assertEquals(1184, Scoring.eloAfterMatch(1200, 1200, 0.0))
        assertEquals(1200, Scoring.eloAfterMatch(1200, 1200, 0.5))
    }

    @Test fun `elo underdog gains more than favourite`() {
        // 1000 vs 1400: E = 1/(1+10^1) = 0.0909; win -> 1000 + 32*0.909 = 1029
        assertEquals(1029, Scoring.eloAfterMatch(1000, 1400, 1.0))
        // favourite win: 1400 + 32*(1-0.909) = 1403
        assertEquals(1403, Scoring.eloAfterMatch(1400, 1000, 1.0))
    }

    @Test fun `async winner is higher points then lower time`() {
        assertEquals(0, Scoring.asyncWinner(80, 90000, 70, 60000))
        assertEquals(1, Scoring.asyncWinner(70, 60000, 80, 90000))
        assertEquals(0, Scoring.asyncWinner(80, 60000, 80, 90000))
        assertEquals(1, Scoring.asyncWinner(80, 90000, 80, 60000))
    }
}

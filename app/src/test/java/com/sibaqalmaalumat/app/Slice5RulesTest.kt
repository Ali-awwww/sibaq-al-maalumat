package com.sibaqalmaalumat.app

import com.sibaqalmaalumat.app.domain.model.Bot
import com.sibaqalmaalumat.app.domain.model.Power
import com.sibaqalmaalumat.app.domain.usecase.PowerInventory
import com.sibaqalmaalumat.app.domain.usecase.QuestRules
import com.sibaqalmaalumat.app.domain.usecase.TournamentRules
import com.sibaqalmaalumat.app.domain.usecase.WheelRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Slice 5 rules (SPEC §4.7, §3.14): tournament, daily quests, wheel. */
class Slice5RulesTest {

    // ---- Tournament ----

    @Test fun `tournament has exactly 3 rounds in order siraj hafiz qari`() {
        assertEquals(listOf(Bot.SIRAJ, Bot.HAFIZ, Bot.QARI), TournamentRules.roundOpponents())
        assertEquals(3, TournamentRules.ROUND_COUNT)
    }

    @Test fun `winning round 1 advances to round 2`() {
        val t = TournamentRules.start()
        val next = TournamentRules.afterRound(t, won = true)
        assertEquals(2, next.round)
        assertFalse(next.over)
        assertEquals(Bot.HAFIZ, next.opponent)
    }

    @Test fun `losing any round ends the tournament without the title`() {
        val t = TournamentRules.start()
        val after = TournamentRules.afterRound(t, won = false)
        assertTrue(after.over)
        assertFalse(after.champion)
    }

    @Test fun `winning all 3 rounds crowns the champion with 100 XP`() {
        var t = TournamentRules.start()
        t = TournamentRules.afterRound(t, won = true)
        t = TournamentRules.afterRound(t, won = true)
        t = TournamentRules.afterRound(t, won = true)
        assertTrue(t.over)
        assertTrue(t.champion)
        assertEquals(100, TournamentRules.championBonusXp)
    }

    @Test fun `losing round 3 ends without champion`() {
        var t = TournamentRules.start()
        t = TournamentRules.afterRound(t, won = true)
        t = TournamentRules.afterRound(t, won = true)
        t = TournamentRules.afterRound(t, won = false)
        assertTrue(t.over)
        assertFalse(t.champion)
    }

    // ---- Quests ----

    @Test fun `three fixed quests with the spec rewards`() {
        val quests = QuestRules.quests()
        assertEquals(3, quests.size)
        assertEquals(30, quests.first { it.id == "play-race" }.rewardXp)
        assertEquals(50, quests.first { it.id == "correct-10" }.rewardXp)
        assertEquals(60, quests.first { it.id == "daily" }.rewardXp)
    }

    @Test fun `quest progress counts races and correct answers`() {
        val progress = QuestRules.progressForDay(racesPlayed = 1, correctAnswers = 10, dailyDone = false)
        assertTrue(progress["play-race"] == true)
        assertTrue(progress["correct-10"] == true)
        assertFalse(progress["daily"] == true)
    }

    @Test fun `streak bonus is 15 times min 7 streak days`() {
        assertEquals(15, QuestRules.streakBonusXp(1))
        assertEquals(105, QuestRules.streakBonusXp(7))
        assertEquals(105, QuestRules.streakBonusXp(30))
        assertEquals(0, QuestRules.streakBonusXp(0))
    }

    // ---- Wheel ----

    @Test fun `wheel has 6 segments`() {
        assertEquals(6, WheelRules.segments().size)
    }

    @Test fun `wheel spin is deterministic per seed`() {
        val first = WheelRules.spin(seed = 42)
        val second = WheelRules.spin(seed = 42)
        assertEquals(first, second)
    }

    @Test fun `wheel segments cover xp and powers`() {
        val segments = WheelRules.segments()
        assertTrue(segments.any { it.xp == 25 })
        assertTrue(segments.any { it.xp == 50 })
        assertTrue(segments.any { it.xp == 100 })
        assertTrue(segments.any { it.power == Power.SKIP })
        assertTrue(segments.any { it.power == Power.REMOVE_TWO })
        assertTrue(segments.any { it.power == Power.EXTRA_TIME })
    }

    @Test fun `wheel grants at most one power or some xp`() {
        val segment = WheelRules.spin(seed = 7)
        assertTrue((segment.xp > 0) xor (segment.power != null))
    }

    @Test fun `wheel power segment at full inventory pays xp fallback instead of nothing`() {
        val segment = WheelRules.segments().first { it.power == Power.SKIP }
        val outcome = WheelRules.resolve(segment, heldCount = PowerInventory.MAX_PER_KIND)
        assertFalse(outcome.powerGranted)
        assertEquals(WheelRules.FULL_POWER_FALLBACK_XP, outcome.xpGranted)
        assertTrue(outcome.messageAr.contains("ممتلئة"))
        assertTrue(outcome.messageAr.contains(WheelRules.FULL_POWER_FALLBACK_XP.toString()))
    }

    @Test fun `wheel power segment below cap grants the power`() {
        val segment = WheelRules.segments().first { it.power == Power.EXTRA_TIME }
        val outcome = WheelRules.resolve(segment, heldCount = PowerInventory.MAX_PER_KIND - 1)
        assertTrue(outcome.powerGranted)
        assertEquals(0, outcome.xpGranted)
        assertEquals(segment.labelAr, outcome.messageAr)
    }

    @Test fun `wheel xp segment grants its xp regardless of inventory`() {
        val segment = WheelRules.segments().first { it.xp == 100 }
        val outcome = WheelRules.resolve(segment, heldCount = PowerInventory.MAX_PER_KIND)
        assertFalse(outcome.powerGranted)
        assertEquals(100, outcome.xpGranted)
    }

    @Test fun `power inventory reports zero granted at the cap`() {
        val full = mapOf(Power.SKIP to PowerInventory.MAX_PER_KIND)
        assertEquals(0, PowerInventory.granted(full, Power.SKIP))
        val almost = mapOf(Power.SKIP to PowerInventory.MAX_PER_KIND - 1)
        assertEquals(1, PowerInventory.granted(almost, Power.SKIP))
        assertEquals(1, PowerInventory.granted(emptyMap(), Power.SKIP))
    }
}

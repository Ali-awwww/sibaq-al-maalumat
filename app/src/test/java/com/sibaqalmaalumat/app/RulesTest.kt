package com.sibaqalmaalumat.app

import com.sibaqalmaalumat.app.domain.model.Power
import com.sibaqalmaalumat.app.domain.usecase.CampaignRules
import com.sibaqalmaalumat.app.domain.usecase.PowerInventory
import com.sibaqalmaalumat.app.domain.usecase.RoomRules
import com.sibaqalmaalumat.app.domain.usecase.StreakRules
import com.sibaqalmaalumat.app.domain.usecase.WeeklyLeague
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.Instant
import java.time.LocalDate

class RulesTest {

    // ---- Campaign ----

    @Test fun `chapter 1 is easy 5 questions 60 percent`() {
        assertEquals(5, CampaignRules.questionCountForLevel(1))
        assertEquals(0.60, CampaignRules.passThresholdForLevel(10), 0.0)
        assertEquals(3, CampaignRules.neededToPass(1))
    }

    @Test fun `chapter 2 is 6 questions 65 percent`() {
        assertEquals(6, CampaignRules.questionCountForLevel(11))
        assertEquals(0.65, CampaignRules.passThresholdForLevel(20), 0.0)
        assertEquals(4, CampaignRules.neededToPass(11)) // ceil(6*0.65)=4
    }

    // Round 2: chapters 3-5 are medium/hard under the difficulty timer
    // (10 s / 5 s instead of a fixed 15 s), so each needs one fewer
    // correct answer to pass than the original 0.70 / 0.75 / 0.80.
    @Test fun `chapter 3 is medium 7 questions 57 percent`() {
        assertEquals(7, CampaignRules.questionCountForLevel(21))
        assertEquals(0.57, CampaignRules.passThresholdForLevel(30), 0.0)
        assertEquals(4, CampaignRules.neededToPass(21)) // ceil(7*0.57)=4, was 5
    }

    @Test fun `chapter 4 is 8 questions 62_5 percent`() {
        assertEquals(8, CampaignRules.questionCountForLevel(31))
        assertEquals(0.625, CampaignRules.passThresholdForLevel(40), 0.0)
        assertEquals(5, CampaignRules.neededToPass(31)) // was 6
    }

    @Test fun `chapter 5 is hard 10 questions 70 percent`() {
        assertEquals(10, CampaignRules.questionCountForLevel(41))
        assertEquals(0.70, CampaignRules.passThresholdForLevel(50), 0.0)
        assertEquals(7, CampaignRules.neededToPass(50)) // was 8
    }

    @Test fun `level seed is level times 977 plus 131`() {
        assertEquals(1 * 977 + 131, CampaignRules.levelSeed(1))
        assertEquals(50 * 977 + 131, CampaignRules.levelSeed(50))
    }

    @Test fun `campaign stars follow pass thresholds per chapter`() {
        assertEquals(3, CampaignRules.stars(5, 1))
        assertEquals(2, CampaignRules.stars(4, 1)) // 4/5 = 80%
        assertEquals(1, CampaignRules.stars(3, 1)) // pass at 60%
        assertEquals(0, CampaignRules.stars(2, 1))
        assertEquals(3, CampaignRules.stars(10, 50))
        assertEquals(2, CampaignRules.stars(8, 50)) // 8/10 = 80%
        assertEquals(1, CampaignRules.stars(7, 50)) // pass at the calibrated 70%
        assertEquals(0, CampaignRules.stars(6, 50))
    }

    @Test fun `next level caps at 50`() {
        assertEquals(2, CampaignRules.nextLevel(1))
        assertEquals(50, CampaignRules.nextLevel(50))
    }

    // ---- Streak ----

    @Test fun `streak grows on consecutive days`() {
        val today = LocalDate.of(2026, 12, 11)
        assertEquals(4, StreakRules.streakAfterOpen(LocalDate.of(2026, 12, 10), today, 3))
    }

    @Test fun `streak resets after a missed day`() {
        val today = LocalDate.of(2026, 12, 11)
        assertEquals(1, StreakRules.streakAfterOpen(LocalDate.of(2026, 12, 9), today, 5))
    }

    @Test fun `streak unchanged when opening twice the same day`() {
        val today = LocalDate.of(2026, 12, 11)
        assertEquals(3, StreakRules.streakAfterOpen(today, today, 3))
    }

    @Test fun `first open starts streak at 1`() {
        assertEquals(1, StreakRules.streakAfterOpen(null, LocalDate.of(2026, 12, 11), 0))
    }

    @Test fun `daily gift is available once per day`() {
        val today = LocalDate.of(2026, 12, 11)
        assertTrue(StreakRules.giftAvailable(null, today))
        assertTrue(StreakRules.giftAvailable(LocalDate.of(2026, 12, 10), today))
        assertFalse(StreakRules.giftAvailable(today, today))
    }

    // ---- Room windows ----

    @Test fun `room throttle allows one room per two minutes`() {
        val now = Instant.parse("2026-12-11T10:00:00Z")
        assertTrue(RoomRules.canCreateRoom(null, now))
        assertFalse(RoomRules.canCreateRoom(now.minusSeconds(60), now))
        assertTrue(RoomRules.canCreateRoom(now.minusSeconds(120), now))
        assertEquals(Duration.ofSeconds(60), RoomRules.throttleRemaining(now.minusSeconds(60), now))
        assertEquals(Duration.ZERO, RoomRules.throttleRemaining(now.minusSeconds(180), now))
    }

    @Test fun `live room window is 90 seconds and max age is 10 minutes`() {
        val now = Instant.parse("2026-12-11T10:00:00Z")
        assertTrue(RoomRules.isLiveRoom(now.minusSeconds(89), now))
        assertFalse(RoomRules.isLiveRoom(now.minusSeconds(91), now))
        assertFalse(RoomRules.isRoomExpired(now.minusSeconds(599), now))
        assertTrue(RoomRules.isRoomExpired(now.minusSeconds(601), now))
    }

    @Test fun `async expiry is 48 hours and stale live match is 30 minutes`() {
        val now = Instant.parse("2026-12-11T10:00:00Z")
        assertFalse(RoomRules.isAsyncExpired(now.minus(Duration.ofHours(47)), now))
        assertTrue(RoomRules.isAsyncExpired(now.minus(Duration.ofHours(49)), now))
        assertFalse(RoomRules.isLiveMatchStale(now.minus(Duration.ofMinutes(29)), now))
        assertTrue(RoomRules.isLiveMatchStale(now.minus(Duration.ofMinutes(31)), now))
    }

    @Test fun `room code is 6 alphanumerics and teacher code is 5 digits`() {
        assertTrue(RoomRules.isValidRoomCode("ABC123"))
        assertFalse(RoomRules.isValidRoomCode("ABC12"))
        assertFalse(RoomRules.isValidRoomCode("ABC1234"))
        assertFalse(RoomRules.isValidRoomCode("ABC 12"))
        assertTrue(RoomRules.isValidTeacherCode("12345"))
        assertFalse(RoomRules.isValidTeacherCode("1234"))
        assertFalse(RoomRules.isValidTeacherCode("1234A"))
    }

    @Test fun `tiebreak is capped at 3 rounds`() {
        assertEquals(3, RoomRules.MAX_TIEBREAK_ROUNDS)
    }

    // ---- Powers ----

    @Test fun `power inventory caps at 5 per kind`() {
        var inv = emptyMap<Power, Int>()
        repeat(7) { inv = PowerInventory.add(inv, Power.SKIP) }
        assertEquals(5, PowerInventory.count(inv, Power.SKIP))
    }

    @Test fun `using a power consumes one and fails when empty`() {
        var inv = PowerInventory.add(emptyMap(), Power.REMOVE_TWO, 2)
        inv = PowerInventory.use(inv, Power.REMOVE_TWO)!!
        assertEquals(1, PowerInventory.count(inv, Power.REMOVE_TWO))
        inv = PowerInventory.use(inv, Power.REMOVE_TWO)!!
        assertEquals(0, PowerInventory.count(inv, Power.REMOVE_TWO))
        assertNull(PowerInventory.use(inv, Power.REMOVE_TWO))
    }

    // ---- Weekly league ----

    @Test fun `weekly league tiers follow thresholds`() {
        assertEquals(WeeklyLeague.Tier.NONE, WeeklyLeague.tierForWeeklyPoints(0))
        assertEquals(WeeklyLeague.Tier.NONE, WeeklyLeague.tierForWeeklyPoints(99))
        assertEquals(WeeklyLeague.Tier.BRONZE, WeeklyLeague.tierForWeeklyPoints(100))
        assertEquals(WeeklyLeague.Tier.SILVER, WeeklyLeague.tierForWeeklyPoints(250))
        assertEquals(WeeklyLeague.Tier.GOLD, WeeklyLeague.tierForWeeklyPoints(500))
    }
}

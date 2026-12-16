package com.sibaqalmaalumat.app

import com.sibaqalmaalumat.app.domain.usecase.DiscoverRules
import com.sibaqalmaalumat.app.domain.usecase.ReminderRules
import com.sibaqalmaalumat.app.domain.usecase.UpdateCheck
import com.sibaqalmaalumat.app.domain.usecase.WeeklyLeague
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/**
 * Slice 8 rules (SPEC §2.8 weekly league, §2.4-15 discover, §4.14
 * reminders + update check). Written red first.
 */
class Slice8RulesTest {

    // ---- Weekly league tiers (SPEC §2.8; thresholds are the builder's choice) ----

    @Test fun `weekly tier thresholds are bronze 100 silver 250 gold 500`() {
        assertEquals(WeeklyLeague.Tier.NONE, WeeklyLeague.tierForWeeklyPoints(0))
        assertEquals(WeeklyLeague.Tier.NONE, WeeklyLeague.tierForWeeklyPoints(99))
        assertEquals(WeeklyLeague.Tier.BRONZE, WeeklyLeague.tierForWeeklyPoints(100))
        assertEquals(WeeklyLeague.Tier.SILVER, WeeklyLeague.tierForWeeklyPoints(250))
        assertEquals(WeeklyLeague.Tier.GOLD, WeeklyLeague.tierForWeeklyPoints(500))
        assertEquals(WeeklyLeague.Tier.GOLD, WeeklyLeague.tierForWeeklyPoints(9999))
    }

    @Test fun `week id is the ISO Monday-Sunday week`() {
        // 2026-12-12 is a Saturday; 2026-12-14 is the next Monday.
        assertEquals("2026-W50", WeeklyLeague.weekIdFor(LocalDate.of(2026, 12, 12)))
        assertEquals("2026-W50", WeeklyLeague.weekIdFor(LocalDate.of(2026, 12, 13)))
        assertEquals("2026-W51", WeeklyLeague.weekIdFor(LocalDate.of(2026, 12, 14)))
        assertEquals("2026-W50", WeeklyLeague.weekIdFor(LocalDate.of(2026, 12, 7)))
    }

    // ---- Version comparison (ported from repo-web/update-check.js) ----

    @Test fun `version comparison is numeric part by part`() {
        assertTrue(UpdateCheck.compareVersions("1.5.10", "1.5.9") > 0)
        assertTrue(UpdateCheck.compareVersions("1.5.9", "1.5.10") < 0)
        assertEquals(0, UpdateCheck.compareVersions("1.0.0", "1.0.0"))
        assertEquals(0, UpdateCheck.compareVersions("v1.0.0", "1.0.0"))
        assertTrue(UpdateCheck.compareVersions("2.0.0", "1.9.9") > 0)
        assertTrue(UpdateCheck.compareVersions("1.0.1", "1.0.0") > 0)
        assertTrue(UpdateCheck.compareVersions("1.0", "1.0.0") == 0)
    }

    @Test fun `update is available only for a strictly newer version`() {
        assertTrue(UpdateCheck.isUpdateAvailable(latest = "1.0.1", current = "1.0.0"))
        assertFalse(UpdateCheck.isUpdateAvailable(latest = "1.0.0", current = "1.0.0"))
        assertFalse(UpdateCheck.isUpdateAvailable(latest = "0.9.9", current = "1.0.0"))
        assertFalse(UpdateCheck.isUpdateAvailable(latest = "", current = "1.0.0"))
        assertFalse(UpdateCheck.isUpdateAvailable(latest = null, current = "1.0.0"))
    }

    // ---- Discover: trending categories from local counts (SPEC §2.4-15) ----

    @Test fun `trending categories are the most played first`() {
        val counts = "القرآن=12,السيرة=30,الفقه=5,العقيدة=30"
        val top = DiscoverRules.topCategories(counts, limit = 3)
        assertEquals(listOf("السيرة", "العقيدة", "القرآن"), top.map { it.first })
        assertEquals(listOf(30, 30, 12), top.map { it.second })
        assertEquals(emptyList<Pair<String, Int>>(), DiscoverRules.topCategories("", limit = 3))
        assertEquals(emptyList<Pair<String, Int>>(), DiscoverRules.topCategories(null, limit = 3))
    }

    @Test fun `category counts round-trip through the stored format`() {
        val counts = mapOf("السيرة" to 3, "الفقه" to 1)
        val stored = DiscoverRules.encodeCounts(counts)
        assertEquals(counts, DiscoverRules.decodeCounts(stored))
        assertEquals(mapOf("السيرة" to 4), DiscoverRules.decodeCounts(DiscoverRules.encodeCounts(mapOf("السيرة" to 3))).let {
            it + ("السيرة" to 4)
        })
    }

    // ---- Reminder decisions (SPEC §4.14) ----

    @Test fun `async turn reminder fires only when my turn is pending`() {
        assertTrue(ReminderRules.shouldRemindAsyncTurn(myTurnPending = true, alreadyRemindedToday = false))
        assertFalse(ReminderRules.shouldRemindAsyncTurn(myTurnPending = false, alreadyRemindedToday = false))
        assertFalse(ReminderRules.shouldRemindAsyncTurn(myTurnPending = true, alreadyRemindedToday = true))
    }

    @Test fun `daily reminder fires only when the daily challenge is not done`() {
        assertTrue(ReminderRules.shouldRemindDaily(dailyDone = false, alreadyRemindedToday = false))
        assertFalse(ReminderRules.shouldRemindDaily(dailyDone = true, alreadyRemindedToday = false))
        assertFalse(ReminderRules.shouldRemindDaily(dailyDone = false, alreadyRemindedToday = true))
    }

    @Test fun `streak-at-risk fires only when the streak is alive and today is unplayed`() {
        assertTrue(ReminderRules.shouldRemindStreak(streakDays = 3, playedToday = false, alreadyRemindedToday = false))
        assertFalse(ReminderRules.shouldRemindStreak(streakDays = 0, playedToday = false, alreadyRemindedToday = false))
        assertFalse(ReminderRules.shouldRemindStreak(streakDays = 3, playedToday = true, alreadyRemindedToday = false))
        assertFalse(ReminderRules.shouldRemindStreak(streakDays = 3, playedToday = false, alreadyRemindedToday = true))
    }

    @Test fun `each reminder kind opens its own destination on tap`() {
        assertEquals("async", ReminderRules.destinationFor("async"))
        assertEquals("daily", ReminderRules.destinationFor("daily"))
        assertEquals("home", ReminderRules.destinationFor("streak"))
        assertEquals("home", ReminderRules.destinationFor("unknown"))
    }
}

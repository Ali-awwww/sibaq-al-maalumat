package com.sibaqalmaalumat.app

import com.sibaqalmaalumat.app.domain.model.Achievement
import com.sibaqalmaalumat.app.domain.model.Profile
import com.sibaqalmaalumat.app.domain.scoring.Scoring
import com.sibaqalmaalumat.app.domain.usecase.StreakRules
import com.sibaqalmaalumat.app.domain.usecase.TournamentRules
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

/**
 * Konan defects 2026-12-16 (16:28):
 * 1) Champion XP was granted only with the one-time CHAMPION achievement,
 *    while the UI promises «كسبت X نقطة خبرة» on every tournament win.
 * 2) A device date moving backward (travel/clock fix) collapsed the daily
 *    streak to 1 and rewrote lastOpened to the older date.
 */
class KonanChampionStreak20261216Test {

    @Test fun `second tournament win after owning champion achievement still grants XP`() {
        val championXp = Scoring.tournamentChampionXp(10)
        val first = TournamentRules.applyChampionWin(Profile(xp = 500), championXp)
        assertEquals(500 + championXp, first.xp)
        assertEquals(setOf(Achievement.CHAMPION.id), first.achievements)

        // Second win: achievement already owned — XP must still be granted,
        // and the achievement stays a one-time grant (no duplicate).
        val second = TournamentRules.applyChampionWin(first, championXp)
        assertEquals(500 + 2 * championXp, second.xp)
        assertEquals(setOf(Achievement.CHAMPION.id), second.achievements)
    }

    @Test fun `lastOpened tomorrow keeps streak and stored date`() {
        val today = LocalDate.of(2026, 12, 16)
        val tomorrow = today.plusDays(1)
        // Clock moved back a day: streak unchanged, date never written backward.
        assertEquals(12, StreakRules.streakAfterOpen(tomorrow, today, 12))
        assertEquals(tomorrow, StreakRules.lastOpenedAfterOpen(tomorrow, today))
        // The chain survives: when the real tomorrow arrives it is the same
        // day (unchanged), and the day after grows from the preserved streak.
        assertEquals(12, StreakRules.streakAfterOpen(tomorrow, tomorrow, 12))
        assertEquals(13, StreakRules.streakAfterOpen(tomorrow, tomorrow.plusDays(1), 12))
    }

    @Test fun `lastOpened after open is today for normal and first opens`() {
        val today = LocalDate.of(2026, 12, 16)
        assertEquals(today, StreakRules.lastOpenedAfterOpen(today.minusDays(1), today))
        assertEquals(today, StreakRules.lastOpenedAfterOpen(today, today))
        assertEquals(today, StreakRules.lastOpenedAfterOpen(null, today))
    }
}

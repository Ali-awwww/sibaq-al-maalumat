package com.sibaqalmaalumat.app

import com.sibaqalmaalumat.app.data.local.LegacyMigration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Konan defect at bc62a23af8 (v1.0.29): parseLegacy accepted contradictory,
 * unbounded legacy values and SibaqApp saved them into the profile as-is —
 * wins>0 survived with games=0 (the cap only applied when games>0),
 * bestStreak was never capped by games, and xp/games had no ceiling, so a
 * corrupt xp near Int.MAX would overflow negative on the first XP addition.
 *
 * Fix: wins and bestStreak are capped at games (0 when games is 0), and
 * xp/games get sane ceilings well below Int.MAX.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class KonanLegacyMigrationSanitize20261222Test {

    @Test
    fun contradictoryWinsAndStreakAreCappedByGames() {
        val r = LegacyMigration.parseLegacy(
            mapOf(
                "ilmrace-xp" to 500,
                "ilmrace-games" to 3,
                "ilmrace-wins" to 99,
                "ilmrace-best-streak" to 50,
            ),
        )
        assertTrue(r.migrated)
        assertEquals(3, r.wins)
        assertEquals(3, r.bestStreak)
    }

    @Test
    fun winsAndStreakAreZeroWhenNoGames() {
        val r = LegacyMigration.parseLegacy(
            mapOf(
                "ilmrace-xp" to 500,
                "ilmrace-games" to 0,
                "ilmrace-wins" to 7,
                "ilmrace-best-streak" to 7,
            ),
        )
        assertTrue(r.migrated)
        assertEquals(0, r.wins)
        assertEquals(0, r.bestStreak)
    }

    @Test
    fun hugeXpAndGamesAreCappedBelowOverflow() {
        val r = LegacyMigration.parseLegacy(
            mapOf(
                "sibaq-profile-v1" to
                    """{"xp":${Int.MAX_VALUE},"games":${Int.MAX_VALUE},"wins":${Int.MAX_VALUE},"bestStreak":${Int.MAX_VALUE}}""",
            ),
        )
        assertTrue(r.migrated)
        assertEquals(100_000_000, r.xp)
        assertEquals(1_000_000, r.games)
        assertEquals(1_000_000, r.wins)
        assertEquals(1_000_000, r.bestStreak)
        // First XP addition after migration must not overflow.
        assertTrue(r.xp + 10_000 > r.xp)
    }

    @Test
    fun saneMigrationIsUnchanged() {
        val r = LegacyMigration.parseLegacy(
            mapOf(
                "sibaq-profile-v1" to
                    """{"xp":1234,"games":40,"wins":25,"bestStreak":9,"name":"علي"}""",
            ),
        )
        assertTrue(r.migrated)
        assertEquals(1234, r.xp)
        assertEquals(40, r.games)
        assertEquals(25, r.wins)
        assertEquals(9, r.bestStreak)
        assertEquals("علي", r.name)
    }
}

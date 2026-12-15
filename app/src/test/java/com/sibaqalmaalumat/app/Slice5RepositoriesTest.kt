package com.sibaqalmaalumat.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.sibaqalmaalumat.app.data.local.SibaqDatabase
import com.sibaqalmaalumat.app.data.repository.DailyRepository
import com.sibaqalmaalumat.app.data.repository.PowerRepository
import com.sibaqalmaalumat.app.data.repository.QuestRepository
import com.sibaqalmaalumat.app.data.repository.WeeklyLeagueRepository
import com.sibaqalmaalumat.app.domain.model.Power
import com.sibaqalmaalumat.app.domain.usecase.WeeklyLeague
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate

/** Slice 5-8 repositories over the Room v2 schema (in-memory). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class Slice5RepositoriesTest {

    private fun db(): SibaqDatabase {
        val context = ApplicationProvider.getApplicationContext<Context>()
        return SibaqDatabase.inMemory(context)
    }

    @Test fun `daily completes once then refuses a second play`() = runBlocking {
        val repo = DailyRepository(db())
        val today = "2026-12-12"
        assertTrue(repo.canPlayToday(today))
        assertTrue(repo.completeIfFirst(today))
        assertFalse(repo.canPlayToday(today))
        assertFalse(repo.completeIfFirst(today))
    }

    @Test fun `daily on another date is a fresh challenge`() = runBlocking {
        val repo = DailyRepository(db())
        repo.completeIfFirst("2026-12-12")
        assertTrue(repo.canPlayToday("2026-12-13"))
    }

    @Test fun `power inventory caps at five`() = runBlocking {
        val repo = PowerRepository(db())
        repeat(7) { repo.add(Power.SKIP, 1) }
        assertEquals(5, repo.inventory()[Power.SKIP])
        assertTrue(repo.use(Power.SKIP))
        assertEquals(4, repo.inventory()[Power.SKIP])
        assertFalse(repo.use(Power.EXTRA_TIME))
    }

    @Test fun `quest counters advance and claims pay once`() = runBlocking {
        val repo = QuestRepository(db())
        val today = "2026-12-12"
        repo.recordRace(today, correct = 6)
        repo.recordRace(today, correct = 4)
        val progress = repo.progressToday(today)
        assertEquals(1, progress.first { it.first.id == "play-race" }.second)
        assertEquals(10, progress.first { it.first.id == "correct-10" }.second)
        assertEquals(30, repo.claim(today, "play-race"))
        assertEquals(50, repo.claim(today, "correct-10"))
        assertEquals(null, repo.claim(today, "play-race")) // already claimed
        assertEquals(null, repo.claim(today, "daily")) // not complete
    }

    @Test fun `streak bonus pays 15 per day up to 7 and once only`() = runBlocking {
        val repo = QuestRepository(db())
        val today = "2026-12-12"
        assertEquals(45, repo.claimStreakBonus(today, 3))
        assertEquals(null, repo.claimStreakBonus(today, 3))
        assertEquals(null, repo.claimStreakBonus(today, 0))
    }

    @Test fun `weekly league accumulates points and tiers follow`() = runBlocking {
        val repo = WeeklyLeagueRepository(db())
        val week = WeeklyLeague.weekIdFor(LocalDate.of(2026, 12, 12))
        assertEquals("2026-W50", week)
        repo.addPoints(week, 120)
        repo.addPoints(week, 150)
        assertEquals(270, repo.pointsForWeek(week))
        assertEquals(WeeklyLeague.Tier.SILVER, WeeklyLeague.tierForWeeklyPoints(270))
    }
}

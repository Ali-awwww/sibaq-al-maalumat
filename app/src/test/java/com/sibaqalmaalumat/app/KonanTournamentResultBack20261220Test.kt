package com.sibaqalmaalumat.app

import com.sibaqalmaalumat.app.domain.model.Bot
import com.sibaqalmaalumat.app.ui.tournament.TournamentViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Konan defect at f5aea5e: back from the tournament result screen
 * recomposed the finished RaceScreen (it stayed in the back stack),
 * restarting the same round — a second win over سراج was recorded as
 * round 2 (skipping حافظ), and after the championship every replay
 * granted champion XP again.
 *
 * Fix: navigating race → result pops the race inclusively, and the
 * same result instance is recorded at most once, with champion XP
 * granted only by the call that newly crowns the champion.
 */
class KonanTournamentResultBack20261220Test {

    @Test
    fun `race is popped from back stack when navigating to result`() {
        val navGraph = listOf(
            File("src/main/java/com/sibaqalmaalumat/app/navigation/NavGraph.kt"),
            File("app/src/main/java/com/sibaqalmaalumat/app/navigation/NavGraph.kt"),
        ).first { it.exists() }.readText()
        val onFinish = navGraph.substringAfter("onFinish = {").substringBefore("onQuit")
        assertTrue(onFinish.contains("navigate(Route.Result.path)"))
        assertTrue(onFinish.contains("popUpTo(Route.Race.path) { inclusive = true }"))
    }

    @Test
    fun `same round-one result recorded twice does not skip round two`() {
        val vm = TournamentViewModel()
        vm.begin(10)
        val roundOneResult = Any()
        assertFalse(vm.recordRound(won = true, resultToken = roundOneResult))
        assertEquals(2, vm.state.value.round)
        assertEquals(Bot.HAFIZ, vm.state.value.opponent)
        // Back/re-entry replays the same result: no advance, no skip.
        assertFalse(vm.recordRound(won = true, resultToken = roundOneResult))
        assertEquals(2, vm.state.value.round)
        assertEquals(Bot.HAFIZ, vm.state.value.opponent)
        assertFalse(vm.state.value.over)
    }

    @Test
    fun `champion xp granted once - replayed final result does not re-crown`() {
        val vm = TournamentViewModel()
        vm.begin(10)
        vm.recordRound(won = true, resultToken = Any())
        vm.recordRound(won = true, resultToken = Any())
        val finalResult = Any()
        // The crowning call is the only one that may grant champion XP.
        assertTrue(vm.recordRound(won = true, resultToken = finalResult))
        assertTrue(vm.state.value.champion)
        assertTrue(vm.state.value.over)
        // Replaying the same final result must not grant XP again.
        assertFalse(vm.recordRound(won = true, resultToken = finalResult))
        assertTrue(vm.state.value.champion)
    }
}

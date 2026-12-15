package com.sibaqalmaalumat.app

import android.content.Context
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.sibaqalmaalumat.app.data.local.BankLoader
import com.sibaqalmaalumat.app.data.local.SibaqDatabase
import com.sibaqalmaalumat.app.data.repository.ProfileRepository
import com.sibaqalmaalumat.app.data.repository.QuestRepository
import com.sibaqalmaalumat.app.data.repository.QuestionRepository
import com.sibaqalmaalumat.app.domain.model.RaceMode
import com.sibaqalmaalumat.app.domain.scoring.Scoring
import com.sibaqalmaalumat.app.domain.usecase.MatchLength
import com.sibaqalmaalumat.app.domain.usecase.TournamentRules
import com.sibaqalmaalumat.app.ui.race.RaceViewModel
import com.sibaqalmaalumat.app.util.Haptics
import com.sibaqalmaalumat.app.util.Sounds
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Round 2 package B: player-chosen match length (5/10/15/20) for
 * training/tournament/hifz, with XP, league, quest and perfect-race
 * economy scaled to the length. Modes without a length (survival,
 * time trial), the fixed daily (5) and campaign levels must not move.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class MatchLengthEconomyTest {

    // ---- The choice itself ----

    @Test fun `choices are 5 10 15 20 with 10 the default`() {
        assertEquals(listOf(5, 10, 15, 20), MatchLength.CHOICES)
        assertEquals(10, MatchLength.DEFAULT)
        for (n in MatchLength.CHOICES) assertEquals(n, MatchLength.sanitize(n))
        for (bad in listOf(-5, 0, 1, 7, 12, 100)) {
            assertEquals("sanitize($bad)", 10, MatchLength.sanitize(bad))
        }
    }

    @Test fun `only training tournament and hifz are choosable`() {
        assertTrue(MatchLength.isChoosable(RaceMode.TRAINING))
        assertTrue(MatchLength.isChoosable(RaceMode.TOURNAMENT))
        assertTrue(MatchLength.isChoosable(RaceMode.HIFZ))
        for (mode in RaceMode.entries) {
            if (mode in listOf(RaceMode.TRAINING, RaceMode.TOURNAMENT, RaceMode.HIFZ)) continue
            assertFalse("$mode must not be choosable", MatchLength.isChoosable(mode))
        }
    }

    @Test fun `effective count follows the pick and caps at the pool`() {
        for (n in MatchLength.CHOICES) {
            assertEquals(n, MatchLength.effectiveCount(RaceMode.TRAINING, n))
            assertEquals(n, MatchLength.effectiveCount(RaceMode.TOURNAMENT, n))
            assertEquals(n, MatchLength.effectiveCount(RaceMode.HIFZ, n, poolSize = 20))
        }
        // The hifz bank holds 5 questions per type: a 20 pick yields 5.
        assertEquals(5, MatchLength.effectiveCount(RaceMode.HIFZ, 20, poolSize = 5))
        assertEquals(5, MatchLength.effectiveCount(RaceMode.HIFZ, 15, poolSize = 5))
        // A corrupt pick falls back to the historical 10.
        assertEquals(10, MatchLength.effectiveCount(RaceMode.TRAINING, 7))
    }

    @Test fun `daily stays five and lengthless modes stay lengthless`() {
        for (n in MatchLength.CHOICES) {
            assertEquals(5, MatchLength.effectiveCount(RaceMode.DAILY, n))
        }
        for (mode in listOf(
            RaceMode.SURVIVAL, RaceMode.TIME_TRIAL_60, RaceMode.TIME_TRIAL_120,
            RaceMode.CAMPAIGN, RaceMode.FRIEND_ROOM, RaceMode.RANDOM_ONLINE,
            RaceMode.ASYNC, RaceMode.TEAM_BATTLE, RaceMode.TEACHER, RaceMode.GHOST,
        )) {
            assertNull("$mode has no local length", MatchLength.effectiveCount(mode, 20))
        }
    }

    // ---- XP economy ----

    @Test fun `scaled bonus is exact at ten and proportional elsewhere`() {
        // Win bonus 15 at 10 questions (the historical value).
        assertEquals(8, MatchLength.scaledBonus(15, 5))
        assertEquals(15, MatchLength.scaledBonus(15, 10))
        assertEquals(23, MatchLength.scaledBonus(15, 15))
        assertEquals(30, MatchLength.scaledBonus(15, 20))
        // Loss bonus 5, hifz pass 25 / fail 8, champion 100.
        assertEquals(3, MatchLength.scaledBonus(5, 5))
        assertEquals(10, MatchLength.scaledBonus(5, 20))
        assertEquals(13, MatchLength.scaledBonus(25, 5))
        assertEquals(50, MatchLength.scaledBonus(25, 20))
        assertEquals(4, MatchLength.scaledBonus(8, 5))
        assertEquals(16, MatchLength.scaledBonus(8, 20))
        assertEquals(0, MatchLength.scaledBonus(15, 0))
    }

    @Test fun `training and tournament xp scale with length at the same rate`() {
        // A perfect fast match scores 10 points per question; XP per
        // question stays ~equal whatever length the player picked, and
        // the 10-question value is exactly the old economy.
        assertEquals(58, Scoring.xpForRace(RaceMode.TRAINING, 50, won = true, questionCount = 5))
        assertEquals(115, Scoring.xpForRace(RaceMode.TRAINING, 100, won = true, questionCount = 10))
        assertEquals(173, Scoring.xpForRace(RaceMode.TRAINING, 150, won = true, questionCount = 15))
        assertEquals(230, Scoring.xpForRace(RaceMode.TRAINING, 200, won = true, questionCount = 20))
        assertEquals(115, Scoring.xpForRace(RaceMode.TOURNAMENT, 100, won = true, questionCount = 10))
        assertEquals(58, Scoring.xpForRace(RaceMode.TOURNAMENT, 50, won = true, questionCount = 5))
        // Losing is scaled the same way, never zeroed.
        assertEquals(28, Scoring.xpForRace(RaceMode.TRAINING, 25, won = false, questionCount = 5))
        assertEquals(55, Scoring.xpForRace(RaceMode.TRAINING, 50, won = false, questionCount = 10))
        assertEquals(110, Scoring.xpForRace(RaceMode.TRAINING, 100, won = false, questionCount = 20))
        // No count passed = the old call sites keep the old values.
        assertEquals(115, Scoring.xpForRace(RaceMode.TRAINING, 100, won = true))
        assertEquals(105, Scoring.xpForRace(RaceMode.TRAINING, 100, won = false))
    }

    @Test fun `hifz xp scales with the actual questions played`() {
        assertEquals(63, Scoring.xpForRace(RaceMode.HIFZ, 50, won = true, passed = true, questionCount = 5))
        assertEquals(125, Scoring.xpForRace(RaceMode.HIFZ, 100, won = true, passed = true, questionCount = 10))
        assertEquals(250, Scoring.xpForRace(RaceMode.HIFZ, 200, won = true, passed = true, questionCount = 20))
        assertEquals(29, Scoring.xpForRace(RaceMode.HIFZ, 25, won = false, passed = false, questionCount = 5))
        assertEquals(116, Scoring.xpForRace(RaceMode.HIFZ, 100, won = false, passed = false, questionCount = 20))
    }

    @Test fun `tournament champion bonus scales with round length`() {
        assertEquals(50, Scoring.tournamentChampionXp(5))
        assertEquals(100, Scoring.tournamentChampionXp(10))
        assertEquals(150, Scoring.tournamentChampionXp(15))
        assertEquals(200, Scoring.tournamentChampionXp(20))
        assertEquals(100, Scoring.TOURNAMENT_WIN_XP)
    }

    @Test fun `tournament locks its length at the first round`() {
        var state = TournamentRules.start(questionCount = 5)
        assertEquals(5, state.questionCount)
        state = TournamentRules.afterRound(state, won = true)
        assertEquals(5, state.questionCount)
        state = TournamentRules.afterRound(state, won = true)
        state = TournamentRules.afterRound(state, won = true)
        assertTrue(state.champion)
        assertEquals(5, state.questionCount)
        // Default start keeps the historical length.
        assertEquals(10, TournamentRules.start().questionCount)
        assertEquals(10, TournamentRules.start(questionCount = 7).questionCount)
    }

    @Test fun `daily campaign survival and time trial xp ignore the pick`() {
        for (n in MatchLength.CHOICES) {
            assertEquals(65, Scoring.xpForRace(RaceMode.DAILY, 50, won = true, questionCount = n))
            assertEquals(55, Scoring.xpForRace(RaceMode.DAILY, 50, won = false, questionCount = n))
            assertEquals(
                130,
                Scoring.xpForRace(RaceMode.CAMPAIGN, 80, won = true, stars = 2, passed = true, questionCount = n),
            )
            assertEquals(88, Scoring.xpForRace(RaceMode.CAMPAIGN, 80, won = false, passed = false, questionCount = n))
            assertEquals(115, Scoring.xpForRace(RaceMode.SURVIVAL, 100, won = true, questionCount = n))
            assertEquals(115, Scoring.xpForRace(RaceMode.TIME_TRIAL_60, 100, won = true, questionCount = n))
            assertEquals(115, Scoring.xpForRace(RaceMode.TIME_TRIAL_120, 100, won = true, questionCount = n))
            assertEquals(115, Scoring.xpForRace(RaceMode.FRIEND_ROOM, 100, won = true, questionCount = n))
        }
    }

    // ---- Perfect-race achievement ----

    @Test fun `perfect needs every question of a real match correct`() {
        // Every legit path that existed before still counts: daily 5/5,
        // a 5-question pick, the historical 10/10, a 20/20.
        assertTrue(Scoring.isPerfectRace(correct = 5, raceQuestions = 5))
        assertTrue(Scoring.isPerfectRace(correct = 10, raceQuestions = 10))
        assertTrue(Scoring.isPerfectRace(correct = 20, raceQuestions = 20))
        // One miss anywhere is not perfect.
        assertFalse(Scoring.isPerfectRace(correct = 9, raceQuestions = 10))
        assertFalse(Scoring.isPerfectRace(correct = 19, raceQuestions = 20))
        // Skipping most of a match and answering one right is not
        // perfect: the denominator is the match, not the answers.
        assertFalse(Scoring.isPerfectRace(correct = 1, raceQuestions = 10))
        // A time trial with a single correct answer is not perfect.
        assertFalse(Scoring.isPerfectRace(correct = 1, raceQuestions = 1))
        assertFalse(Scoring.isPerfectRace(correct = 4, raceQuestions = 4))
        assertFalse(Scoring.isPerfectRace(correct = 0, raceQuestions = 0))
    }

    // ---- Daily quest: 10 correct answers ----

    @Test fun `correct-10 quest accumulates across short matches`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = QuestRepository(SibaqDatabase.inMemory(context))
        val today = "2026-12-15"
        // One perfect 5-question match contributes 5, not the whole quest.
        repo.recordRace(today, correct = 5)
        var progress = repo.progressToday(today)
        assertEquals(5, progress.first { it.first.id == "correct-10" }.second)
        assertNull(repo.claim(today, "correct-10"))
        // A second short match completes it; the reward is unchanged.
        repo.recordRace(today, correct = 5)
        progress = repo.progressToday(today)
        assertEquals(10, progress.first { it.first.id == "correct-10" }.second)
        assertEquals(50, repo.claim(today, "correct-10"))
        // Progress caps at the target even after a 20-question match.
        repo.recordRace(today, correct = 20)
        progress = repo.progressToday(today)
        assertEquals(10, progress.first { it.first.id == "correct-10" }.second)
    }

    // ---- Engine wiring ----

    private fun makeVm(): RaceViewModel {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = SibaqDatabase.inMemory(context)
        runBlocking { BankLoader.seedIfEmpty(context, db) }
        val sounds = Sounds(context).also { it.enabled = false }
        val haptics = Haptics(context).also { it.enabled = false }
        return RaceViewModel(
            QuestionRepository(db), ProfileRepository(db), sounds, haptics,
            timersEnabled = false,
        )
    }

    private fun awaitState(vm: RaceViewModel) {
        var waited = 0
        while (vm.state.value == null && waited < 50) {
            Thread.sleep(100)
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            waited++
        }
        assertNotNull("race state should be set after start", vm.state.value)
    }

    @Test fun `engine deals the picked length in training and tournament`() {
        for (n in MatchLength.CHOICES) {
            val training = makeVm()
            training.start(RaceMode.TRAINING, questionCount = n)
            awaitState(training)
            assertEquals("training $n", n, training.state.value!!.questions.size)
            assertEquals(n, training.state.value!!.totalQuestions)

            val tournament = makeVm()
            tournament.start(RaceMode.TOURNAMENT, questionCount = n)
            awaitState(tournament)
            assertEquals("tournament $n", n, tournament.state.value!!.questions.size)
        }
        // No pick passed: the historical 10.
        val vm = makeVm()
        vm.start(RaceMode.TRAINING)
        awaitState(vm)
        assertEquals(10, vm.state.value!!.questions.size)
    }

    @Test fun `engine caps hifz at the bank it has`() {
        // Mixed hifz can fill every pick (20 in the bank).
        val mixed = makeVm()
        mixed.start(RaceMode.HIFZ, questionCount = 15)
        awaitState(mixed)
        assertEquals(15, mixed.state.value!!.questions.size)
        // One type holds 5: a 20 pick honestly deals 5, never repeats.
        val typed = makeVm()
        typed.start(
            RaceMode.HIFZ,
            hifzType = com.sibaqalmaalumat.app.domain.model.HifzType.entries.first(),
            questionCount = 20,
        )
        awaitState(typed)
        val questions = typed.state.value!!.questions
        assertEquals(5, questions.size)
        assertEquals(questions.size, questions.map { it.id }.distinct().size)
    }

    @Test fun `engine keeps daily at five and streams unbounded`() {
        val daily = makeVm()
        daily.start(RaceMode.DAILY, questionCount = 20)
        awaitState(daily)
        assertEquals(5, daily.state.value!!.questions.size)

        val survival = makeVm()
        survival.start(RaceMode.SURVIVAL, questionCount = 5)
        awaitState(survival)
        assertTrue(
            "survival deals the whole bank as a stream",
            survival.state.value!!.questions.size > 20,
        )

        val timeTrial = makeVm()
        timeTrial.start(RaceMode.TIME_TRIAL_60, questionCount = 5)
        awaitState(timeTrial)
        assertTrue(timeTrial.state.value!!.questions.size > 20)
    }
}

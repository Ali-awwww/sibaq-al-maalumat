package com.sibaqalmaalumat.app

import android.content.Context
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.sibaqalmaalumat.app.data.local.BankLoader
import com.sibaqalmaalumat.app.data.local.SibaqDatabase
import com.sibaqalmaalumat.app.data.repository.ProfileRepository
import com.sibaqalmaalumat.app.data.repository.QuestionRepository
import com.sibaqalmaalumat.app.domain.model.Difficulty
import com.sibaqalmaalumat.app.domain.model.LiveFinishData
import com.sibaqalmaalumat.app.domain.model.LiveRaceLink
import com.sibaqalmaalumat.app.domain.model.LiveSession
import com.sibaqalmaalumat.app.domain.model.Question
import com.sibaqalmaalumat.app.domain.model.QuestionType
import com.sibaqalmaalumat.app.domain.model.RaceMode
import com.sibaqalmaalumat.app.domain.usecase.QuestionTimer
import com.sibaqalmaalumat.app.ui.race.RaceViewModel
import com.sibaqalmaalumat.app.util.Haptics
import com.sibaqalmaalumat.app.util.Sounds
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Round 2 batch A, engine wiring: the race ViewModel times each
 * offline question by its difficulty (15/10/5 s) and leaves friend
 * rooms / online / async on the room's agreed timer.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class Round2TimerViewModelTest {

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

    private fun question(id: Int, difficulty: Difficulty): Question = Question(
        id = id,
        category = "القرآن",
        difficulty = difficulty,
        type = QuestionType.MCQ,
        questionText = "سؤال $id؟",
        options = listOf("أ", "ب", "ج", "د"),
        correctIndex = 0,
        correctOrder = null,
        explanation = "",
        source = "مصدر",
        enQuestion = null,
        enOptions = null,
        enExplanation = null,
        hifzType = null,
    )

    private val mixed = listOf(
        question(1, Difficulty.HARD),
        question(2, Difficulty.MEDIUM),
        question(3, Difficulty.EASY),
    )

    private fun awaitState(vm: RaceViewModel) {
        var waited = 0
        while (vm.state.value == null && waited < 50) {
            Thread.sleep(100)
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            waited++
        }
        assertNotNull("race state should be set after start", vm.state.value)
    }

    @Test
    fun `offline modes time the current question by difficulty`() {
        for (mode in listOf(
            RaceMode.TRAINING, RaceMode.CAMPAIGN, RaceMode.DAILY,
            RaceMode.HIFZ, RaceMode.SURVIVAL, RaceMode.TIME_TRIAL_60,
            RaceMode.TOURNAMENT,
        )) {
            val vm = makeVm()
            vm.start(mode, level = 41)
            awaitState(vm)
            val state = vm.state.value!!
            val expected = QuestionTimer.secondsFor(state.currentQuestion!!.difficulty)
            assertEquals("$mode questionSeconds", expected, state.questionSeconds)
            assertEquals("$mode secondsLeft", expected, vm.secondsLeft.value)
        }
    }

    @Test
    fun `timer follows each question difficulty as the race advances`() {
        val vm = makeVm()
        vm.startGhost(mixed, ghostScore = 20, ghostName = "شبح")
        // Hard first: 5 s, not the old fixed 15.
        assertEquals(5, vm.state.value!!.questionSeconds)
        assertEquals(5, vm.secondsLeft.value)
        vm.answer(0)
        vm.nextEarly()
        assertEquals(10, vm.state.value!!.questionSeconds) // medium
        assertEquals(10, vm.secondsLeft.value)
        vm.answer(0)
        vm.nextEarly()
        assertEquals(15, vm.state.value!!.questionSeconds) // easy
        assertEquals(15, vm.secondsLeft.value)
    }

    @Test
    fun `team battle uses the difficulty timer`() {
        val vm = makeVm()
        vm.startTeamBattle("فريق منافس", mixed)
        assertEquals(5, vm.state.value!!.questionSeconds)
        vm.answer(0)
        vm.nextEarly()
        assertEquals(10, vm.state.value!!.questionSeconds)
    }

    @Test
    fun `async keeps the room timer for every difficulty`() {
        val vm = makeVm()
        vm.startAsync(mixed, questionSeconds = 15)
        assertEquals(15, vm.state.value!!.questionSeconds)
        vm.answer(0)
        vm.nextEarly()
        assertEquals(15, vm.state.value!!.questionSeconds)
        vm.answer(0)
        vm.nextEarly()
        assertEquals(15, vm.state.value!!.questionSeconds)
    }

    @Test
    fun `friend room keeps the agreed room timer for every difficulty`() {
        val vm = makeVm()
        val session = LiveSession(
            matchId = "m1", roomId = "r1", roomCode = "ABC123",
            mode = RaceMode.FRIEND_ROOM, isPlayer1 = true,
            myUserId = "me", opponentUserId = "opp", opponentName = "صديق",
            questionIds = mixed.map { it.id }, questionCount = mixed.size,
            questionSeconds = 20, matchSeconds = null,
        )
        val link = object : LiveRaceLink {
            override suspend fun pushScore(score: Int, questionIndex: Int) {}
            override suspend fun pollOpponent(): Pair<Int, Int>? = null
            override suspend fun finish(data: LiveFinishData) {}
        }
        vm.startOnline(session, mixed, link)
        assertEquals(20, vm.state.value!!.questionSeconds)
        assertEquals(20, vm.secondsLeft.value)
        vm.answer(0)
        vm.nextEarly()
        assertEquals(20, vm.state.value!!.questionSeconds)
        vm.answer(0)
        vm.nextEarly()
        assertEquals(20, vm.state.value!!.questionSeconds)
    }
}

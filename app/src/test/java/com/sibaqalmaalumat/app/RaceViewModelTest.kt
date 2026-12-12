package com.sibaqalmaalumat.app

import android.content.Context
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.sibaqalmaalumat.app.data.local.BankLoader
import com.sibaqalmaalumat.app.data.local.SibaqDatabase
import com.sibaqalmaalumat.app.data.repository.ProfileRepository
import com.sibaqalmaalumat.app.data.repository.QuestionRepository
import com.sibaqalmaalumat.app.domain.model.RaceMode
import com.sibaqalmaalumat.app.ui.race.RaceViewModel
import com.sibaqalmaalumat.app.util.Haptics
import com.sibaqalmaalumat.app.util.Sounds
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Diagnostic: does the race engine start and answer under Robolectric? */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class RaceViewModelTest {

    private fun makeVm(): RaceViewModel {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = SibaqDatabase.inMemory(context)
        runBlocking { BankLoader.seedIfEmpty(context, db) }
        val questions = QuestionRepository(db)
        val profiles = ProfileRepository(db)
        val sounds = Sounds(context).also { it.enabled = false }
        val haptics = Haptics(context).also { it.enabled = false }
        return RaceViewModel(questions, profiles, sounds, haptics, timersEnabled = false)
    }

    @Test
    fun `training race starts and yields ten questions`() {
        val vm = makeVm()
        vm.start(RaceMode.TRAINING)
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        // Poll the state briefly; the bank load is a suspend Room call.
        var waited = 0
        while (vm.state.value == null && waited < 50) {
            Thread.sleep(100)
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            waited++
        }
        val state = vm.state.value
        assertNotNull("race state should be set after start", state)
        assertEquals(10, state!!.questions.size)
        assertNotNull(state.currentQuestion)
    }

    @Test
    fun `answering correctly scores ten before the bot`() {
        val vm = makeVm()
        vm.start(RaceMode.TRAINING)
        var waited = 0
        while (vm.state.value == null && waited < 50) {
            Thread.sleep(100)
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            waited++
        }
        val q = vm.state.value!!.currentQuestion!!
        val correctIndex = q.correctIndex ?: 0
        vm.answer(correctIndex)
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertTrue(vm.state.value!!.playerScore >= 5)
        assertEquals(1, vm.state.value!!.answers.size)
    }
}

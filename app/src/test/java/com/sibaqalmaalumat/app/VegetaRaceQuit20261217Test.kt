package com.sibaqalmaalumat.app

import com.sibaqalmaalumat.app.domain.model.RaceMode
import com.sibaqalmaalumat.app.ui.race.shouldStartRace
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Vegeta v1.0.14 (high): quitting a race left it live in the shared
 * ViewModel, so starting another mode resumed the abandoned race.
 * Entering with a different requested mode must deal a fresh race,
 * while a pre-started race of the requested mode (online/async/ghost)
 * is kept.
 */
class VegetaRaceQuit20261217Test {

    @Test
    fun `abandoned race of another mode does not hijack the requested mode`() {
        assertTrue(shouldStartRace(RaceMode.DAILY, currentFinished = false, requested = RaceMode.TIME_TRIAL_60))
        assertTrue(shouldStartRace(RaceMode.TIME_TRIAL_60, currentFinished = false, requested = RaceMode.DAILY))
    }

    @Test
    fun `pre-started race of the requested mode is kept`() {
        assertFalse(shouldStartRace(RaceMode.RANDOM_ONLINE, currentFinished = false, requested = RaceMode.RANDOM_ONLINE))
        assertFalse(shouldStartRace(RaceMode.ASYNC, currentFinished = false, requested = RaceMode.ASYNC))
    }

    @Test
    fun `no race or finished race starts fresh`() {
        assertTrue(shouldStartRace(null, currentFinished = true, requested = RaceMode.TRAINING))
        assertTrue(shouldStartRace(RaceMode.TRAINING, currentFinished = true, requested = RaceMode.TRAINING))
    }
}

package com.sibaqalmaalumat.app.ui.tournament

import androidx.lifecycle.ViewModel
import com.sibaqalmaalumat.app.domain.usecase.TournamentRules
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Tournament state (SPEC §4.7): 3 knockout rounds vs سراج ← حافظ ← قارئ. */
class TournamentViewModel : ViewModel() {

    private val _state = MutableStateFlow(TournamentRules.start())
    val state: StateFlow<TournamentRules.TournamentState> = _state.asStateFlow()

    /** Start a tournament at the picked round length; locked for all rounds. */
    fun begin(questionCount: Int) {
        lastRecordedResult = null
        _state.value = TournamentRules.start(questionCount).copy(started = true)
    }

    /**
     * Identity of the last race result already recorded. The result
     * screen's effect can re-run for the SAME result (re-entry,
     * recomposition); recording it twice would skip a round or grant
     * the champion XP again (Konan defect at f5aea5e).
     */
    private var lastRecordedResult: Any? = null

    /**
     * Record one finished round. [resultToken] is the race-result
     * object itself: the same instance is recorded at most once.
     * Returns true only when this call newly crowns the champion —
     * the caller grants champion XP exactly then, never on replays.
     */
    fun recordRound(won: Boolean, resultToken: Any? = null): Boolean {
        if (resultToken != null && resultToken === lastRecordedResult) return false
        if (resultToken != null) lastRecordedResult = resultToken
        val before = _state.value
        _state.value = TournamentRules.afterRound(before, won)
        return !before.champion && _state.value.champion
    }

    fun reset() {
        lastRecordedResult = null
        _state.value = TournamentRules.start()
    }
}

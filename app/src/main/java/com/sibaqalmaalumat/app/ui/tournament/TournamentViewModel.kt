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

    fun recordRound(won: Boolean) {
        _state.value = TournamentRules.afterRound(_state.value, won)
    }

    fun reset() {
        _state.value = TournamentRules.start()
    }
}

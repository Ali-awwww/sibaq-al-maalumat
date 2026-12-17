package com.sibaqalmaalumat.app.ui.hifz

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.sibaqalmaalumat.app.data.local.HifzProgressEntity
import com.sibaqalmaalumat.app.data.local.SibaqDatabase
import com.sibaqalmaalumat.app.domain.model.HifzType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** The 12 tracked surahs/parts (SPEC §4.6). */
val HIFZ_TRACKER_SURAH_NAMES = listOf(
    "الفاتحة", "الإخلاص", "الفلق", "الناس", "العصر", "الكوثر",
    "الكافرون", "النصر", "المسد", "قريش", "الماعون", "الزلزلة",
)

data class HifzUiState(
    val memorized: Set<Int> = emptySet(),
    val loading: Boolean = true,
)

/** Hifz screen state (slice 4): 4 training types + 12-surah tracker. */
class HifzViewModel(private val db: SibaqDatabase) : ViewModel() {

    private val _ui = MutableStateFlow(HifzUiState())
    val ui: StateFlow<HifzUiState> = _ui.asStateFlow()

    /**
     * Toggles made while a refresh is in flight (Konan 2026-12-17):
     * refresh used to replace the whole state with the rows it read,
     * so a tap before the first load landed — or before its upsert
     * completed — vanished from the screen although it was saved.
     * Refresh now merges these over the rows instead of overwriting.
     */
    private val pendingToggles = mutableMapOf<Int, Boolean>()
    private var refreshInFlight = 0

    init {
        refresh()
    }

    fun refresh() {
        refreshInFlight++
        viewModelScope.launch {
            try {
                val rows = db.hifzDao().all()
                val fromDb = rows.filter { it.memorized }.map { it.surahId }.toSet()
                _ui.update {
                    var merged = fromDb
                    for ((surahId, memorized) in pendingToggles) {
                        merged = if (memorized) merged + surahId else merged - surahId
                    }
                    HifzUiState(memorized = merged, loading = false)
                }
            } finally {
                refreshInFlight--
                if (refreshInFlight == 0) pendingToggles.clear()
            }
        }
    }

    /**
     * Toggle a surah's memorized mark (tapping again removes it).
     * The state flips atomically and synchronously first (Konan
     * 2026-12-16): two rapid taps used to both read the same stale
     * set inside their coroutines and upsert the same value, so the
     * second tap was lost. The captured new value is what persists;
     * no post-write refresh, which could resurrect a stale set.
     */
    fun toggleSurah(surahId: Int) {
        var newValue = false
        _ui.update { state ->
            newValue = surahId !in state.memorized
            state.copy(
                memorized = if (newValue) state.memorized + surahId
                else state.memorized - surahId,
            )
        }
        if (refreshInFlight > 0) pendingToggles[surahId] = newValue
        viewModelScope.launch {
            db.hifzDao().upsert(HifzProgressEntity(surahId = surahId, memorized = newValue))
        }
    }
}

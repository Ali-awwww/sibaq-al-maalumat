package com.sibaqalmaalumat.app.ui.campaign

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.sibaqalmaalumat.app.data.local.SettingsStore
import com.sibaqalmaalumat.app.data.local.SibaqDatabase
import com.sibaqalmaalumat.app.domain.usecase.CampaignRules
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class CampaignLevelUi(
    val level: Int,
    val stars: Int,
    val bestScore: Int,
    val unlocked: Boolean,
    val questionCount: Int,
)

data class CampaignUiState(
    val levels: List<CampaignLevelUi> = emptyList(),
    val unlockedLevel: Int = 1,
    val completedCount: Int = 0,
    val loading: Boolean = true,
)

/** Campaign map state (slice 4): 50 levels, stars, locks. */
class CampaignViewModel(
    private val db: SibaqDatabase,
    private val settings: SettingsStore,
) : ViewModel() {

    private val _ui = MutableStateFlow(CampaignUiState())
    val ui: StateFlow<CampaignUiState> = _ui.asStateFlow()

    init {
        refresh()
    }

    fun refresh() {
        viewModelScope.launch {
            val unlocked = settings.getUnlockedLevel()
            val saved = db.campaignDao().all().associateBy { it.level }
            val levels = (1..50).map { level ->
                val row = saved[level]
                CampaignLevelUi(
                    level = level,
                    stars = row?.stars ?: 0,
                    bestScore = row?.bestScore ?: 0,
                    unlocked = level <= unlocked,
                    questionCount = CampaignRules.questionCountForLevel(level),
                )
            }
            _ui.value = CampaignUiState(
                levels = levels,
                unlockedLevel = unlocked,
                completedCount = levels.count { it.stars > 0 },
                loading = false,
            )
        }
    }

    /** Record a finished level; unlocks the next one on pass. */
    fun recordLevel(level: Int, stars: Int, score: Int, passed: Boolean) {
        viewModelScope.launch {
            val existing = db.campaignDao().byLevel(level)
            db.campaignDao().upsert(
                com.sibaqalmaalumat.app.data.local.CampaignProgressEntity(
                    level = level,
                    stars = maxOf(existing?.stars ?: 0, stars),
                    bestScore = maxOf(existing?.bestScore ?: 0, score),
                    unlocked = true,
                ),
            )
            if (passed && level < 50) {
                val current = settings.getUnlockedLevel()
                if (level + 1 > current) settings.setUnlockedLevel(level + 1)
            }
            refresh()
        }
    }
}

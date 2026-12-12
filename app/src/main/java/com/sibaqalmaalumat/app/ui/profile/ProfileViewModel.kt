package com.sibaqalmaalumat.app.ui.profile

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.sibaqalmaalumat.app.data.repository.ProfileRepository
import com.sibaqalmaalumat.app.data.repository.QuestionRepository
import com.sibaqalmaalumat.app.domain.model.Achievement
import com.sibaqalmaalumat.app.domain.model.Avatar
import com.sibaqalmaalumat.app.domain.model.SibaqCompanion
import com.sibaqalmaalumat.app.domain.model.Profile
import com.sibaqalmaalumat.app.domain.model.RaceHistoryEntry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class ProfileUiState(
    val profile: Profile = Profile(),
    val englishQuestionCount: Int = 0,
    val totalQuestions: Int = 0,
    val history: List<RaceHistoryEntry> = emptyList(),
    val loading: Boolean = true,
)

/** Profile + ranks state (slice 3). */
class ProfileViewModel(
    private val profiles: ProfileRepository,
    private val questions: QuestionRepository,
) : ViewModel() {

    private val _ui = MutableStateFlow(ProfileUiState())
    val ui: StateFlow<ProfileUiState> = _ui.asStateFlow()

    init {
        refresh()
    }

    fun refresh() {
        viewModelScope.launch {
            val profile = profiles.get()
            val bank = questions.regularBank()
            _ui.value = ProfileUiState(
                profile = profile,
                englishQuestionCount = bank.count { it.hasEnglish },
                totalQuestions = bank.size,
                history = profiles.recentHistory(),
                loading = false,
            )
        }
    }

    fun setName(name: String) {
        viewModelScope.launch {
            val current = profiles.get()
            profiles.save(current.copy(name = name.take(30)))
            refresh()
        }
    }

    fun setAvatar(avatar: Avatar) {
        viewModelScope.launch {
            profiles.save(profiles.get().copy(avatarId = avatar.id))
            refresh()
        }
    }

    fun setCompanion(companion: SibaqCompanion) {
        viewModelScope.launch {
            profiles.save(profiles.get().copy(companionId = companion.id))
            refresh()
        }
    }

    fun setSoundFx(enabled: Boolean) {
        viewModelScope.launch {
            profiles.save(profiles.get().copy(soundFx = enabled))
            refresh()
        }
    }

    fun setMusic(enabled: Boolean) {
        viewModelScope.launch {
            profiles.save(profiles.get().copy(music = enabled))
            refresh()
        }
    }

    fun setHaptics(enabled: Boolean) {
        viewModelScope.launch {
            profiles.save(profiles.get().copy(haptics = enabled))
            refresh()
        }
    }
}

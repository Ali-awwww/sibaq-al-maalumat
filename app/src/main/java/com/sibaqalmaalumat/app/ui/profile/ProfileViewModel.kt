package com.sibaqalmaalumat.app.ui.profile

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.sibaqalmaalumat.app.data.remote.SupabaseAuth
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
    /** True when a non-anonymous (Google) Supabase session is stored. */
    val signedInWithGoogle: Boolean = false,
)

/** Profile + ranks state (slice 3). */
class ProfileViewModel(
    private val profiles: ProfileRepository,
    private val questions: QuestionRepository,
    private val auth: SupabaseAuth? = null,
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
            val session = auth?.loadSession()
            _ui.value = ProfileUiState(
                profile = profile,
                englishQuestionCount = bank.count { it.hasEnglish },
                totalQuestions = bank.size,
                history = profiles.recentHistory(),
                loading = false,
                signedInWithGoogle = session != null && !session.isAnonymous,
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

    /**
     * Start Google sign-in: builds the Supabase authorize URL (bound to
     * a one-time state nonce) and hands it to the UI to open in the
     * browser. The deep-link callback finishes the flow in
     * MainActivity; guest progress on this device is untouched.
     */
    fun beginGoogleSignIn(onAuthorizeUrl: (String) -> Unit) {
        val auth = auth ?: return
        viewModelScope.launch {
            onAuthorizeUrl(auth.beginOAuthFlow())
        }
    }

    fun signOut() {
        val auth = auth ?: return
        viewModelScope.launch {
            auth.signOut()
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

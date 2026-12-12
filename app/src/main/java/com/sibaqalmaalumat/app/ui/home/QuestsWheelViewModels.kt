package com.sibaqalmaalumat.app.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.sibaqalmaalumat.app.data.local.SettingsStore
import com.sibaqalmaalumat.app.data.repository.PowerRepository
import com.sibaqalmaalumat.app.data.repository.ProfileRepository
import com.sibaqalmaalumat.app.data.repository.QuestRepository
import com.sibaqalmaalumat.app.domain.usecase.QuestRules
import com.sibaqalmaalumat.app.domain.usecase.WheelRules
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.time.LocalDate

/** One quest row for the quests sheet. */
data class QuestRow(
    val quest: QuestRules.Quest,
    val progress: Int,
    val claimed: Boolean,
) {
    val complete: Boolean get() = progress >= quest.target
}

/** Daily quests sheet state (SPEC §3.14). */
class QuestsViewModel(
    private val quests: QuestRepository,
    private val profiles: ProfileRepository,
    private val settings: SettingsStore,
) : ViewModel() {

    private val _rows = MutableStateFlow<List<QuestRow>>(emptyList())
    val rows: StateFlow<List<QuestRow>> = _rows.asStateFlow()

    private val _streakDays = MutableStateFlow(0)
    val streakDays: StateFlow<Int> = _streakDays.asStateFlow()

    private val _streakClaimed = MutableStateFlow(false)
    val streakClaimed: StateFlow<Boolean> = _streakClaimed.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    init { refresh() }

    fun refresh() {
        viewModelScope.launch {
            val today = LocalDate.now().toString()
            _rows.value = quests.progressToday(today).map { (quest, progress, claimed) ->
                QuestRow(quest, progress, claimed)
            }
            _streakDays.value = settings.streakDays.first()
            _streakClaimed.value = quests.today(today)["streak-bonus"]?.claimed == true
        }
    }

    /** Claim a completed quest's XP. */
    fun claim(questId: String) {
        viewModelScope.launch {
            val today = LocalDate.now().toString()
            val xp = quests.claim(today, questId) ?: return@launch
            val profile = profiles.get()
            profiles.save(profile.copy(xp = profile.xp + xp))
            _message.value = "أخذت $xp نقطة خبرة"
            refresh()
        }
    }

    /** Claim the streak bonus XP (once a day). */
    fun claimStreakBonus() {
        viewModelScope.launch {
            val today = LocalDate.now().toString()
            val xp = quests.claimStreakBonus(today, _streakDays.value) ?: return@launch
            val profile = profiles.get()
            profiles.save(profile.copy(xp = profile.xp + xp))
            _message.value = "مكافأة السلسلة: $xp نقطة خبرة"
            refresh()
        }
    }
}

/** Wheel of fortune state (SPEC §3.14): one spin per day, date-seeded. */
class WheelViewModel(
    private val settings: SettingsStore,
    private val powers: PowerRepository,
    private val profiles: ProfileRepository,
) : ViewModel() {

    private val _canSpin = MutableStateFlow(true)
    val canSpin: StateFlow<Boolean> = _canSpin.asStateFlow()

    private val _spun = MutableStateFlow<WheelRules.Segment?>(null)
    val spun: StateFlow<WheelRules.Segment?> = _spun.asStateFlow()

    init { refresh() }

    fun refresh() {
        viewModelScope.launch {
            val today = LocalDate.now().toString()
            _canSpin.value = settings.getLastWheelDate() != today
            _spun.value = null
        }
    }

    /** Spin once: the segment is seeded by the date, so it cannot be re-rolled. */
    fun spin() {
        viewModelScope.launch {
            val today = LocalDate.now()
            if (settings.getLastWheelDate() == today.toString()) return@launch
            val dateSeed = today.year * 10000 + today.monthValue * 100 + today.dayOfMonth
            val segment = WheelRules.spin(dateSeed)
            val profile = profiles.get()
            if (segment.xp > 0) {
                profiles.save(profile.copy(xp = profile.xp + segment.xp))
            } else if (segment.power != null) {
                powers.add(segment.power, 1)
            }
            settings.setLastWheelDate(today.toString())
            _spun.value = segment
            _canSpin.value = false
        }
    }
}

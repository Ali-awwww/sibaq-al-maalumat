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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.util.concurrent.atomic.AtomicBoolean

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

    // Busy guard per claim (Konan defect 2026-12-16): a quest id (or
    // "streak-bonus") is added synchronously on the first tap, before
    // any suspension, so a double tap cannot launch a second claim;
    // the sheet also disables the button while its id is in the set.
    // The repository claim is atomic as well — this guard keeps the
    // UI honest, the UPDATE ... WHERE claimed = 0 keeps XP single.
    private val _claiming = MutableStateFlow<Set<String>>(emptySet())
    val claiming: StateFlow<Set<String>> = _claiming.asStateFlow()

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
        // Taps arrive on the main thread: check-and-add here is
        // synchronous, so the second tap of a double tap sees the id
        // already present and returns before launching anything.
        if (questId in _claiming.value) return
        _claiming.value = _claiming.value + questId
        viewModelScope.launch {
            try {
                val today = LocalDate.now().toString()
                val xp = quests.claim(today, questId) ?: return@launch
                val profile = profiles.get()
                profiles.save(profile.copy(xp = profile.xp + xp))
                _message.value = "أخذت $xp نقطة خبرة"
                refresh()
            } finally {
                _claiming.value = _claiming.value - questId
            }
        }
    }

    /** Claim the streak bonus XP (once a day). */
    fun claimStreakBonus() {
        val key = "streak-bonus"
        if (key in _claiming.value) return
        _claiming.value = _claiming.value + key
        viewModelScope.launch {
            try {
                val today = LocalDate.now().toString()
                val xp = quests.claimStreakBonus(today, _streakDays.value) ?: return@launch
                val profile = profiles.get()
                profiles.save(profile.copy(xp = profile.xp + xp))
                _message.value = "مكافأة السلسلة: $xp نقطة خبرة"
                refresh()
            } finally {
                _claiming.value = _claiming.value - key
            }
        }
    }
}

/** Wheel of fortune state (SPEC §3.14): one spin per day, date-seeded. */
class WheelViewModel(
    private val settings: SettingsStore,
    private val powers: PowerRepository,
    private val profiles: ProfileRepository,
) : ViewModel() {

    /**
     * Busy guard for the daily spin. spin() checks the stored date at
     * the start but only writes it after the suspending grant, and
     * _canSpin flipped false just as late — a double-tap launched two
     * coroutines that both passed the date check and granted the
     * prize twice (Conan defect). Claimed synchronously before the
     * launch, like the daily-gift guard in HomeViewModel.
     */
    private val spinInFlight = AtomicBoolean(false)

    private val _canSpin = MutableStateFlow(true)
    val canSpin: StateFlow<Boolean> = _canSpin.asStateFlow()

    private val _spun = MutableStateFlow<WheelRules.Segment?>(null)
    val spun: StateFlow<WheelRules.Segment?> = _spun.asStateFlow()

    /** What the spin actually granted (differs from the segment at the power cap). */
    private val _resultText = MutableStateFlow<String?>(null)
    val resultText: StateFlow<String?> = _resultText.asStateFlow()

    /** Honest failure line for the sheet; a failed spin never crashes. */
    private val _errorText = MutableStateFlow<String?>(null)
    val errorText: StateFlow<String?> = _errorText.asStateFlow()

    init { refresh() }

    fun refresh() {
        viewModelScope.launch {
            try {
                val today = LocalDate.now().toString()
                val canSpinToday = settings.getLastWheelDate() != today
                // A refresh that started before a spin must not re-enable the
                // button (or clear the prize) with its stale date read.
                if (spinInFlight.get() || _spun.value != null) return@launch
                _canSpin.value = canSpinToday
                _spun.value = null
                _resultText.value = null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // A settings read failure must not crash the sheet; the
                // spin path re-checks the claim atomically anyway.
                if (!spinInFlight.get() && _spun.value == null && _errorText.value == null) {
                    _errorText.value = "تعذّر التحقق من دورة اليوم — أعد فتح العجلة وحاول مجدداً."
                }
            }
        }
    }

    /**
     * Spin once: the segment is seeded by the date, so it cannot be
     * re-rolled. The day is claimed atomically BEFORE any grant
     * (Konan defect 2026-12-20): previously the prize was granted
     * first and the date written last, so a failed date write left
     * the day unclaimed and a restart re-granted the same seeded
     * prize — and the catch rethrew inside viewModelScope, crashing
     * the app instead of showing an error. Now a failed claim grants
     * nothing and may be retried, a failure after the claim keeps
     * the day consumed (never a second prize), and every failure is
     * reported in [errorText] without rethrowing.
     */
    fun spin() {
        // Claim the spin before launching: a second tap in the same frame
        // finds the guard closed and the button already disabled.
        if (!spinInFlight.compareAndSet(false, true)) return
        _canSpin.value = false
        _errorText.value = null
        viewModelScope.launch {
            var claimed = false
            try {
                val today = LocalDate.now()
                val dateSeed = today.year * 10000 + today.monthValue * 100 + today.dayOfMonth
                val segment = WheelRules.spin(dateSeed)
                // Read-only resolution first, so a read failure happens
                // before the claim and the player may simply retry.
                val held = segment.power?.let { powers.inventory()[it] ?: 0 } ?: 0
                var outcome = WheelRules.resolve(segment, held)
                // Atomic claim: false means today was already spun
                // (including by a previous process) — grant nothing.
                claimed = settings.claimWheelDate(today.toString())
                if (!claimed) return@launch
                if (outcome.powerGranted && segment.power != null) {
                    // The repository reports the real grant; if the cap ate
                    // it anyway, pay the XP fallback instead of nothing.
                    if (powers.add(segment.power, 1) == 0) {
                        outcome = WheelRules.resolve(segment, Int.MAX_VALUE)
                    }
                }
                if (outcome.xpGranted > 0) {
                    val profile = profiles.get()
                    profiles.save(profile.copy(xp = profile.xp + outcome.xpGranted))
                }
                _spun.value = segment
                _resultText.value = outcome.messageAr
                _canSpin.value = false
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (claimed) {
                    // The day is consumed; retrying could double-grant a
                    // prize that may have partially landed. Say so plainly.
                    _canSpin.value = false
                    _errorText.value =
                        "سُجّلت دورتك اليوم لكن حدث خطأ أثناء منح الجائزة — لن تتكرر الدورة اليوم."
                } else {
                    // Nothing was claimed or granted: let the player retry.
                    if (_spun.value == null) _canSpin.value = true
                    _errorText.value = "تعذّر إتمام الدورة ولم تُمنح جائزة — حاول مجدداً."
                }
            } finally {
                spinInFlight.set(false)
            }
        }
    }
}

package com.sibaqalmaalumat.app.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.sibaqalmaalumat.app.data.local.SettingsStore
import com.sibaqalmaalumat.app.data.local.SibaqDatabase
import com.sibaqalmaalumat.app.data.remote.LatestInfo
import com.sibaqalmaalumat.app.data.remote.UpdateChecker
import com.sibaqalmaalumat.app.data.repository.DailyRepository
import com.sibaqalmaalumat.app.data.repository.PowerRepository
import com.sibaqalmaalumat.app.data.repository.ProfileRepository
import com.sibaqalmaalumat.app.data.repository.QuestRepository
import com.sibaqalmaalumat.app.data.repository.WeeklyLeagueRepository
import com.sibaqalmaalumat.app.domain.model.Power
import com.sibaqalmaalumat.app.domain.model.Profile
import com.sibaqalmaalumat.app.domain.scoring.Scoring
import com.sibaqalmaalumat.app.domain.selection.Mulberry32
import com.sibaqalmaalumat.app.domain.usecase.DiscoverRules
import com.sibaqalmaalumat.app.domain.usecase.StreakRules
import com.sibaqalmaalumat.app.domain.usecase.UpdateCheck
import com.sibaqalmaalumat.app.domain.usecase.WeeklyLeague
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.util.concurrent.atomic.AtomicBoolean

data class HomeUiState(
    val profile: Profile = Profile(),
    val streakDays: Int = 0,
    val giftAvailable: Boolean = false,
    /** Text of the gift just claimed ("+25 XP" / "قدرة وقت إضافي إضافية"), null until claimed. */
    val giftResult: String? = null,
    val dailyDone: Boolean = false,
    val questsDone: Int = 0,
    val loading: Boolean = true,
    /** Weekly league (slice 8, SPEC §2.8). */
    val weeklyPoints: Int = 0,
    val weeklyTier: WeeklyLeague.Tier = WeeklyLeague.Tier.NONE,
    /** Discover (slice 8, SPEC §2.4-15): local trending + recent opponents. */
    val trending: List<Pair<String, Int>> = emptyList(),
    val recentOpponents: List<Pair<String, Int>> = emptyList(),
    /** Update card (slice 8, SPEC §4.14): shown only for a newer version. */
    val updateInfo: LatestInfo? = null,
    /** Bank questions never answered yet; null until the bank is known. */
    val newQuestionsCount: Int? = null,
    /** Current unlocked campaign level (1..50). */
    val campaignLevel: Int = 1,
    /** Number of campaign levels cleared with at least 1 star. */
    val campaignCompletedCount: Int = 0,
    /** True when all 50 campaign levels have at least 1 star. */
    val campaignCompleted: Boolean = false,
)

/** Home screen state: profile, streak, daily gift + daily challenge + quests. */
class HomeViewModel(
    private val profiles: ProfileRepository,
    private val settings: SettingsStore,
    private val daily: DailyRepository? = null,
    private val powers: PowerRepository? = null,
    private val quests: QuestRepository? = null,
    private val weeklyLeague: WeeklyLeagueRepository? = null,
    private val updateChecker: UpdateChecker? = null,
    private val db: SibaqDatabase? = null,
) : ViewModel() {

    /**
     * Busy guard for the daily-gift claim. The UI guard is a `remember`
     * flag that resets on rotation / leaving home, while the claim is
     * still in flight and `giftAvailable` is still true — a second claim
     * then passed the same date check before the first wrote the date
     * and granted the gift twice. This survives in the ViewModel.
     */
    private val giftClaimInFlight = AtomicBoolean(false)

    private val _ui = MutableStateFlow(HomeUiState())
    val ui: StateFlow<HomeUiState> = _ui.asStateFlow()

    init {
        refresh()
    }

    fun refresh() {
        viewModelScope.launch {
            val profile = profiles.get()
            val today = LocalDate.now()
            val streak = settings.streakDays.first()
            val giftAvailable = StreakRules.giftAvailable(
                settings.getLastGiftDate()?.let { LocalDate.parse(it) },
                today,
            )
            val dailyDone = daily?.let { !it.canPlayToday(today.toString()) } ?: false
            val questsDone = quests?.let {
                it.progressToday(today.toString()).count { (_, progress, claimed) ->
                    claimed || progress > 0
                }
            } ?: 0
            // Weekly league (slice 8): this ISO week's points + tier.
            val weekId = WeeklyLeague.weekIdFor(today)
            val weeklyPoints = weeklyLeague?.pointsForWeek(weekId) ?: 0
            // Discover (slice 8): local trending + recent opponents.
            val trending = DiscoverRules.topCategories(settings.getCategoryPlayCounts(), limit = 3)
            val recentOpponents = db?.raceHistoryDao()?.recent()
                ?.filter { it.opponentName.isNotBlank() && it.opponentName != "سراج" }
                ?.groupBy { it.opponentName }
                ?.map { (name, races) -> name to (races.maxOfOrNull { it.score } ?: 0) }
                ?.sortedByDescending { it.second }
                ?.take(5) ?: emptyList()
            // «أسئلة جديدة لك»: regular-bank questions never answered.
            val newQuestionsCount = db?.let {
                val bankIds = it.questionDao().allRegular().map { q -> q.id }
                if (bankIds.isEmpty()) null else {
                    com.sibaqalmaalumat.app.domain.usecase.SeenQuestionsRules
                        .newQuestionsCount(bankIds, settings.getSeenQuestionIds())
                }
            }
            val campaignLevel = settings.getUnlockedLevel().coerceIn(1, 50)
            val campaignCompletedCount = db?.campaignDao()?.all()?.count { it.stars > 0 } ?: 0
            val campaignCompleted = campaignCompletedCount >= 50
            _ui.value = HomeUiState(
                profile = profile,
                streakDays = streak,
                giftAvailable = giftAvailable,
                giftResult = _ui.value.giftResult,
                dailyDone = dailyDone,
                questsDone = questsDone,
                loading = false,
                weeklyPoints = weeklyPoints,
                weeklyTier = WeeklyLeague.tierForWeeklyPoints(weeklyPoints),
                trending = trending,
                recentOpponents = recentOpponents,
                updateInfo = _ui.value.updateInfo,
                newQuestionsCount = newQuestionsCount,
                campaignLevel = campaignLevel,
                campaignCompletedCount = campaignCompletedCount,
                campaignCompleted = campaignCompleted,
            )
            checkUpdate()
        }
    }

    /**
     * Daily update check (slice 8, SPEC §4.14, ported from
     * repo-web/update-check.js): at most once a day, and only after a
     * successful fetch is the last-check day written — a failed fetch
     * never consumes the day. The card shows only for a strictly newer
     * version that was not dismissed today.
     */
    fun checkUpdate() {
        val checker = updateChecker ?: run {
            // No checker wired (unit tests): fall back to the stored latest info.
            viewModelScope.launch { applyStoredUpdateInfo() }
            return
        }
        viewModelScope.launch {
            val today = LocalDate.now().toString()
            val lastCheckDay = runCatching {
                java.time.Instant.ofEpochMilli(settings.getUpdateLastCheck())
                    .atZone(java.time.ZoneId.systemDefault()).toLocalDate().toString()
            }.getOrDefault("")
            if (lastCheckDay == today) {
                applyStoredUpdateInfo()
                return@launch
            }
            val info = checker.fetchLatest() ?: return@launch
            settings.setUpdateLastCheck(System.currentTimeMillis())
            settings.setUpdateLatest(info.version, info.apkUrl, info.notes)
            applyStoredUpdateInfo()
        }
    }

    private suspend fun applyStoredUpdateInfo() {
        val today = LocalDate.now().toString()
        val version = settings.getUpdateLatestVersion() ?: return
        val url = settings.getUpdateLatestUrl() ?: return
        // A URL stored before v1.0.5 was never validated — never show it.
        if (!UpdateCheck.isTrustedApkUrl(url)) return
        if (!UpdateCheck.isUpdateAvailable(version, UpdateCheck.CURRENT_VERSION)) return
        if (settings.getUpdateDismissedDate() == "$today|$version") return
        _ui.value = _ui.value.copy(
            updateInfo = LatestInfo(version, url, settings.getUpdateLatestNotes() ?: ""),
        )
    }

    /** «لا تذكرني اليوم»: dismiss this version for today only. */
    fun dismissUpdateToday() {
        viewModelScope.launch {
            val version = _ui.value.updateInfo?.version ?: return@launch
            settings.setUpdateDismissedDate("${LocalDate.now()}|$version")
            _ui.value = _ui.value.copy(updateInfo = null)
        }
    }

    /**
     * Claim the daily entry gift (SPEC §2.7-هـ): +25 XP or one extra power,
     * decided by a date seed so the same day always grants the same gift.
     */
    fun claimDailyGift() {
        if (!giftClaimInFlight.compareAndSet(false, true)) return
        viewModelScope.launch {
          try {
            val today = LocalDate.now()
            if (!StreakRules.giftAvailable(settings.getLastGiftDate()?.let { LocalDate.parse(it) }, today)) return@launch
            val dateSeed = today.year * 10000 + today.monthValue * 100 + today.dayOfMonth
            val rng = Mulberry32(dateSeed)
            val profile = profiles.get()
            val resultText = if (rng.nextDouble() < 0.5) {
                profiles.save(profile.copy(xp = profile.xp + Scoring.DAILY_ENTRY_GIFT_XP))
                "${Scoring.DAILY_ENTRY_GIFT_XP} نقطة خبرة"
            } else {
                val power = Power.entries[rng.nextInt(Power.entries.size)]
                val granted = powers?.add(power, 1) ?: 0
                if (granted > 0) {
                    "قدرة ${power.labelAr} إضافية"
                } else {
                    // At the inventory cap the power grant is 0 — pay the
                    // XP gift instead of consuming the day for nothing.
                    profiles.save(profile.copy(xp = profile.xp + Scoring.DAILY_ENTRY_GIFT_XP))
                    "قدرة ${power.labelAr} ممتلئة — أخذت ${Scoring.DAILY_ENTRY_GIFT_XP} نقطة خبرة بدلاً منها"
                }
            }
            settings.setLastGiftDate(today.toString())
            _ui.value = _ui.value.copy(giftAvailable = false, giftResult = resultText)
            refresh()
          } finally {
            giftClaimInFlight.set(false)
          }
        }
    }
}

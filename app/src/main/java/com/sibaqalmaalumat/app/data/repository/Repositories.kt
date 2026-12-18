package com.sibaqalmaalumat.app.data.repository

import com.sibaqalmaalumat.app.data.local.BankLoader
import com.sibaqalmaalumat.app.data.local.ProfileEntity
import com.sibaqalmaalumat.app.data.local.RaceHistoryEntity
import com.sibaqalmaalumat.app.data.local.SibaqDatabase
import com.sibaqalmaalumat.app.domain.model.Achievement
import com.sibaqalmaalumat.app.domain.model.Profile
import com.sibaqalmaalumat.app.domain.model.Question
import com.sibaqalmaalumat.app.domain.model.RaceHistoryEntry
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray

/**
 * Local repositories over Room — the single source of truth for questions
 * and progress (SPEC §5.1). No network is touched here.
 */
/**
 * Process-lifetime cache for the two question banks.
 *
 * Invalidation takes the SAME lock as loading (Konan defect at fd64e10):
 * when it cleared the fields outside the lock, a load that had started
 * before a re-seed and was still converting the old rows wrote the old
 * bank back into the cache after the invalidation, pinning it for the
 * whole process — added/corrected questions never appeared until a
 * restart. Now invalidation waits for any in-flight load to finish and
 * then clears whatever it cached, so the next read reloads fresh rows.
 * An empty result is never cached: a race started before first-launch
 * seeding finishes must not pin an empty bank for the whole process.
 */
internal class QuestionBankCache<T> {

    @Volatile
    private var cachedRegular: List<T>? = null

    @Volatile
    private var cachedHifz: List<T>? = null

    private val cacheLock = kotlinx.coroutines.sync.Mutex()

    /** Drop the cached bank after a re-seed (bank version grew). */
    suspend fun invalidate() {
        cacheLock.withLock {
            cachedRegular = null
            cachedHifz = null
        }
    }

    suspend fun regular(load: suspend () -> List<T>): List<T> {
        cachedRegular?.let { return it }
        return cacheLock.withLock {
            cachedRegular ?: load()
                .also { if (it.isNotEmpty()) cachedRegular = it }
        }
    }

    suspend fun hifz(load: suspend () -> List<T>): List<T> {
        cachedHifz?.let { return it }
        return cacheLock.withLock {
            cachedHifz ?: load()
                .also { if (it.isNotEmpty()) cachedHifz = it }
        }
    }
}

class QuestionRepository(private val db: SibaqDatabase) {

    // The bank is immutable between re-seeds, so load it once per process
    // instead of re-reading + JSON-parsing 1,100+ rows on every race start
    // (regularBank() has 10+ call sites).
    private val cache = QuestionBankCache<Question>()

    /** Drop the cached bank after a re-seed (bank version grew). */
    suspend fun invalidateCache() = cache.invalidate()

    suspend fun regularBank(): List<Question> = cache.regular {
        db.questionDao().allRegular().map { BankLoader.toDomain(it) }
    }

    suspend fun hifzBank(): List<Question> = cache.hifz {
        db.questionDao().allHifz().map { BankLoader.toDomain(it) }
    }

    suspend fun hifzByType(hifzType: String): List<Question> =
        hifzBank().filter { it.hifzType?.id == hifzType }

    suspend fun byCategory(category: String): List<Question> =
        regularBank().filter { it.category == category }

    suspend fun count(): Int = db.questionDao().count()
}

class ProfileRepository(private val db: SibaqDatabase) {

    suspend fun get(): Profile {
        val e = db.profileDao().get() ?: return Profile()
        return Profile(
            name = e.name,
            isGuest = e.isGuest,
            wins = e.wins,
            games = e.games,
            totalAnswered = e.totalAnswered,
            totalCorrect = e.totalCorrect,
            bestStreak = e.bestStreak,
            bestSurvivalStreak = e.bestSurvivalStreak,
            bestTimeTrial60 = e.bestTimeTrial60,
            bestTimeTrial120 = e.bestTimeTrial120,
            xp = e.xp,
            achievements = jsonStrings(e.achievementsJson).toSet(),
            googleEmail = e.googleEmail,
            googleName = e.googleName,
            avatarId = e.avatarId,
            companionId = e.companionId,
            soundFx = e.soundFx,
            music = e.music,
            haptics = e.haptics,
            kidsMode = e.kidsMode,
            language = e.language,
            theme = e.theme,
            rating = e.rating,
        )
    }

    suspend fun save(profile: Profile) {
        db.profileDao().upsert(
            ProfileEntity(
                name = profile.name,
                isGuest = profile.isGuest,
                wins = profile.wins,
                games = profile.games,
                totalAnswered = profile.totalAnswered,
                totalCorrect = profile.totalCorrect,
                bestStreak = profile.bestStreak,
                bestSurvivalStreak = profile.bestSurvivalStreak,
                bestTimeTrial60 = profile.bestTimeTrial60,
                bestTimeTrial120 = profile.bestTimeTrial120,
                xp = profile.xp,
                achievementsJson = JSONArray(profile.achievements.toList()).toString(),
                googleEmail = profile.googleEmail,
                googleName = profile.googleName,
                avatarId = profile.avatarId,
                companionId = profile.companionId,
                soundFx = profile.soundFx,
                music = profile.music,
                haptics = profile.haptics,
                kidsMode = profile.kidsMode,
                language = profile.language,
                theme = profile.theme,
                rating = profile.rating,
            ),
        )
    }

    /**
     * Clear local play data (Konan 2026-12-16): zero the play fields
     * only — identity and settings survive — and actually delete the
     * race history. Returns the cleared profile so callers can
     * re-mirror the preserved settings.
     */
    suspend fun clearPlayData(): Profile {
        val cleared = get().clearedPlayData()
        save(cleared)
        db.raceHistoryDao().deleteAll()
        return cleared
    }

    /** Record a finished race into the profile + history (last 50). */
    suspend fun recordRace(
        profile: Profile,
        won: Boolean,
        correct: Int,
        answered: Int,
        xpEarned: Int,
        bestStreakInRace: Int,
        survivalBest: Int? = null,
        timeTrialBest: Pair<String, Int>? = null,
        entry: RaceHistoryEntry,
    ): Profile {
        val updated = profile.copy(
            games = profile.games + 1,
            wins = profile.wins + if (won) 1 else 0,
            totalAnswered = profile.totalAnswered + answered,
            totalCorrect = profile.totalCorrect + correct,
            xp = profile.xp + xpEarned,
            bestStreak = maxOf(profile.bestStreak, bestStreakInRace),
            bestSurvivalStreak = survivalBest?.let { maxOf(profile.bestSurvivalStreak, it) }
                ?: profile.bestSurvivalStreak,
            bestTimeTrial60 = if (timeTrialBest?.first == "60") {
                maxOf(profile.bestTimeTrial60, timeTrialBest.second)
            } else {
                profile.bestTimeTrial60
            },
            bestTimeTrial120 = if (timeTrialBest?.first == "120") {
                maxOf(profile.bestTimeTrial120, timeTrialBest.second)
            } else {
                profile.bestTimeTrial120
            },
        )
        save(updated)
        db.raceHistoryDao().insert(
            RaceHistoryEntity(
                date = entry.date,
                mode = entry.mode,
                score = entry.score,
                correct = entry.correct,
                total = entry.total,
                won = entry.won,
                opponentName = entry.opponentName,
            ),
        )
        db.raceHistoryDao().trimToLast50()
        return updated
    }

    /**
     * Newly unlocked achievements for a race, given the updated profile.
     * [raceQuestions] is the match length (the perfect-race denominator);
     * it defaults to the answered count for callers without one.
     */
    fun newlyUnlocked(
        profile: Profile,
        raceCorrect: Int,
        raceTotal: Int,
        won: Boolean,
        raceQuestions: Int = raceTotal,
    ): List<Achievement> {
        val unlocked = mutableListOf<Achievement>()
        fun grant(a: Achievement) {
            if (a.id !in profile.achievements) unlocked.add(a)
        }
        if (won) grant(Achievement.FIRST_WIN)
        if (com.sibaqalmaalumat.app.domain.scoring.Scoring.isPerfectRace(raceCorrect, raceQuestions)) {
            grant(Achievement.PERFECT)
        }
        if (profile.games + 1 >= 10) grant(Achievement.RACES_10)
        if (profile.xp >= 500) grant(Achievement.XP_500)
        if (profile.bestStreak >= 3) grant(Achievement.STREAK_3)
        return unlocked
    }

    suspend fun grantAchievements(profile: Profile, achievements: List<Achievement>): Profile {
        if (achievements.isEmpty()) return profile
        val updated = profile.copy(achievements = profile.achievements + achievements.map { it.id })
        save(updated)
        return updated
    }

    suspend fun recentHistory(): List<RaceHistoryEntry> =
        db.raceHistoryDao().recent().map {
            RaceHistoryEntry(it.date, it.mode, it.score, it.correct, it.total, it.won, it.opponentName)
        }

    private fun jsonStrings(json: String): List<String> {
        val array = JSONArray(json)
        return List(array.length()) { array.getString(it) }
    }
}

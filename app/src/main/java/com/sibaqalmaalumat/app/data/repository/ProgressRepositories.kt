package com.sibaqalmaalumat.app.data.repository

import com.sibaqalmaalumat.app.data.local.DailyStateEntity
import com.sibaqalmaalumat.app.data.local.PowerInventoryEntity
import com.sibaqalmaalumat.app.data.local.QuestStateEntity
import com.sibaqalmaalumat.app.data.local.SibaqDatabase
import com.sibaqalmaalumat.app.domain.model.Power
import com.sibaqalmaalumat.app.domain.scoring.Scoring
import com.sibaqalmaalumat.app.domain.usecase.PowerInventory
import com.sibaqalmaalumat.app.domain.usecase.PowerRules
import com.sibaqalmaalumat.app.domain.usecase.QuestRules

/**
 * Remote side of the daily-challenge dual enforcement (SPEC §4.8): the
 * server record (`matches` row of type `daily` for today) is the second
 * proof alongside the local key. Slice 6 provides the Supabase
 * implementation; until then the offline implementation reports "unknown"
 * and the local key alone decides.
 */
interface RemoteDailyStore {
    /** True = completed on the server, false = not completed, null = unknown/offline. */
    suspend fun hasCompletedToday(date: String): Boolean?

    /** Record completion on the server; false = failed (kept local-only). */
    suspend fun recordCompletion(date: String, score: Int = 0, correct: Int = 0, durationSeconds: Long = 0): Boolean
}

object NoRemoteDailyStore : RemoteDailyStore {
    override suspend fun hasCompletedToday(date: String): Boolean? = null
    override suspend fun recordCompletion(date: String, score: Int, correct: Int, durationSeconds: Long): Boolean = false
}

/**
 * Daily challenge completion (SPEC §4.8): enforced locally AND on the
 * server together. A local key alone is never proof when the server can
 * be reached.
 */
class DailyRepository(
    private val db: SibaqDatabase,
    private val remote: RemoteDailyStore = NoRemoteDailyStore,
) {

    /**
     * Can the player still play the daily challenge today?
     * The server check is time-boxed: offline play (Ali: robot/offline
     * first-class) must never stall the home screen or the daily race
     * behind a 30 s socket timeout — unknown means the local key decides.
     */
    suspend fun canPlayToday(date: String): Boolean {
        val local = db.dailyDao().byDate(date)
        if (local?.completed == true) return false
        val remoteDone = try {
            kotlinx.coroutines.withTimeoutOrNull(REMOTE_TIMEOUT_MS) {
                remote.hasCompletedToday(date)
            }
        } catch (_: Exception) {
            null
        }
        return when (remoteDone) {
            true -> {
                markLocalCompleted(date)
                false
            }
            else -> true // false = not done; null = offline/unknown -> local decides
        }
    }

    /**
     * Mark today completed (first call only). Returns true when this call
     * is the first completion today — the caller grants +50 XP then.
     */
    suspend fun completeIfFirst(date: String, score: Int = 0, correct: Int = 0, durationSeconds: Long = 0): Boolean {
        if (!canPlayToday(date)) return false
        markLocalCompleted(date)
        // Best effort, time-boxed; the local key is the fallback and the
        // guest's progress is already saved before any network is touched.
        try {
            kotlinx.coroutines.withTimeoutOrNull(REMOTE_TIMEOUT_MS) {
                remote.recordCompletion(date, score, correct, durationSeconds)
            }
        } catch (_: Exception) {
            // Kept local-only; a later online launch cannot replay today.
        }
        return true
    }

    private companion object {
        const val REMOTE_TIMEOUT_MS = 2_500L
    }

    private suspend fun markLocalCompleted(date: String) {
        val current = db.dailyDao().byDate(date)
        db.dailyDao().upsert(
            (current ?: DailyStateEntity(date = date)).copy(completed = true),
        )
    }
}

/** Power inventory (SPEC §2.8): powers earned by daily play, capped at 5 each. */
class PowerRepository(private val db: SibaqDatabase) {

    suspend fun inventory(): Map<Power, Int> {
        val rows = db.powerDao().all()
        val converted = PowerRules.convertLegacyInventory(rows.associate { it.kind to it.count })
        // Persist the conversion if a retired kind (freeze/double) is
        // still stored — the 2 -> 3 migration normally does this, but a
        // row that slipped through must convert, never vanish silently.
        if (rows.any { it.kind in PowerRules.LEGACY_CONVERSION }) {
            converted.forEach { (power, count) ->
                db.powerDao().upsert(PowerInventoryEntity(kind = power.id, count = count))
            }
            PowerRules.LEGACY_CONVERSION.keys.forEach { db.powerDao().delete(it) }
        }
        return converted
    }

    /**
     * Grant [amount] of [power]; returns how many were actually
     * granted (0 at the cap) so prize callers can pay a fallback
     * instead of silently eating the prize.
     */
    suspend fun add(power: Power, amount: Int = 1): Int {
        val current = inventory()
        val granted = PowerInventory.granted(current, power, amount)
        val next = PowerInventory.add(current, power, amount)
        db.powerDao().upsert(PowerInventoryEntity(kind = power.id, count = next[power] ?: 0))
        return granted
    }

    /** Consume one power; false when none is held. */
    suspend fun use(power: Power): Boolean {
        val next = PowerInventory.use(inventory(), power) ?: return false
        db.powerDao().upsert(PowerInventoryEntity(kind = power.id, count = next[power] ?: 0))
        return true
    }
}

/** Daily quests + streak bonus (SPEC §3.14, §4.14). */
class QuestRepository(private val db: SibaqDatabase) {

    suspend fun today(date: String): Map<String, QuestStateEntity> =
        db.questDao().byDate(date).associateBy { it.questId }

    /** Advance today's counters after a race finishes. */
    suspend fun recordRace(date: String, correct: Int) {
        val rows = today(date)
        val play = rows["play-race"] ?: QuestStateEntity(date, "play-race")
        db.questDao().upsert(play.copy(progress = minOf(1, play.progress + 1)))
        // correct-10 accumulates across today's races: a perfect
        // 5-question match contributes 5, so short matches cannot farm
        // the quest and long ones are capped at its target.
        val correctTarget = QuestRules.quests().first { it.id == "correct-10" }.target
        val answers = rows["correct-10"] ?: QuestStateEntity(date, "correct-10")
        db.questDao().upsert(
            answers.copy(progress = minOf(correctTarget, answers.progress + correct.coerceAtLeast(0))),
        )
    }

    /** Mark the daily quest complete after a daily challenge finishes. */
    suspend fun recordDailyDone(date: String) {
        val rows = today(date)
        val daily = rows["daily"] ?: QuestStateEntity(date, "daily")
        db.questDao().upsert(daily.copy(progress = 1))
    }

    /**
     * Claim a completed quest. Returns the XP granted, or null when the
     * quest is not complete yet or was already claimed.
     */
    suspend fun claim(date: String, questId: String): Int? {
        val quest = QuestRules.quests().firstOrNull { it.id == questId } ?: return null
        // Atomic (Konan defect 2026-12-16): one UPDATE ... WHERE
        // claimed = 0 AND progress >= target; only the caller that
        // flips the row (rows updated == 1) grants XP. A double tap's
        // second claim updates 0 rows and grants nothing.
        val rowsUpdated = db.questDao()
            .claimIfCompleteAndUnclaimed(date, questId, quest.target)
        return if (rowsUpdated == 1) quest.rewardXp else null
    }

    /**
     * Claim the streak bonus (15 x min(7, streakDays) XP), once per day.
     * Returns the XP granted, or null when already claimed or streak is 0.
     */
    suspend fun claimStreakBonus(date: String, streakDays: Int): Int? {
        val bonus = QuestRules.streakBonusXp(streakDays)
        if (bonus <= 0) return null
        // Atomic (Konan defect 2026-12-16): ensure the row exists
        // (INSERT OR IGNORE, race-safe), then flip claimed 0 -> 1 in
        // one UPDATE; only rows updated == 1 grants XP.
        db.questDao().insertIfAbsent(QuestStateEntity(date, "streak-bonus"))
        val rowsUpdated = db.questDao().claimIfUnclaimed(date, "streak-bonus")
        return if (rowsUpdated == 1) bonus else null
    }

    /** Today's quest progress as (quest, progress, claimed) triples. */
    suspend fun progressToday(date: String): List<Triple<QuestRules.Quest, Int, Boolean>> {
        val rows = today(date)
        return QuestRules.quests().map { quest ->
            val row = rows[quest.id]
            Triple(quest, row?.progress ?: 0, row?.claimed ?: false)
        }
    }
}

/** Weekly league points (SPEC §2.8): XP earned in the current Mon-Sun week. */
class WeeklyLeagueRepository(private val db: SibaqDatabase) {

    suspend fun addPoints(weekId: String, xp: Int) {
        val current = db.weeklyLeagueDao().byWeek(weekId)
        val points = (current?.points ?: 0) + xp
        db.weeklyLeagueDao().upsert(
            (current ?: com.sibaqalmaalumat.app.data.local.WeeklyLeagueEntity(weekId = weekId))
                .copy(points = points),
        )
    }

    suspend fun pointsForWeek(weekId: String): Int =
        db.weeklyLeagueDao().byWeek(weekId)?.points ?: 0
}

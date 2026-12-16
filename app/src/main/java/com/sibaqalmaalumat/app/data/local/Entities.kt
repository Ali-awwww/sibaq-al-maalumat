package com.sibaqalmaalumat.app.data.local

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Update

/** Room question row (SPEC §5.1). JSON fields are stored as raw JSON strings. */
@Entity(tableName = "questions")
data class QuestionEntity(
    @PrimaryKey val id: Int,
    val category: String,
    val difficulty: String, // EASY / MEDIUM / HARD
    val type: String, // MCQ / BOOLEAN / ORDER / COMPLETE
    val questionText: String,
    val optionsJson: String, // JSON array of strings
    val correctIndex: Int?,
    val correctOrderJson: String?, // JSON array of strings
    val explanation: String,
    val source: String,
    val enQuestion: String?,
    val enOptionsJson: String?,
    val enExplanation: String?,
    val hifzType: String?, // complete-ayah / order-ayat / mutashabihat / identify-surah
    val isRamadan: Boolean = false,
)

/** One local profile row (id = 1 always). */
@Entity(tableName = "profile")
data class ProfileEntity(
    @PrimaryKey val id: Int = 1,
    val name: String = "ضيف",
    val isGuest: Boolean = true,
    val wins: Int = 0,
    val games: Int = 0,
    val totalAnswered: Int = 0,
    val totalCorrect: Int = 0,
    val bestStreak: Int = 0,
    val bestSurvivalStreak: Int = 0,
    val bestTimeTrial60: Int = 0,
    val bestTimeTrial120: Int = 0,
    val xp: Int = 0,
    val achievementsJson: String = "[]",
    val googleEmail: String? = null,
    val googleName: String? = null,
    val avatarId: String = "default",
    val companionId: String = "siraj",
    val soundFx: Boolean = true,
    val music: Boolean = false,
    val haptics: Boolean = true,
    val kidsMode: Boolean = false,
    val language: String = "ar",
    val theme: String = "dark",
    val rating: Int = 1200,
)

/** One race in the local history (kept to the last 50). */
@Entity(tableName = "race_history")
data class RaceHistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val date: Long,
    val mode: String,
    val score: Int,
    val correct: Int,
    val total: Int,
    val won: Boolean,
    val opponentName: String,
)

/** Campaign progress per level (1-50). */
@Entity(tableName = "campaign_progress")
data class CampaignProgressEntity(
    @PrimaryKey val level: Int,
    val stars: Int = 0,
    val bestScore: Int = 0,
    val unlocked: Boolean = false,
)

/** Hifz tracker: one row per surah/part (1-12). */
@Entity(tableName = "hifz_progress")
data class HifzProgressEntity(
    @PrimaryKey val surahId: Int,
    val memorized: Boolean = false,
)

/** Daily state: one row per date (yyyy-MM-dd). */
@Entity(tableName = "daily_state")
data class DailyStateEntity(
    @PrimaryKey val date: String,
    val completed: Boolean = false,
    val streakDays: Int = 0,
    val lastRewardDate: String? = null,
    val rewardClaimedToday: Boolean = false,
)

/** Power inventory: one row per kind (skip / remove-two / extra-time), 0-5. */
@Entity(tableName = "power_inventory")
data class PowerInventoryEntity(
    @PrimaryKey val kind: String,
    val count: Int = 0,
)

@Dao
interface QuestionDao {
    @Query("SELECT COUNT(*) FROM questions")
    suspend fun count(): Int

    @Query("SELECT * FROM questions WHERE id = :id")
    suspend fun byId(id: Int): QuestionEntity?

    @Query("SELECT * FROM questions WHERE hifzType IS NULL")
    suspend fun allRegular(): List<QuestionEntity>

    @Query("SELECT * FROM questions WHERE hifzType IS NOT NULL")
    suspend fun allHifz(): List<QuestionEntity>

    @Query("SELECT * FROM questions WHERE hifzType = :hifzType")
    suspend fun byHifzType(hifzType: String): List<QuestionEntity>

    @Query("SELECT * FROM questions WHERE category = :category AND hifzType IS NULL")
    suspend fun byCategory(category: String): List<QuestionEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(questions: List<QuestionEntity>)

    @Query("DELETE FROM questions")
    suspend fun deleteAll()

    /** Replace the whole bank atomically (bank update path, PUBLISHING.md). */
    @androidx.room.Transaction
    suspend fun replaceAll(questions: List<QuestionEntity>) {
        deleteAll()
        insertAll(questions)
    }
}

@Dao
interface ProfileDao {
    @Query("SELECT * FROM profile WHERE id = 1")
    suspend fun get(): ProfileEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(profile: ProfileEntity)

    @Update
    suspend fun update(profile: ProfileEntity)
}

@Dao
interface RaceHistoryDao {
    @Query("SELECT * FROM race_history ORDER BY date DESC LIMIT 50")
    suspend fun recent(): List<RaceHistoryEntity>

    @Query("SELECT COUNT(*) FROM race_history")
    suspend fun count(): Int

    @Insert
    suspend fun insert(entry: RaceHistoryEntity): Long

    @Query("DELETE FROM race_history WHERE id NOT IN (SELECT id FROM race_history ORDER BY date DESC LIMIT 50)")
    suspend fun trimToLast50()

    @Query("DELETE FROM race_history")
    suspend fun deleteAll()
}

@Dao
interface CampaignDao {
    @Query("SELECT * FROM campaign_progress ORDER BY level ASC")
    suspend fun all(): List<CampaignProgressEntity>

    @Query("SELECT * FROM campaign_progress WHERE level = :level")
    suspend fun byLevel(level: Int): CampaignProgressEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(progress: CampaignProgressEntity)
}

@Dao
interface HifzDao {
    @Query("SELECT * FROM hifz_progress ORDER BY surahId ASC")
    suspend fun all(): List<HifzProgressEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(progress: HifzProgressEntity)
}

@Dao
interface DailyDao {
    @Query("SELECT * FROM daily_state WHERE date = :date")
    suspend fun byDate(date: String): DailyStateEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(state: DailyStateEntity)
}

@Dao
interface PowerDao {
    @Query("SELECT * FROM power_inventory")
    suspend fun all(): List<PowerInventoryEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(power: PowerInventoryEntity)

    @Query("DELETE FROM power_inventory WHERE kind = :kind")
    suspend fun delete(kind: String)
}

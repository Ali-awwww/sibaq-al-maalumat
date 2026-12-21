package com.sibaqalmaalumat.app

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.test.core.app.ApplicationProvider
import com.sibaqalmaalumat.app.data.local.MIGRATION_1_2
import com.sibaqalmaalumat.app.data.local.MIGRATION_2_3
import com.sibaqalmaalumat.app.data.local.MIGRATION_3_4
import com.sibaqalmaalumat.app.data.local.MIGRATION_4_5
import com.sibaqalmaalumat.app.data.local.SibaqDatabase
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

// ---- v1 schema, frozen as BUILD-1 shipped it (entities copied verbatim) ----

@Entity(tableName = "questions")
data class V1QuestionEntity(
    @PrimaryKey val id: Int,
    val category: String,
    val difficulty: String,
    val type: String,
    val questionText: String,
    val optionsJson: String,
    val correctIndex: Int?,
    val correctOrderJson: String?,
    val explanation: String,
    val source: String,
    val enQuestion: String?,
    val enOptionsJson: String?,
    val enExplanation: String?,
    val hifzType: String?,
    val isRamadan: Boolean = false,
)

@Entity(tableName = "profile")
data class V1ProfileEntity(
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
)

@Entity(tableName = "race_history")
data class V1RaceHistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val date: Long,
    val mode: String,
    val score: Int,
    val correct: Int,
    val total: Int,
    val won: Boolean,
    val opponentName: String,
)

@Entity(tableName = "campaign_progress")
data class V1CampaignProgressEntity(
    @PrimaryKey val level: Int,
    val stars: Int = 0,
    val bestScore: Int = 0,
    val unlocked: Boolean = false,
)

@Entity(tableName = "hifz_progress")
data class V1HifzProgressEntity(
    @PrimaryKey val surahId: Int,
    val memorized: Boolean = false,
)

@Entity(tableName = "daily_state")
data class V1DailyStateEntity(
    @PrimaryKey val date: String,
    val completed: Boolean = false,
    val streakDays: Int = 0,
    val lastRewardDate: String? = null,
    val rewardClaimedToday: Boolean = false,
)

@Entity(tableName = "power_inventory")
data class V1PowerInventoryEntity(
    @PrimaryKey val kind: String,
    val count: Int = 0,
)

@Dao
interface V1ProfileDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsert(profile: V1ProfileEntity)
}

@Dao
interface V1PowerDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsert(power: V1PowerInventoryEntity)
}

@Database(
    entities = [
        V1QuestionEntity::class,
        V1ProfileEntity::class,
        V1RaceHistoryEntity::class,
        V1CampaignProgressEntity::class,
        V1HifzProgressEntity::class,
        V1DailyStateEntity::class,
        V1PowerInventoryEntity::class,
    ],
    version = 1,
    exportSchema = false,
)
abstract class SibaqDatabaseV1 : RoomDatabase() {
    abstract fun profileDao(): V1ProfileDao
    abstract fun powerDao(): V1PowerDao
}

/**
 * Migration 1 -> 2 test: build a real v1 database with Room, then open the
 * same file as v2 with MIGRATION_1_2 and verify the data survives and the
 * new tables exist.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class MigrationTest {

    @Test
    fun `v1 database migrates to v5 keeping the profile and converting retired powers`() {
        runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbFile = context.getDatabasePath("migration-test.db")
        dbFile.parentFile?.mkdirs()
        if (dbFile.exists()) dbFile.delete()

        // Build v1 and write a profile row.
        val v1 = Room.databaseBuilder(context, SibaqDatabaseV1::class.java, "migration-test.db")
            .allowMainThreadQueries().build()
        v1.profileDao().upsert(V1ProfileEntity(name = "أبو معاذ", xp = 370, wins = 12))
        // Retired powers held before round 2: must convert 1:1, not vanish.
        v1.powerDao().upsert(V1PowerInventoryEntity(kind = "skip", count = 2))
        v1.powerDao().upsert(V1PowerInventoryEntity(kind = "freeze", count = 3))
        v1.powerDao().upsert(V1PowerInventoryEntity(kind = "double", count = 5))
        v1.close()

        // Open as v5: all migrations must run (incl. 4->5 teacher-session composite key).
        val v2 = Room.databaseBuilder(context, SibaqDatabase::class.java, "migration-test.db")
            .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5)
            .allowMainThreadQueries().build()
        val profile = v2.profileDao().get()
        assertNotNull(profile)
        assertEquals("أبو معاذ", profile!!.name)
        assertEquals(370, profile.xp)
        assertEquals(12, profile.wins)
        assertEquals(1200, profile.rating) // default Elo from the migration
        // New tables exist and accept writes.
        v2.questDao().upsert(
            com.sibaqalmaalumat.app.data.local.QuestStateEntity("2026-12-12", "play-race", 1, false),
        )
        assertEquals(1, v2.questDao().byDate("2026-12-12").size)
        // freeze -> remove-two, double -> extra-time, skip untouched.
        val powers = v2.powerDao().all().associate { it.kind to it.count }
        assertEquals(mapOf("skip" to 2, "remove-two" to 3, "extra-time" to 5), powers)
        v2.weeklyLeagueDao().upsert(
            com.sibaqalmaalumat.app.data.local.WeeklyLeagueEntity("2026-W50", 120, "BRONZE"),
        )
        assertEquals(120, v2.weeklyLeagueDao().byWeek("2026-W50")?.points)
        v2.close()
        dbFile.delete()
        }
    }
}

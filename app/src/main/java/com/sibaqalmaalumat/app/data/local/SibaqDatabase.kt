package com.sibaqalmaalumat.app.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.sibaqalmaalumat.app.domain.usecase.PowerRules

/**
 * Migration 1 -> 2 (BUILD-2): Elo rating on the profile row + the new
 * slice 5-8 tables (quests, weekly league, pending reports, match cache,
 * team, teacher sessions, async match cache). The app has not shipped yet
 * (v1.0.0 unreleased), but a real migration keeps existing test installs
 * intact instead of wiping them.
 */
val MIGRATION_1_2: Migration = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE profile ADD COLUMN rating INTEGER NOT NULL DEFAULT 1200")
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `quest_state` (`date` TEXT NOT NULL, `questId` TEXT NOT NULL, " +
                "`progress` INTEGER NOT NULL, `claimed` INTEGER NOT NULL, PRIMARY KEY(`date`, `questId`))",
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `weekly_league` (`weekId` TEXT NOT NULL, `points` INTEGER NOT NULL, " +
                "`tier` TEXT NOT NULL, PRIMARY KEY(`weekId`))",
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `pending_reports` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`questionId` INTEGER NOT NULL, `reason` TEXT NOT NULL, `note` TEXT NOT NULL, `createdAt` INTEGER NOT NULL)",
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `match_cache` (`matchId` TEXT NOT NULL, `mode` TEXT NOT NULL, " +
                "`currentQuestionIndex` INTEGER NOT NULL, `playerScore` INTEGER NOT NULL, " +
                "`questionIdsJson` TEXT NOT NULL, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`matchId`))",
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `team` (`id` INTEGER NOT NULL, `name` TEXT NOT NULL, " +
                "`avatarId` TEXT NOT NULL, `code` TEXT NOT NULL, `membersJson` TEXT NOT NULL, PRIMARY KEY(`id`))",
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `teacher_sessions_local` (`code` TEXT NOT NULL, `role` TEXT NOT NULL, " +
                "`status` TEXT NOT NULL, `currentQuestionId` INTEGER, `answersJson` TEXT NOT NULL, " +
                "`createdAt` INTEGER NOT NULL, `expiresAt` INTEGER NOT NULL, PRIMARY KEY(`code`))",
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `async_match_cache` (`matchId` TEXT NOT NULL, `code` TEXT NOT NULL, " +
                "`mode` TEXT NOT NULL, `status` TEXT NOT NULL, `myScore` INTEGER NOT NULL, " +
                "`opponentScoresJson` TEXT NOT NULL, `mySubmitted` INTEGER NOT NULL, " +
                "`updatedAt` INTEGER NOT NULL, `expiresAt` INTEGER NOT NULL, PRIMARY KEY(`matchId`))",
        )
    }
}

/**
 * Migration 2 -> 3 (round 2): freeze/double retired, replaced by
 * remove-two/extra-time (Ali's final three powers). Stored inventory
 * converts 1:1 — freeze -> remove-two, double -> extra-time — merged
 * and capped at 5 by [PowerRules.convertLegacyInventory], so no earned
 * power is lost. No schema change: kinds are plain strings.
 */
val MIGRATION_2_3: Migration = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        val rows = mutableMapOf<String, Int>()
        db.query("SELECT kind, count FROM power_inventory").use { cursor ->
            while (cursor.moveToNext()) {
                rows[cursor.getString(0)] = cursor.getInt(1)
            }
        }
        if (rows.keys.none { it in PowerRules.LEGACY_CONVERSION }) return
        val converted = PowerRules.convertLegacyInventory(rows)
        db.execSQL("DELETE FROM power_inventory")
        converted.forEach { (power, count) ->
            db.execSQL(
                "INSERT INTO power_inventory (kind, count) VALUES (?, ?)",
                arrayOf<Any>(power.id, count),
            )
        }
    }
}

/** Migration 3 -> 4: stable student identity on the local teacher-session
 *  row, so two students sharing a display name never merge in the report. */
val MIGRATION_3_4: Migration = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE teacher_sessions_local ADD COLUMN studentId TEXT")
    }
}

/**
 * Migration 4 -> 5: the local teacher-session key becomes composite
 * (code, createdAt). The 5-digit code alone was the primary key, so a
 * later session reusing an earlier code replaced its row and erased
 * its report. The table is rebuilt and every existing row is copied.
 */
val MIGRATION_4_5: Migration = object : Migration(4, 5) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `teacher_sessions_local_new` (`code` TEXT NOT NULL, " +
                "`role` TEXT NOT NULL, `status` TEXT NOT NULL, `currentQuestionId` INTEGER, " +
                "`answersJson` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, " +
                "`expiresAt` INTEGER NOT NULL, `studentId` TEXT, " +
                "PRIMARY KEY(`code`, `createdAt`))",
        )
        db.execSQL(
            "INSERT INTO `teacher_sessions_local_new` (`code`, `role`, `status`, " +
                "`currentQuestionId`, `answersJson`, `createdAt`, `expiresAt`, `studentId`) " +
                "SELECT `code`, `role`, `status`, `currentQuestionId`, `answersJson`, " +
                "`createdAt`, `expiresAt`, `studentId` FROM `teacher_sessions_local`",
        )
        db.execSQL("DROP TABLE `teacher_sessions_local`")
        db.execSQL("ALTER TABLE `teacher_sessions_local_new` RENAME TO `teacher_sessions_local`")
    }
}

/** Single local Room database `sibaq.db`, version 5 (SPEC §5.1). */
@Database(
    entities = [
        QuestionEntity::class,
        ProfileEntity::class,
        RaceHistoryEntity::class,
        CampaignProgressEntity::class,
        HifzProgressEntity::class,
        DailyStateEntity::class,
        PowerInventoryEntity::class,
        QuestStateEntity::class,
        WeeklyLeagueEntity::class,
        PendingReportEntity::class,
        MatchCacheEntity::class,
        TeamEntity::class,
        TeacherSessionEntity::class,
        AsyncMatchCacheEntity::class,
    ],
    version = 5,
    exportSchema = false,
)
abstract class SibaqDatabase : RoomDatabase() {
    abstract fun questionDao(): QuestionDao
    abstract fun profileDao(): ProfileDao
    abstract fun raceHistoryDao(): RaceHistoryDao
    abstract fun campaignDao(): CampaignDao
    abstract fun hifzDao(): HifzDao
    abstract fun dailyDao(): DailyDao
    abstract fun powerDao(): PowerDao
    abstract fun questDao(): QuestDao
    abstract fun weeklyLeagueDao(): WeeklyLeagueDao
    abstract fun pendingReportDao(): PendingReportDao
    abstract fun matchCacheDao(): MatchCacheDao
    abstract fun teamDao(): TeamDao
    abstract fun teacherSessionDao(): TeacherSessionDao
    abstract fun asyncMatchCacheDao(): AsyncMatchCacheDao

    companion object {
        @Volatile
        private var instance: SibaqDatabase? = null

        fun get(context: Context): SibaqDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    SibaqDatabase::class.java,
                    "sibaq.db",
                ).addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5).build().also { instance = it }
            }

        /** Test helper: in-memory database. */
        fun inMemory(context: Context): SibaqDatabase =
            Room.inMemoryDatabaseBuilder(context, SibaqDatabase::class.java)
                .allowMainThreadQueries()
                .build()
    }
}

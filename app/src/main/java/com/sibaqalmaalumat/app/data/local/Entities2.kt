package com.sibaqalmaalumat.app.data.local

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query

/** Daily quest progress: one row per (date, questId) (SPEC §5.1). */
@Entity(tableName = "quest_state", primaryKeys = ["date", "questId"])
data class QuestStateEntity(
    val date: String, // yyyy-MM-dd
    val questId: String, // play-race / correct-10 / daily
    val progress: Int = 0,
    val claimed: Boolean = false,
)

/** Weekly league: one row per ISO week (SPEC §5.1, §2.8). */
@Entity(tableName = "weekly_league")
data class WeeklyLeagueEntity(
    @PrimaryKey val weekId: String, // yyyy-Www
    val points: Int = 0,
    val tier: String = "NONE", // NONE / BRONZE / SILVER / GOLD
)

/** Question reports queued for upload when online (SPEC §5.1). */
@Entity(tableName = "pending_reports")
data class PendingReportEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val questionId: Int,
    val reason: String, // empty / wrong_answer / unclear / other
    val note: String = "",
    val createdAt: Long,
)

/** Live-match cache for mid-race rejoin (SPEC §2.2-أ, §5.1). */
@Entity(tableName = "match_cache")
data class MatchCacheEntity(
    @PrimaryKey val matchId: String,
    val mode: String, // random / friend
    val currentQuestionIndex: Int = 0,
    val playerScore: Int = 0,
    val questionIdsJson: String = "[]",
    val updatedAt: Long,
)

/** The player's team (one row, id = 1) — simulated rivals, SPEC §2.2-ج. */
@Entity(tableName = "team")
data class TeamEntity(
    @PrimaryKey val id: Int = 1,
    val name: String = "",
    val avatarId: String = "default",
    val code: String = "",
    val membersJson: String = "[]",
)

/**
 * Teacher sessions recorded locally (SPEC §2.2-د, §5.1).
 *
 * The primary key is composite (code, createdAt): the code is only
 * 5 digits, so a later session reusing an earlier session's code on
 * this device must be a NEW row, never a REPLACE that erases the
 * earlier session's report and answers from the local history.
 */
@Entity(tableName = "teacher_sessions_local", primaryKeys = ["code", "createdAt"])
data class TeacherSessionEntity(
    val code: String, // 5 digits
    val role: String, // host / student
    val status: String = "active", // active / finished
    val currentQuestionId: Int? = null,
    val answersJson: String = "[]",
    val createdAt: Long,
    val expiresAt: Long,
    // Stable student identity (UUID) for role=student; null for host and
    // for rows joined before v4. The display name is NOT identity.
    val studentId: String? = null,
)

/** Async matches cached locally so the list works offline (SPEC §4.11). */
@Entity(tableName = "async_match_cache")
data class AsyncMatchCacheEntity(
    @PrimaryKey val matchId: String,
    val code: String,
    val mode: String = "async",
    val status: String = "waiting", // waiting / playing / finished / expired
    val myScore: Int = 0,
    val opponentScoresJson: String = "{}",
    val mySubmitted: Boolean = false,
    val updatedAt: Long,
    val expiresAt: Long,
)

@Dao
interface QuestDao {
    @Query("SELECT * FROM quest_state WHERE date = :date")
    suspend fun byDate(date: String): List<QuestStateEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(state: QuestStateEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIfAbsent(state: QuestStateEntity): Long

    /**
     * Atomic claim (Konan defect 2026-12-16): flips claimed 0 -> 1 only
     * when the quest is complete and still unclaimed, in one statement.
     * Returns rows updated: 1 = this caller won the claim and may grant
     * XP, 0 = already claimed / incomplete / no row. Two concurrent
     * claims can never both see 1, unlike the old read-then-upsert.
     */
    @Query(
        "UPDATE quest_state SET claimed = 1 WHERE date = :date AND questId = :questId " +
            "AND claimed = 0 AND progress >= :target",
    )
    suspend fun claimIfCompleteAndUnclaimed(date: String, questId: String, target: Int): Int

    /** Atomic claim for rows with no progress target (streak bonus). */
    @Query(
        "UPDATE quest_state SET progress = 1, claimed = 1 WHERE date = :date " +
            "AND questId = :questId AND claimed = 0",
    )
    suspend fun claimIfUnclaimed(date: String, questId: String): Int
}

@Dao
interface WeeklyLeagueDao {
    @Query("SELECT * FROM weekly_league WHERE weekId = :weekId")
    suspend fun byWeek(weekId: String): WeeklyLeagueEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(league: WeeklyLeagueEntity)
}

@Dao
interface PendingReportDao {
    @Query("SELECT * FROM pending_reports ORDER BY createdAt ASC")
    suspend fun all(): List<PendingReportEntity>

    @Insert
    suspend fun insert(report: PendingReportEntity): Long

    @Query("DELETE FROM pending_reports WHERE id = :id")
    suspend fun delete(id: Long)
}

@Dao
interface MatchCacheDao {
    @Query("SELECT * FROM match_cache WHERE matchId = :matchId")
    suspend fun byId(matchId: String): MatchCacheEntity?

    @Query("SELECT * FROM match_cache ORDER BY updatedAt DESC LIMIT 1")
    suspend fun latest(): MatchCacheEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(cache: MatchCacheEntity)

    @Query("DELETE FROM match_cache WHERE matchId = :matchId")
    suspend fun delete(matchId: String)
}

@Dao
interface TeamDao {
    @Query("SELECT * FROM team WHERE id = 1")
    suspend fun get(): TeamEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(team: TeamEntity)

    @Query("DELETE FROM team WHERE id = 1")
    suspend fun clear()
}

@Dao
interface TeacherSessionDao {
    @Query("SELECT * FROM teacher_sessions_local ORDER BY createdAt DESC")
    suspend fun all(): List<TeacherSessionEntity>

    /** The newest row for a code: several sessions may share a code over
     *  time, and the live one is always the most recently created. */
    @Query(
        "SELECT * FROM teacher_sessions_local WHERE code = :code " +
            "ORDER BY createdAt DESC LIMIT 1",
    )
    suspend fun byCode(code: String): TeacherSessionEntity?

    @Query(
        "SELECT * FROM teacher_sessions_local WHERE code = :code AND createdAt = :createdAt",
    )
    suspend fun byCodeAndCreatedAt(code: String, createdAt: Long): TeacherSessionEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(session: TeacherSessionEntity)
}

@Dao
interface AsyncMatchCacheDao {
    @Query("SELECT * FROM async_match_cache ORDER BY updatedAt DESC LIMIT 20")
    suspend fun recent(): List<AsyncMatchCacheEntity>

    @Query("SELECT * FROM async_match_cache WHERE matchId = :matchId")
    suspend fun byId(matchId: String): AsyncMatchCacheEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(match: AsyncMatchCacheEntity)
}

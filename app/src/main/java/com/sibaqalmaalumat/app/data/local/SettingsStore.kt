package com.sibaqalmaalumat.app.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "sibaq_prefs")

/**
 * App settings in DataStore Preferences (SPEC §5.1 keys).
 * The profile row in Room stays the source of truth for game progress;
 * DataStore holds fast-access settings + cross-cutting keys.
 */
class SettingsStore(private val context: Context) {

    companion object {
        val LANGUAGE = stringPreferencesKey("language")
        val THEME = stringPreferencesKey("theme")
        val SOUND_FX = booleanPreferencesKey("sound_fx")
        val MUSIC = booleanPreferencesKey("music")
        val HAPTICS = booleanPreferencesKey("haptics")
        val KIDS_MODE = booleanPreferencesKey("kids_mode")
        val UNLOCKED_LEVEL = intPreferencesKey("unlocked_level")
        val LEAGUE_POINTS = intPreferencesKey("league_points")
        val LEAGUE_ID = stringPreferencesKey("league_id")
        val SEASON_ID = stringPreferencesKey("season_id")
        val ROOM_LAST_CREATED_AT = longPreferencesKey("room_last_created_at")
        val ELO_RETRY_QUEUE = stringPreferencesKey("elo_retry_queue")
        val PROFILE_PUSH_QUEUE = stringPreferencesKey("profile_push_queue")
        val UPDATE_LAST_CHECK = longPreferencesKey("update_last_check")
        val UPDATE_DISMISSED_DATE = stringPreferencesKey("update_dismissed_date")
        val UPDATE_LATEST_VERSION = stringPreferencesKey("update_latest_version")
        val UPDATE_LATEST_URL = stringPreferencesKey("update_latest_url")
        val UPDATE_LATEST_NOTES = stringPreferencesKey("update_latest_notes")
        val LAST_WHEEL_DATE = stringPreferencesKey("last_wheel_date")
        val CATEGORY_PLAY_COUNTS = stringPreferencesKey("category_play_counts")
        val SUPABASE_ACCESS_TOKEN = stringPreferencesKey("supabase_access_token")
        val SUPABASE_REFRESH_TOKEN = stringPreferencesKey("supabase_refresh_token")
        val SUPABASE_USER_ID = stringPreferencesKey("supabase_user_id")
        val SUPABASE_TOKEN_EXPIRES_AT = longPreferencesKey("supabase_token_expires_at")
        val SUPABASE_IS_ANONYMOUS = booleanPreferencesKey("supabase_is_anonymous")
        val ELO_RETRY_QUEUE_DATA = stringPreferencesKey("elo_retry_queue_data")
        val ASYNC_REMIND_PREFIX = "async_remind_"
        val GUEST_LINK_SNAPSHOT = stringPreferencesKey("guest_link_snapshot")
        val PENDING_ACTION = stringPreferencesKey("pending_action")
        val LAST_OPENED_DATE = stringPreferencesKey("last_opened_date")
        val STREAK_DAYS = intPreferencesKey("streak_days")
        val LAST_GIFT_DATE = stringPreferencesKey("last_gift_date")
        val BANK_SEEDED = booleanPreferencesKey("bank_seeded")
        const val SEEN_QUESTION_IDS = "seen_question_ids"
        const val RECENT_QUESTION_IDS = "recent_question_ids"
    }

    val language: Flow<String> = context.dataStore.data.map { it[LANGUAGE] ?: "ar" }
    val theme: Flow<String> = context.dataStore.data.map { it[THEME] ?: "dark" }
    val soundFx: Flow<Boolean> = context.dataStore.data.map { it[SOUND_FX] ?: true }
    val music: Flow<Boolean> = context.dataStore.data.map { it[MUSIC] ?: false }
    val haptics: Flow<Boolean> = context.dataStore.data.map { it[HAPTICS] ?: true }
    val kidsMode: Flow<Boolean> = context.dataStore.data.map { it[KIDS_MODE] ?: false }
    val unlockedLevel: Flow<Int> = context.dataStore.data.map { it[UNLOCKED_LEVEL] ?: 1 }
    val streakDays: Flow<Int> = context.dataStore.data.map { it[STREAK_DAYS] ?: 0 }

    suspend fun setLanguage(value: String) { context.dataStore.edit { it[LANGUAGE] = value } }
    suspend fun setTheme(value: String) { context.dataStore.edit { it[THEME] = value } }
    suspend fun setSoundFx(value: Boolean) { context.dataStore.edit { it[SOUND_FX] = value } }
    suspend fun setMusic(value: Boolean) { context.dataStore.edit { it[MUSIC] = value } }
    suspend fun setHaptics(value: Boolean) { context.dataStore.edit { it[HAPTICS] = value } }
    suspend fun setKidsMode(value: Boolean) { context.dataStore.edit { it[KIDS_MODE] = value } }
    suspend fun setUnlockedLevel(value: Int) { context.dataStore.edit { it[UNLOCKED_LEVEL] = value } }
    suspend fun setStreakDays(value: Int) { context.dataStore.edit { it[STREAK_DAYS] = value } }
    suspend fun setLastOpenedDate(value: String) { context.dataStore.edit { it[LAST_OPENED_DATE] = value } }
    suspend fun setLastGiftDate(value: String) { context.dataStore.edit { it[LAST_GIFT_DATE] = value } }
    suspend fun setRoomLastCreatedAt(value: Long) { context.dataStore.edit { it[ROOM_LAST_CREATED_AT] = value } }
    suspend fun setLastWheelDate(value: String) { context.dataStore.edit { it[LAST_WHEEL_DATE] = value } }
    suspend fun setUpdateLastCheck(value: Long) { context.dataStore.edit { it[UPDATE_LAST_CHECK] = value } }
    suspend fun setUpdateDismissedDate(value: String) { context.dataStore.edit { it[UPDATE_DISMISSED_DATE] = value } }
    suspend fun setUpdateLatest(version: String, url: String, notes: String) {
        context.dataStore.edit {
            it[UPDATE_LATEST_VERSION] = version
            it[UPDATE_LATEST_URL] = url
            it[UPDATE_LATEST_NOTES] = notes
        }
    }
    suspend fun setCategoryPlayCounts(value: String) { context.dataStore.edit { it[CATEGORY_PLAY_COUNTS] = value } }

    // ---- Supabase session (SPEC §5.3) ----
    suspend fun setSupabaseSession(
        accessToken: String,
        refreshToken: String,
        userId: String,
        expiresAtMs: Long,
        isAnonymous: Boolean,
    ) {
        context.dataStore.edit {
            it[SUPABASE_ACCESS_TOKEN] = accessToken
            it[SUPABASE_REFRESH_TOKEN] = refreshToken
            it[SUPABASE_USER_ID] = userId
            it[SUPABASE_TOKEN_EXPIRES_AT] = expiresAtMs
            it[SUPABASE_IS_ANONYMOUS] = isAnonymous
        }
    }

    suspend fun clearSupabaseSession() {
        context.dataStore.edit {
            it.remove(SUPABASE_ACCESS_TOKEN)
            it.remove(SUPABASE_REFRESH_TOKEN)
            it.remove(SUPABASE_USER_ID)
            it.remove(SUPABASE_TOKEN_EXPIRES_AT)
            it.remove(SUPABASE_IS_ANONYMOUS)
        }
    }

    suspend fun setEloRetryQueueJson(value: String) { context.dataStore.edit { it[ELO_RETRY_QUEUE_DATA] = value } }
    suspend fun setPendingAction(value: String?) {
        context.dataStore.edit { if (value == null) it.remove(PENDING_ACTION) else it[PENDING_ACTION] = value }
    }
    suspend fun setBankSeeded(value: Boolean) { context.dataStore.edit { it[BANK_SEEDED] = value } }

    /** Generic key access for per-item keys (async series/reminders, SPEC §5.1). */
    suspend fun getString(key: String): String? =
        context.dataStore.data.first()[stringPreferencesKey(key)]

    suspend fun setString(key: String, value: String) {
        context.dataStore.edit { it[stringPreferencesKey(key)] = value }
    }

    suspend fun getLong(key: String): Long? =
        context.dataStore.data.first()[longPreferencesKey(key)]

    suspend fun setLong(key: String, value: Long) {
        context.dataStore.edit { it[longPreferencesKey(key)] = value }
    }

    suspend fun getLastOpenedDate(): String? = context.dataStore.data.first()[LAST_OPENED_DATE]
    suspend fun getLastGiftDate(): String? = context.dataStore.data.first()[LAST_GIFT_DATE]
    suspend fun getLastWheelDate(): String? = context.dataStore.data.first()[LAST_WHEEL_DATE]
    suspend fun getUpdateLastCheck(): Long = context.dataStore.data.first()[UPDATE_LAST_CHECK] ?: 0L
    suspend fun getUpdateDismissedDate(): String? = context.dataStore.data.first()[UPDATE_DISMISSED_DATE]
    suspend fun getUpdateLatestVersion(): String? = context.dataStore.data.first()[UPDATE_LATEST_VERSION]
    suspend fun getUpdateLatestUrl(): String? = context.dataStore.data.first()[UPDATE_LATEST_URL]
    suspend fun getUpdateLatestNotes(): String? = context.dataStore.data.first()[UPDATE_LATEST_NOTES]
    suspend fun getCategoryPlayCounts(): String? = context.dataStore.data.first()[CATEGORY_PLAY_COUNTS]
    suspend fun getSupabaseAccessToken(): String? = context.dataStore.data.first()[SUPABASE_ACCESS_TOKEN]
    suspend fun getSupabaseRefreshToken(): String? = context.dataStore.data.first()[SUPABASE_REFRESH_TOKEN]
    suspend fun getSupabaseUserId(): String? = context.dataStore.data.first()[SUPABASE_USER_ID]
    suspend fun getSupabaseTokenExpiresAt(): Long = context.dataStore.data.first()[SUPABASE_TOKEN_EXPIRES_AT] ?: 0L
    suspend fun getSupabaseIsAnonymous(): Boolean = context.dataStore.data.first()[SUPABASE_IS_ANONYMOUS] ?: false
    suspend fun getEloRetryQueueJson(): String = context.dataStore.data.first()[ELO_RETRY_QUEUE_DATA] ?: ""
    suspend fun getRoomLastCreatedAt(): Long? = context.dataStore.data.first()[ROOM_LAST_CREATED_AT]
    suspend fun isBankSeeded(): Boolean = context.dataStore.data.first()[BANK_SEEDED] ?: false
    suspend fun getUnlockedLevel(): Int = context.dataStore.data.first()[UNLOCKED_LEVEL] ?: 1

    // ---- Seen questions (v1.0.2): near-repeat prevention + new counter ----

    suspend fun getSeenQuestionIds(): List<Int> =
        com.sibaqalmaalumat.app.domain.usecase.SeenQuestionsRules.decode(getString(SEEN_QUESTION_IDS))

    suspend fun getRecentQuestionIds(): List<Int> =
        com.sibaqalmaalumat.app.domain.usecase.SeenQuestionsRules.decode(getString(RECENT_QUESTION_IDS))

    suspend fun recordSeenQuestions(answeredIds: List<Int>) {
        if (answeredIds.isEmpty()) return
        val rules = com.sibaqalmaalumat.app.domain.usecase.SeenQuestionsRules
        setString(SEEN_QUESTION_IDS, rules.encode(rules.mergeSeen(getSeenQuestionIds(), answeredIds)))
        setString(
            RECENT_QUESTION_IDS,
            rules.encode(rules.mergeRecent(getRecentQuestionIds(), answeredIds)),
        )
    }
}

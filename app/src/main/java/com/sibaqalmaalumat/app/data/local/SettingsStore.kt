package com.sibaqalmaalumat.app.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

// A corrupted preferences file must reset to defaults, not crash-loop
// every read (DataStore throws CorruptionException on each access).
private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(
    name = "sibaq_prefs",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)

/**
 * Session tokens live in their OWN store (v1.0.4): encrypted with a
 * Keystore key and excluded from backup/device-transfer rules, while
 * ordinary settings in sibaq_prefs may still back up.
 */
private val Context.tokenStore: DataStore<Preferences> by preferencesDataStore(
    name = "sibaq_tokens",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)

/**
 * App settings in DataStore Preferences (SPEC §5.1 keys).
 * The profile row in Room stays the source of truth for game progress;
 * DataStore holds fast-access settings + cross-cutting keys.
 */
class SettingsStore(
    private val context: Context,
    private val tokenCipher: TokenCipher = KeystoreTokenCipher(),
    // Injectable for tests (round-2 package E): the preferencesDataStore
    // delegates above are process-wide singletons bound to the first
    // Context's files dir. Under Robolectric each test method gets its
    // own temp dataDir, which is deleted after the method — so the
    // cached delegate kept writing into a deleted directory and every
    // later test in the class failed with "Unable to rename ...tmp",
    // while the Application's async initialize() writer raced the
    // tests on the same shared files. Tests inject DataStores backed
    // by their own temp files; production keeps the delegates.
    private val settingsDataStore: DataStore<Preferences> = context.dataStore,
    private val tokenDataStore: DataStore<Preferences> = context.tokenStore,
) {

    companion object {
        val LANGUAGE = stringPreferencesKey("language")
        val THEME = stringPreferencesKey("theme")
        val SOUND_FX = booleanPreferencesKey("sound_fx")
        val MUSIC = booleanPreferencesKey("music")
        val HAPTICS = booleanPreferencesKey("haptics")
        val KIDS_MODE = booleanPreferencesKey("kids_mode")
        val AUTO_ADVANCE = booleanPreferencesKey("auto_advance")
        val QUESTION_COUNT = intPreferencesKey("question_count")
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
        val SELECTED_CATEGORY = stringPreferencesKey("selected_category")
        val SUPABASE_ACCESS_TOKEN = stringPreferencesKey("supabase_access_token")
        val SUPABASE_REFRESH_TOKEN = stringPreferencesKey("supabase_refresh_token")
        val SUPABASE_USER_ID = stringPreferencesKey("supabase_user_id")
        val SUPABASE_TOKEN_EXPIRES_AT = longPreferencesKey("supabase_token_expires_at")
        val SUPABASE_IS_ANONYMOUS = booleanPreferencesKey("supabase_is_anonymous")
        val PENDING_OAUTH_NONCE_HASH = stringPreferencesKey("pending_oauth_nonce_hash")
        val PENDING_OAUTH_STARTED_AT = longPreferencesKey("pending_oauth_started_at")
        val ELO_RETRY_QUEUE_DATA = stringPreferencesKey("elo_retry_queue_data")
        val RESULT_RETRY_QUEUE_DATA = stringPreferencesKey("result_retry_queue_data")
        val ASYNC_REMIND_PREFIX = "async_remind_"
        val GUEST_LINK_SNAPSHOT = stringPreferencesKey("guest_link_snapshot")
        val PENDING_ACTION = stringPreferencesKey("pending_action")
        val LAST_OPENED_DATE = stringPreferencesKey("last_opened_date")
        val STREAK_DAYS = intPreferencesKey("streak_days")
        val LAST_GIFT_DATE = stringPreferencesKey("last_gift_date")
        val BANK_SEEDED = booleanPreferencesKey("bank_seeded")
        val BANK_VERSION = intPreferencesKey("bank_version")
        const val SEEN_QUESTION_IDS = "seen_question_ids"

        /**
         * Synchronous language mirror (startup, حزمة E): attachBaseContext
         * must pick the locale before the first frame; reading DataStore
         * there meant runBlocking disk I/O on the main thread every cold
         * start. SharedPreferences is the fast mirror; DataStore stays
         * the source of truth and re-syncs the mirror in initialize().
         */
        private const val LANGUAGE_CACHE_PREFS = "sibaq_language_cache"
        private const val LANGUAGE_CACHE_KEY = "language"

        fun cachedLanguage(context: Context): String =
            context.getSharedPreferences(LANGUAGE_CACHE_PREFS, Context.MODE_PRIVATE)
                .getString(LANGUAGE_CACHE_KEY, null) ?: "ar"

        fun cacheLanguage(context: Context, value: String) {
            context.getSharedPreferences(LANGUAGE_CACHE_PREFS, Context.MODE_PRIVATE)
                .edit().putString(LANGUAGE_CACHE_KEY, value).apply()
        }
        const val RECENT_QUESTION_IDS = "recent_question_ids"
    }

    val language: Flow<String> = settingsDataStore.data.map { it[LANGUAGE] ?: "ar" }
    val theme: Flow<String> = settingsDataStore.data.map { it[THEME] ?: "dark" }
    val soundFx: Flow<Boolean> = settingsDataStore.data.map { it[SOUND_FX] ?: true }
    val music: Flow<Boolean> = settingsDataStore.data.map { it[MUSIC] ?: false }
    val haptics: Flow<Boolean> = settingsDataStore.data.map { it[HAPTICS] ?: true }
    val kidsMode: Flow<Boolean> = settingsDataStore.data.map { it[KIDS_MODE] ?: false }
    val autoAdvance: Flow<Boolean> = settingsDataStore.data.map { it[AUTO_ADVANCE] ?: true }

    /**
     * The player's picked match length (5/10/15/20) for training,
     * tournament and hifz; remembered across modes and launches.
     * Anything outside the choices reads back as the historical 10.
     */
    val questionCount: Flow<Int> = settingsDataStore.data.map {
        com.sibaqalmaalumat.app.domain.usecase.MatchLength.sanitize(
            it[QUESTION_COUNT] ?: com.sibaqalmaalumat.app.domain.usecase.MatchLength.DEFAULT,
        )
    }
    val unlockedLevel: Flow<Int> = settingsDataStore.data.map { it[UNLOCKED_LEVEL] ?: 1 }
    val streakDays: Flow<Int> = settingsDataStore.data.map { it[STREAK_DAYS] ?: 0 }

    /** Player-chosen question category (round 2); "" = «الكل», no filter. */
    val selectedCategory: Flow<String> =
        settingsDataStore.data.map { it[SELECTED_CATEGORY] ?: "" }

    suspend fun setLanguage(value: String) {
        settingsDataStore.edit { it[LANGUAGE] = value }
        cacheLanguage(context, value)
    }
    suspend fun setTheme(value: String) { settingsDataStore.edit { it[THEME] = value } }
    suspend fun setSoundFx(value: Boolean) { settingsDataStore.edit { it[SOUND_FX] = value } }
    suspend fun setMusic(value: Boolean) { settingsDataStore.edit { it[MUSIC] = value } }
    suspend fun setHaptics(value: Boolean) { settingsDataStore.edit { it[HAPTICS] = value } }
    suspend fun setKidsMode(value: Boolean) { settingsDataStore.edit { it[KIDS_MODE] = value } }
    suspend fun setAutoAdvance(value: Boolean) { settingsDataStore.edit { it[AUTO_ADVANCE] = value } }
    suspend fun setQuestionCount(value: Int) {
        settingsDataStore.edit {
            it[QUESTION_COUNT] =
                com.sibaqalmaalumat.app.domain.usecase.MatchLength.sanitize(value)
        }
    }
    suspend fun setUnlockedLevel(value: Int) { settingsDataStore.edit { it[UNLOCKED_LEVEL] = value } }
    suspend fun setStreakDays(value: Int) { settingsDataStore.edit { it[STREAK_DAYS] = value } }
    suspend fun setLastOpenedDate(value: String) { settingsDataStore.edit { it[LAST_OPENED_DATE] = value } }
    suspend fun setLastGiftDate(value: String) { settingsDataStore.edit { it[LAST_GIFT_DATE] = value } }
    suspend fun setRoomLastCreatedAt(value: Long) { settingsDataStore.edit { it[ROOM_LAST_CREATED_AT] = value } }
    suspend fun setLastWheelDate(value: String) { settingsDataStore.edit { it[LAST_WHEEL_DATE] = value } }

    /**
     * Atomically claim [date] as the last wheel-spin day: returns true
     * only for the caller that actually wrote it. The check and the
     * write happen inside one DataStore edit transaction, so two
     * concurrent spins (or a spin racing a restart) cannot both pass
     * a separate read-then-write check. The wheel claims BEFORE
     * granting its prize (Konan defect 2026-12-20): a failed claim
     * write grants nothing, and a grant failure after a successful
     * claim can never be re-rolled into a second prize.
     */
    suspend fun claimWheelDate(date: String): Boolean {
        var claimed = false
        settingsDataStore.edit { prefs ->
            if (prefs[LAST_WHEEL_DATE] == date) {
                claimed = false
            } else {
                prefs[LAST_WHEEL_DATE] = date
                claimed = true
            }
        }
        return claimed
    }
    suspend fun setUpdateLastCheck(value: Long) { settingsDataStore.edit { it[UPDATE_LAST_CHECK] = value } }
    suspend fun setUpdateDismissedDate(value: String) { settingsDataStore.edit { it[UPDATE_DISMISSED_DATE] = value } }

    suspend fun setUpdateLatest(version: String, url: String, notes: String) {
        settingsDataStore.edit {
            it[UPDATE_LATEST_VERSION] = version
            it[UPDATE_LATEST_URL] = url
            it[UPDATE_LATEST_NOTES] = notes
        }
    }
    suspend fun setCategoryPlayCounts(value: String) { settingsDataStore.edit { it[CATEGORY_PLAY_COUNTS] = value } }
    suspend fun setSelectedCategory(value: String) { settingsDataStore.edit { it[SELECTED_CATEGORY] = value } }

    // ---- Supabase session (SPEC §5.3; encrypted since v1.0.4) ----
    suspend fun setSupabaseSession(
        accessToken: String,
        refreshToken: String,
        userId: String,
        expiresAtMs: Long,
        isAnonymous: Boolean,
    ) {
        tokenDataStore.edit {
            it[SUPABASE_ACCESS_TOKEN] = tokenCipher.encrypt(accessToken)
            it[SUPABASE_REFRESH_TOKEN] = tokenCipher.encrypt(refreshToken)
            it[SUPABASE_USER_ID] = userId
            it[SUPABASE_TOKEN_EXPIRES_AT] = expiresAtMs
            it[SUPABASE_IS_ANONYMOUS] = isAnonymous
        }
        clearLegacyPlaintextSession()
    }

    suspend fun clearSupabaseSession() {
        tokenDataStore.edit {
            it.remove(SUPABASE_ACCESS_TOKEN)
            it.remove(SUPABASE_REFRESH_TOKEN)
            it.remove(SUPABASE_USER_ID)
            it.remove(SUPABASE_TOKEN_EXPIRES_AT)
            it.remove(SUPABASE_IS_ANONYMOUS)
        }
        clearLegacyPlaintextSession()
    }

    /** Remove pre-v1.0.4 plaintext session keys from the settings store. */
    private suspend fun clearLegacyPlaintextSession() {
        settingsDataStore.edit {
            it.remove(SUPABASE_ACCESS_TOKEN)
            it.remove(SUPABASE_REFRESH_TOKEN)
            it.remove(SUPABASE_USER_ID)
            it.remove(SUPABASE_TOKEN_EXPIRES_AT)
            it.remove(SUPABASE_IS_ANONYMOUS)
        }
    }

    /**
     * One-time migration: a plaintext session left in sibaq_prefs by an
     * older version is re-stored encrypted in the token store, then the
     * plaintext keys are deleted. Runs before every session read.
     */
    private suspend fun migrateLegacySessionIfNeeded() {
        val legacy = settingsDataStore.data.first()
        val access = legacy[SUPABASE_ACCESS_TOKEN]
        val refresh = legacy[SUPABASE_REFRESH_TOKEN]
        val userId = legacy[SUPABASE_USER_ID]
        if (access == null && refresh == null && userId == null) return
        // Plaintext (or partly-plaintext) session keys exist in the
        // backup-eligible settings store. Whatever happens next, they
        // must not stay there: the old code returned early when a token
        // already existed in the token store, and when the legacy set
        // was incomplete — leaving a plaintext refresh token in
        // sibaq_prefs (and in cloud backups) forever.
        try {
            if (tokenDataStore.data.first()[SUPABASE_ACCESS_TOKEN] == null &&
                access != null && refresh != null && userId != null
            ) {
                tokenDataStore.edit {
                    it[SUPABASE_ACCESS_TOKEN] =
                        if (tokenCipher.isEncrypted(access)) access else tokenCipher.encrypt(access)
                    it[SUPABASE_REFRESH_TOKEN] =
                        if (tokenCipher.isEncrypted(refresh)) refresh else tokenCipher.encrypt(refresh)
                    it[SUPABASE_USER_ID] = userId
                    it[SUPABASE_TOKEN_EXPIRES_AT] = legacy[SUPABASE_TOKEN_EXPIRES_AT] ?: 0L
                    it[SUPABASE_IS_ANONYMOUS] = legacy[SUPABASE_IS_ANONYMOUS] ?: false
                }
            }
        } finally {
            clearLegacyPlaintextSession()
        }
    }

    suspend fun getSupabaseAccessToken(): String? {
        migrateLegacySessionIfNeeded()
        val stored = tokenDataStore.data.first()[SUPABASE_ACCESS_TOKEN] ?: return null
        return tokenCipher.decrypt(stored)
    }

    suspend fun getSupabaseRefreshToken(): String? {
        migrateLegacySessionIfNeeded()
        val stored = tokenDataStore.data.first()[SUPABASE_REFRESH_TOKEN] ?: return null
        return tokenCipher.decrypt(stored)
    }

    suspend fun getSupabaseUserId(): String? {
        migrateLegacySessionIfNeeded()
        return tokenDataStore.data.first()[SUPABASE_USER_ID]
    }

    suspend fun getSupabaseTokenExpiresAt(): Long {
        migrateLegacySessionIfNeeded()
        return tokenDataStore.data.first()[SUPABASE_TOKEN_EXPIRES_AT] ?: 0L
    }

    suspend fun getSupabaseIsAnonymous(): Boolean {
        migrateLegacySessionIfNeeded()
        return tokenDataStore.data.first()[SUPABASE_IS_ANONYMOUS] ?: false
    }

    // ---- Pending OAuth flow binding (v1.0.4) ----
    /** Store only the SHA-256 of the flow nonce, with its start time. */
    suspend fun setPendingOAuth(nonceHash: String, startedAtMs: Long) {
        tokenDataStore.edit {
            it[PENDING_OAUTH_NONCE_HASH] = nonceHash
            it[PENDING_OAUTH_STARTED_AT] = startedAtMs
        }
    }

    suspend fun getPendingOAuth(): Pair<String, Long>? {
        val prefs = tokenDataStore.data.first()
        val hash = prefs[PENDING_OAUTH_NONCE_HASH] ?: return null
        return hash to (prefs[PENDING_OAUTH_STARTED_AT] ?: 0L)
    }

    suspend fun clearPendingOAuth() {
        tokenDataStore.edit {
            it.remove(PENDING_OAUTH_NONCE_HASH)
            it.remove(PENDING_OAUTH_STARTED_AT)
        }
    }

    suspend fun setEloRetryQueueJson(value: String) { settingsDataStore.edit { it[ELO_RETRY_QUEUE_DATA] = value } }
    suspend fun setResultRetryQueueJson(value: String) { settingsDataStore.edit { it[RESULT_RETRY_QUEUE_DATA] = value } }
    suspend fun setPendingAction(value: String?) {
        settingsDataStore.edit { if (value == null) it.remove(PENDING_ACTION) else it[PENDING_ACTION] = value }
    }
    suspend fun setBankSeeded(value: Boolean) { settingsDataStore.edit { it[BANK_SEEDED] = value } }
    suspend fun setBankVersion(value: Int) { settingsDataStore.edit { it[BANK_VERSION] = value } }

    /** Generic key access for per-item keys (async series/reminders, SPEC §5.1). */
    suspend fun getString(key: String): String? =
        settingsDataStore.data.first()[stringPreferencesKey(key)]

    suspend fun setString(key: String, value: String) {
        settingsDataStore.edit { it[stringPreferencesKey(key)] = value }
    }

    suspend fun getLong(key: String): Long? =
        settingsDataStore.data.first()[longPreferencesKey(key)]

    suspend fun setLong(key: String, value: Long) {
        settingsDataStore.edit { it[longPreferencesKey(key)] = value }
    }

    suspend fun getLastOpenedDate(): String? = settingsDataStore.data.first()[LAST_OPENED_DATE]
    suspend fun getLastGiftDate(): String? = settingsDataStore.data.first()[LAST_GIFT_DATE]
    suspend fun getLastWheelDate(): String? = settingsDataStore.data.first()[LAST_WHEEL_DATE]
    suspend fun getUpdateLastCheck(): Long = settingsDataStore.data.first()[UPDATE_LAST_CHECK] ?: 0L
    suspend fun getUpdateDismissedDate(): String? = settingsDataStore.data.first()[UPDATE_DISMISSED_DATE]
    suspend fun getUpdateLatestVersion(): String? = settingsDataStore.data.first()[UPDATE_LATEST_VERSION]
    suspend fun getUpdateLatestUrl(): String? = settingsDataStore.data.first()[UPDATE_LATEST_URL]
    suspend fun getUpdateLatestNotes(): String? = settingsDataStore.data.first()[UPDATE_LATEST_NOTES]
    suspend fun getCategoryPlayCounts(): String? = settingsDataStore.data.first()[CATEGORY_PLAY_COUNTS]
    suspend fun getEloRetryQueueJson(): String = settingsDataStore.data.first()[ELO_RETRY_QUEUE_DATA] ?: ""
    suspend fun getResultRetryQueueJson(): String = settingsDataStore.data.first()[RESULT_RETRY_QUEUE_DATA] ?: ""
    suspend fun getRoomLastCreatedAt(): Long? = settingsDataStore.data.first()[ROOM_LAST_CREATED_AT]
    suspend fun isBankSeeded(): Boolean = settingsDataStore.data.first()[BANK_SEEDED] ?: false

    /** Bundled-bank version last seeded into Room (0 = never / pre-versioning). */
    suspend fun getBankVersion(): Int = settingsDataStore.data.first()[BANK_VERSION] ?: 0
    suspend fun getUnlockedLevel(): Int = settingsDataStore.data.first()[UNLOCKED_LEVEL] ?: 1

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

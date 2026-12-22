package com.sibaqalmaalumat.app.data.local

import android.content.Context
import org.json.JSONObject

/**
 * First-run migration from the web app's legacy keys (SPEC §5.1).
 *
 * The web app ran in a Capacitor WebView, so its localStorage does not
 * transfer automatically to the native app. This reads what is reachable:
 * the legacy SharedPreferences file the Capacitor WebView used, when it
 * exists on the device (same app id family). When nothing is reachable the
 * player starts a fresh profile and the migration is recorded as skipped.
 *
 * Two shapes are understood, because the old reader understood neither
 * of the real ones and migration therefore never fired:
 * 1. The web profile blob: `sibaq-profile-v1` (older: `ilmrace-profile-v1`)
 *    holding the JSON profile the web app actually wrote
 *    (xp/games/wins/bestStreak/name), plus `sibaq-campaign-v1` /
 *    `ilmrace-campaign-v1` for the unlocked level.
 * 2. Flat `ilmrace-*` keys whose values may be Numbers OR numeric
 *    Strings (SharedPreferences/localStorage bridges store strings;
 *    casting only to Number silently read every value as 0).
 */
object LegacyMigration {

    data class Result(
        val migrated: Boolean,
        val xp: Int = 0,
        val games: Int = 0,
        val wins: Int = 0,
        val bestStreak: Int = 0,
        val unlockedLevel: Int = 1,
        val name: String? = null,
    )

    private const val LEGACY_PREFS = "CapacitorStorage"

    /** Ceilings for migrated totals; far above any real play, far below overflow. */
    private const val MAX_XP = 100_000_000
    private const val MAX_GAMES = 1_000_000

    /** Keys this migration owns; [clearLegacy] removes only these. */
    private val OWNED_KEYS = listOf(
        "sibaq-profile-v1", "ilmrace-profile-v1",
        "sibaq-campaign-v1", "ilmrace-campaign-v1",
        "ilmrace-xp", "ilmrace-games", "ilmrace-wins",
        "ilmrace-best-streak", "ilmrace-unlocked-level", "ilmrace-name",
    )

    /** Read legacy keys if the old prefs file exists; returns a fresh profile otherwise. */
    fun readLegacy(context: Context): Result {
        return try {
            val prefs = context.getSharedPreferences(LEGACY_PREFS, Context.MODE_PRIVATE)
            parseLegacy(prefs.all)
        } catch (_: Exception) {
            Result(migrated = false)
        }
    }

    /** Pure parse of the legacy map (unit-testable without Android prefs). */
    fun parseLegacy(all: Map<String, *>): Result {
        if (all.isEmpty()) return Result(migrated = false)

        // Shape 1: the web profile JSON blob (what app.js actually wrote).
        val profileJson = (all["sibaq-profile-v1"] as? String)
            ?: (all["ilmrace-profile-v1"] as? String)
        val profile = profileJson?.let {
            try { JSONObject(it) } catch (_: Exception) { null }
        }
        val campaignJson = (all["sibaq-campaign-v1"] as? String)
            ?: (all["ilmrace-campaign-v1"] as? String)
        val campaignLevel = campaignJson?.let {
            try { JSONObject(it).optInt("unlockedLevel", 1) } catch (_: Exception) { null }
        }

        // Shape 2: flat keys, Number or numeric String.
        fun intOf(key: String, jsonKey: String): Int {
            val flat = when (val v = all[key]) {
                is Number -> v.toInt()
                is String -> v.trim().toIntOrNull() ?: v.trim().toDoubleOrNull()?.toInt()
                else -> null
            }
            val fromJson = profile?.let { if (it.has(jsonKey)) it.optInt(jsonKey, 0) else null }
            return maxOf(flat ?: 0, fromJson ?: 0).coerceAtLeast(0)
        }

        // Sanitize consistently (Konan 2026-12-22): legacy values can be
        // contradictory or corrupt. wins/bestStreak can never exceed games
        // (and are 0 when games is 0), and xp/games get sane ceilings well
        // below Int.MAX so a corrupt near-max xp cannot overflow negative
        // on the first XP addition after migration.
        val xp = intOf("ilmrace-xp", "xp").coerceAtMost(MAX_XP)
        val games = intOf("ilmrace-games", "games").coerceAtMost(MAX_GAMES)
        val wins = intOf("ilmrace-wins", "wins").coerceAtMost(games)
        val bestStreak = intOf("ilmrace-best-streak", "bestStreak").coerceAtMost(games)
        val unlockedLevel = maxOf(
            intOf("ilmrace-unlocked-level", "unlockedLevel"),
            campaignLevel ?: 1,
        ).coerceIn(1, 50)
        val name = ((all["ilmrace-name"] as? String) ?: profile?.optString("name"))
            ?.trim()?.takeIf { it.isNotEmpty() }?.take(40)

        // Campaign progress alone is still progress (Konan 2026-12-16):
        // a legacy player who only unlocked campaign levels (no XP,
        // games or name recorded) must migrate too, or their unlocked
        // level is silently dropped and the legacy keys never cleared.
        if (xp == 0 && games == 0 && name == null && unlockedLevel <= 1) {
            return Result(migrated = false)
        }
        return Result(
            migrated = true,
            xp = xp,
            games = games,
            wins = wins,
            bestStreak = bestStreak,
            unlockedLevel = unlockedLevel,
            name = name,
        )
    }

    /**
     * Delete only this migration's keys after a successful migration.
     * The old clear() wiped the whole CapacitorStorage file, including
     * keys this app does not own.
     */
    fun clearLegacy(context: Context) {
        try {
            val editor = context.getSharedPreferences(LEGACY_PREFS, Context.MODE_PRIVATE).edit()
            OWNED_KEYS.forEach { editor.remove(it) }
            editor.apply()
        } catch (_: Exception) {
            // Best effort only; a leftover legacy file is harmless.
        }
    }
}

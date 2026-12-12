package com.sibaqalmaalumat.app.data.local

import android.content.Context

/**
 * First-run migration from the web app's `ilmrace-*` keys (SPEC §5.1).
 *
 * The web app ran in a Capacitor WebView, so its localStorage does not
 * transfer automatically to the native app. This reads what is reachable:
 * the legacy SharedPreferences file the Capacitor WebView used, when it
 * exists on the device (same app id family). When nothing is reachable the
 * player starts a fresh profile and the migration is recorded as skipped.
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

    /** Read legacy keys if the old prefs file exists; returns a fresh profile otherwise. */
    fun readLegacy(context: Context): Result {
        return try {
            val prefs = context.getSharedPreferences(LEGACY_PREFS, Context.MODE_PRIVATE)
            val all = prefs.all
            if (all.isEmpty()) return Result(migrated = false)
            val xp = (all["ilmrace-xp"] as? Number)?.toInt() ?: 0
            val games = (all["ilmrace-games"] as? Number)?.toInt() ?: 0
            val wins = (all["ilmrace-wins"] as? Number)?.toInt() ?: 0
            val bestStreak = (all["ilmrace-best-streak"] as? Number)?.toInt() ?: 0
            val unlockedLevel = (all["ilmrace-unlocked-level"] as? Number)?.toInt() ?: 1
            val name = all["ilmrace-name"] as? String
            if (xp == 0 && games == 0 && name == null) return Result(migrated = false)
            Result(
                migrated = true,
                xp = xp,
                games = games,
                wins = wins,
                bestStreak = bestStreak,
                unlockedLevel = unlockedLevel.coerceIn(1, 50),
                name = name,
            )
        } catch (_: Exception) {
            Result(migrated = false)
        }
    }

    /** Delete the legacy keys after a successful migration. */
    fun clearLegacy(context: Context) {
        try {
            context.getSharedPreferences(LEGACY_PREFS, Context.MODE_PRIVATE).edit().clear().apply()
        } catch (_: Exception) {
            // Best effort only; a leftover legacy file is harmless.
        }
    }
}

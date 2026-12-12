package com.sibaqalmaalumat.app.data.remote

import com.sibaqalmaalumat.app.data.repository.RemoteDailyStore

/**
 * Server side of the daily dual enforcement (SPEC §4.8) over Supabase:
 * `hasCompletedToday` reads the `daily` match row; `recordCompletion`
 * writes the rooms + matches + results rows.
 */
class SupabaseDailyStore(
    private val client: SupabaseClient,
    private val auth: SupabaseAuth,
) : RemoteDailyStore {

    override suspend fun hasCompletedToday(date: String): Boolean? {
        val userId = auth.currentUserId() ?: return null
        return client.hasDailyMatch(date, userId)
    }

    override suspend fun recordCompletion(date: String, score: Int, correct: Int, durationSeconds: Long): Boolean {
        val userId = auth.currentUserId() ?: return false
        return client.recordDailyCompletion(date, userId, score, correct, durationSeconds)
    }
}

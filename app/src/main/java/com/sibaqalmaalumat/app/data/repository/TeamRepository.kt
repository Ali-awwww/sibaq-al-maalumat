package com.sibaqalmaalumat.app.data.repository

import com.sibaqalmaalumat.app.data.local.SettingsStore
import com.sibaqalmaalumat.app.data.local.SibaqDatabase
import com.sibaqalmaalumat.app.data.local.TeamEntity
import com.sibaqalmaalumat.app.domain.usecase.TeamRules

/**
 * Teams (SPEC §4.12, §2.2-ج): one local team (name + one of 8 avatars),
 * saved locally and synced into the Supabase Auth user data (`sibaq_team`).
 * Real teams + team chat are LATER — v1 battles are against the three
 * FIXED rival teams as a simulation, and the UI must label them so.
 */
class TeamRepository(
    private val settings: SettingsStore,
    private val db: SibaqDatabase,
) {

    suspend fun myTeam(): TeamEntity? = db.teamDao().get()

    /** Create my team (name + avatar 0–7); returns false when the name is empty. */
    suspend fun createTeam(name: String, avatarId: String): Boolean {
        if (name.isBlank()) return false
        val team = TeamEntity(id = 1, name = name.trim().take(30), avatarId = avatarId, code = genTeamCode())
        db.teamDao().upsert(team)
        settings.setString("sibaq_team", "${team.name}|${team.avatarId}|${team.code}")
        return true
    }

    /** Join by code: only a code that matches a known team works (local directory). */
    suspend fun joinTeam(code: String): TeamEntity? {
        val known = db.teamDao().get()
        if (known != null && known.code == code) return known
        return null
    }

    /**
     * Edit my team (name + avatar) keeping the CURRENT code — the code is
     * the team's identity in battles, so an edit never generates a new
     * one. Returns false when the name is empty or there is no team yet.
     */
    suspend fun updateTeam(name: String, avatarId: String): Boolean {
        if (name.isBlank()) return false
        val current = db.teamDao().get() ?: return false
        val team = current.copy(name = name.trim().take(30), avatarId = avatarId)
        db.teamDao().upsert(team)
        settings.setString("sibaq_team", "${team.name}|${team.avatarId}|${team.code}")
        return true
    }

    suspend fun leaveTeam() {
        db.teamDao().clear()
        settings.setString("sibaq_team", "")
    }

    /** Team total = sum of member scores (SPEC §4.12). */
    fun totalScore(memberScores: List<Int>): Int = TeamRules.teamTotal(memberScores)

    /** Ally points from one race: +3 per correct answer. */
    fun allyPoints(correctCount: Int): Int = TeamRules.allyPointsForCorrectCount(correctCount)

    private fun genTeamCode(): String {
        // Join credential: SecureRandom, not the predictable kotlin.random.
        val chars = ('A'..'Z') + ('0'..'9')
        val random = java.security.SecureRandom()
        return (1..6).map { chars[random.nextInt(chars.size)] }.joinToString("")
    }
}

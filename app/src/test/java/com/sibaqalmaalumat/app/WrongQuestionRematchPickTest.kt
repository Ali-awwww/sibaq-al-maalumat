package com.sibaqalmaalumat.app

import com.sibaqalmaalumat.app.domain.usecase.AsyncRules
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Wrong-question rematch pick (Conan defect 2026-12-17 at d86ded76ea):
 * AsyncViewModel queried results by room.id (results are stored per match
 * row, so the list was always empty and the button silently did nothing),
 * took the first result row as "mine", and the first match row as the
 * opponent — both can be the wrong player. The fix fetches every match
 * row's results and picks by player id via these rules.
 */
class WrongQuestionRematchPickTest {

    @Test
    fun `own result is picked by player id, not first row`() {
        // Opponent's result comes first; mine is second.
        assertEquals(1, AsyncRules.ownResultIndex(listOf("opp", "me"), "me"))
        assertEquals(0, AsyncRules.ownResultIndex(listOf("me", "opp"), "me"))
        assertEquals(2, AsyncRules.ownResultIndex(listOf("a", "b", "me", "c"), "me"))
    }

    @Test
    fun `own result absent gives minus one`() {
        assertEquals(-1, AsyncRules.ownResultIndex(listOf("opp"), "me"))
        assertEquals(-1, AsyncRules.ownResultIndex(emptyList(), "me"))
    }

    @Test
    fun `opponent is first non-self row, never my own first row`() {
        // My row first (the common host case): opponent is the next row.
        assertEquals(1, AsyncRules.opponentMatchIndex(listOf("me", "opp"), "me"))
        assertEquals(0, AsyncRules.opponentMatchIndex(listOf("opp", "me"), "me"))
        assertEquals(2, AsyncRules.opponentMatchIndex(listOf("me", "me", "opp"), "me"))
    }

    @Test
    fun `no opponent yet gives minus one`() {
        assertEquals(-1, AsyncRules.opponentMatchIndex(listOf("me"), "me"))
        assertEquals(-1, AsyncRules.opponentMatchIndex(emptyList(), "me"))
    }
}

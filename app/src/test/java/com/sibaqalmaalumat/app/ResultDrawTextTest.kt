package com.sibaqalmaalumat.app

import com.sibaqalmaalumat.app.domain.model.RaceMode
import com.sibaqalmaalumat.app.domain.model.RaceResult
import com.sibaqalmaalumat.app.ui.result.resultCompanionLine
import com.sibaqalmaalumat.app.ui.result.resultSubtitle
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Draw reads as a draw (Conan defect 2026-12-17 at f1cbd15): the title
 * checked result.draw («تعادل!») but the subtitle and companion line
 * checked only result.won, so a draw (won=false) showed the loss texts
 * «لا بأس — كل سباق يعلمك شيئاً جديداً» and «المحاولة القادمة أفضل».
 */
class ResultDrawTextTest {

    private fun result(mode: RaceMode, player: Int, opponent: Int, won: Boolean) = RaceResult(
        mode = mode,
        playerScore = player,
        opponentScore = opponent,
        opponentName = "الخصم",
        correct = 5,
        total = 10,
        won = won,
        xpEarned = 40,
        answers = emptyList(),
    )

    @Test
    fun `online draw subtitle and companion say draw, not loss`() {
        val draw = result(RaceMode.RANDOM_ONLINE, player = 50, opponent = 50, won = false)
        assertTrue(draw.draw)
        val subtitle = resultSubtitle(draw)
        val companion = resultCompanionLine(draw, "سراج")
        assertTrue(subtitle.contains("تعادل"))
        assertFalse(subtitle.contains("لا بأس"))
        assertTrue(companion.contains("تعادل"))
        assertFalse(companion.contains("المحاولة القادمة أفضل"))
    }

    @Test
    fun `friend room draw subtitle and companion say draw, not loss`() {
        val draw = result(RaceMode.FRIEND_ROOM, player = 30, opponent = 30, won = false)
        assertTrue(draw.draw)
        assertTrue(resultSubtitle(draw).contains("تعادل"))
        assertTrue(resultCompanionLine(draw, "سراج").contains("تعادل"))
    }

    @Test
    fun `win and loss texts unchanged`() {
        val win = result(RaceMode.RANDOM_ONLINE, player = 80, opponent = 60, won = true)
        assertTrue(resultSubtitle(win).contains("تفوقت"))
        assertTrue(resultCompanionLine(win, "سراج").contains("فوز مستحق"))

        val loss = result(RaceMode.RANDOM_ONLINE, player = 40, opponent = 70, won = false)
        assertFalse(loss.draw)
        assertTrue(resultSubtitle(loss).contains("لا بأس"))
        assertTrue(resultCompanionLine(loss, "سراج").contains("المحاولة القادمة أفضل"))
    }
}

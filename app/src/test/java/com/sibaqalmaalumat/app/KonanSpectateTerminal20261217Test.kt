package com.sibaqalmaalumat.app

import com.sibaqalmaalumat.app.ui.online.isTerminalMatchStatus
import com.sibaqalmaalumat.app.ui.online.spectateStatusText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Konan defect at eaa133f763: the spectate polling loop stopped only on
 * "finished", so a match cancelled (player withdrew) or expired while being
 * watched polled every 2 s forever under a «جارٍ الآن…» label. Every terminal
 * status must stop the loop and show its own honest text; live statuses keep
 * polling.
 */
class KonanSpectateTerminal20261217Test {

    @Test
    fun `cancelled and expired stop spectate polling like finished`() {
        assertTrue(isTerminalMatchStatus("finished"))
        assertTrue(isTerminalMatchStatus("cancelled"))
        assertTrue(isTerminalMatchStatus("expired"))
    }

    @Test
    fun `live statuses keep polling`() {
        assertFalse(isTerminalMatchStatus("playing"))
        assertFalse(isTerminalMatchStatus("waiting"))
    }

    @Test
    fun `each terminal status has its own honest text`() {
        assertEquals("انتهت المباراة", spectateStatusText("finished"))
        assertEquals("أُلغيت المباراة", spectateStatusText("cancelled"))
        assertEquals("انتهت صلاحية المباراة", spectateStatusText("expired"))
        assertEquals("جارٍ الآن…", spectateStatusText("playing"))
    }
}

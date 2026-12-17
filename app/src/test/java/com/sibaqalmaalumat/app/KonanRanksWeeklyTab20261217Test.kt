package com.sibaqalmaalumat.app

import com.sibaqalmaalumat.app.ui.profile.shouldShowAllTimeRows
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Weekly tab showed the all-time rows (Conan defect 2026-12-17 at
 * cc9a5ac): RanksScreen built rows from profile.xp and opponents' totals
 * over the whole history, and rendered them under both tabs, so the
 * "الأسبوعي" tab displayed an all-time ranking under a weekly heading
 * despite its own card saying no non-weekly number is shown there.
 */
class KonanRanksWeeklyTab20261217Test {

    @Test
    fun `all-time rows show on the all tab`() {
        assertTrue(shouldShowAllTimeRows(0))
    }

    @Test
    fun `all-time rows never show on the weekly tab`() {
        assertFalse(shouldShowAllTimeRows(1))
    }
}

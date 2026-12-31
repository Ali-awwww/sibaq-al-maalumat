package com.sibaqalmaalumat.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import com.sibaqalmaalumat.app.ui.components.RaceTrack
import com.sibaqalmaalumat.app.ui.theme.SibaqTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Conan defect at ab8d12f7e3: the percentage marks under the race track
 * were spread across the whole row (circle included) with equal spacers,
 * so «25%» sat at the start edge and the fill tip at 25% progress landed
 * near «50%». The marks must span the bar alone, each centred on its true
 * fraction — checked here in RTL, where the fill grows from the right.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "ar-ldrtl-w411dp-h891dp-xhdpi")
class RaceTrackMarksTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ScreenshotHostActivity>()

    private fun centreX(bounds: Rect): Float = (bounds.left + bounds.right) / 2f

    /** Fill-tip x for [fraction] in RTL: the fill grows leftwards from the bar's right edge. */
    private fun fillTipX(bar: Rect, fraction: Float): Float =
        bar.right - fraction * bar.width

    @Test
    fun `marks sit at their true fraction of the bar at 25 and 75 percent`() {
        composeRule.setContent {
            SibaqTheme(theme = "dark") {
                Box(modifier = Modifier.width(360.dp)) {
                    RaceTrack(
                        playerProgress = 0.25f,
                        opponentProgress = 0.75f,
                        playerName = "اللاعب",
                        opponentName = "الخصم",
                    )
                }
            }
        }

        val playerBar = composeRule.onNodeWithContentDescription("اللاعب 25%")
            .fetchSemanticsNode().boundsInRoot
        val opponentBar = composeRule.onNodeWithContentDescription("الخصم 75%")
            .fetchSemanticsNode().boundsInRoot
        // Both lanes share one bar geometry; the marks must align to it.
        assertEquals(playerBar.left, opponentBar.left, 1f)
        assertEquals(playerBar.right, opponentBar.right, 1f)

        val mark25 = composeRule.onNodeWithText("25%").fetchSemanticsNode().boundsInRoot
        val mark50 = composeRule.onNodeWithText("50%").fetchSemanticsNode().boundsInRoot
        val mark75 = composeRule.onNodeWithText("75%").fetchSemanticsNode().boundsInRoot
        val flag = composeRule.onNodeWithContentDescription("خط النهاية").fetchSemanticsNode().boundsInRoot

        // The fill tip at 25% / 75% progress lands on its own mark.
        assertEquals(fillTipX(playerBar, 0.25f), centreX(mark25), 2f)
        assertEquals(fillTipX(opponentBar, 0.75f), centreX(mark75), 2f)
        // 50% is the bar's midpoint and the flag centres on the finish edge.
        assertEquals(fillTipX(playerBar, 0.5f), centreX(mark50), 2f)
        assertEquals(fillTipX(playerBar, 1f), centreX(flag), 2f)
    }
}

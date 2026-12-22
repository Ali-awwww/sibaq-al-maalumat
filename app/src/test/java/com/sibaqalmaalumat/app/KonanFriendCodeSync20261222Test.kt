package com.sibaqalmaalumat.app

import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.sibaqalmaalumat.app.ui.online.rememberFriendRoomCode
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Conan defect at 71a2143: the friend-room code field kept the old code
 * when a new invite link arrived while the sheet was open (remember with
 * no initialCode key), so after a failed auto-join the manual join button
 * joined the old room. Acceptance: sheet open with code A, link with
 * code B arrives, the field shows B.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "ar-ldrtl-w411dp-h891dp-xhdpi")
class KonanFriendCodeSync20261222Test {

    @get:Rule
    val composeRule = createAndroidComposeRule<ScreenshotHostActivity>()

    @Test
    fun `new invite code replaces the field while the sheet is open`() {
        var initialCode by mutableStateOf<String?>("AAAAAA")
        composeRule.setContent {
            val code by rememberFriendRoomCode(initialCode)
            Text(code)
        }
        composeRule.onNodeWithText("AAAAAA").assertIsDisplayed()

        // A second invite link arrives with the sheet still open.
        composeRule.runOnUiThread { initialCode = "BBBBBB" }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("BBBBBB").assertIsDisplayed()
        composeRule.onNodeWithText("AAAAAA").assertDoesNotExist()
    }

    @Test
    fun `no invite code starts empty and manual entry survives recomposition`() {
        var initialCode by mutableStateOf<String?>(null)
        lateinit var field: androidx.compose.runtime.MutableState<String>
        composeRule.setContent {
            field = rememberFriendRoomCode(initialCode)
            Text(field.value.ifEmpty { "فارغ" })
        }
        composeRule.onNodeWithText("فارغ").assertIsDisplayed()

        composeRule.runOnUiThread { field.value = "XYZ123" }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("XYZ123").assertIsDisplayed()
    }
}

package dev.marcdown.bubo.tv

import androidx.compose.runtime.*
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w960dp-h540dp-land-television")
class ReceiverScreenTest {
    @get:Rule val compose = createComposeRule()

    private fun assertCentered(label: String) {
        val button = compose.onNodeWithText(label).fetchSemanticsNode().boundsInRoot
        val text = compose.onNodeWithText(label, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertEquals(button.center.x, text.center.x, 1f)
        assertEquals(button.center.y, text.center.y, 1f)
    }

    @Test fun theRemoteReachesBothIdleActions() {
        var devices = 0
        var toggles = 0
        compose.setContent {
            ReceiverScreen("Lounge", "192.168.1.20", R.string.idle_steps, false, null, false, null,
                { devices++ }, { toggles++ }, {})
        }
        compose.onNodeWithText("192.168.1.20").assertIsDisplayed()
        assertCentered("Paired devices")
        assertCentered("Auto-open off")
        compose.onNodeWithText("Paired devices").assertIsFocused().performKeyInput {
            pressKey(Key.DirectionCenter)
            pressKey(Key.DirectionRight)
        }
        compose.onNodeWithText("Auto-open off").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle {
            assertEquals(1, devices)
            assertEquals(1, toggles)
        }
    }

    @Test fun matchingTheCodeNeverMovesFocusToAllow() {
        var request by mutableStateOf(PairRequest("Phone", "042318"))
        var allowed: Boolean? = null
        compose.setContent {
            ReceiverScreen("Lounge", null, R.string.idle_steps, false, request, false, null, {}, {}) {
                allowed = it
            }
        }
        compose.onNodeWithText("042 318").assertIsDisplayed()
        compose.onNodeWithText("Refuse").assertIsFocused()
        compose.onNodeWithText("Allow").assertIsNotEnabled()
        assertCentered("Refuse")
        assertCentered("Allow")
        request = request.copy(matches = true, enabled = true)
        compose.onNodeWithText("Allow").assertIsEnabled()
        compose.onNodeWithText("Refuse").assertIsFocused()
        assertNull(allowed)
        compose.onNodeWithText("Refuse").performKeyInput { pressKey(Key.DirectionRight) }
        compose.onNodeWithText("Allow").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle { assertEquals(true, allowed) }
    }
}

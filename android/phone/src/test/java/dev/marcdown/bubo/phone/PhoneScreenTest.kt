package dev.marcdown.bubo.phone

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h800dp")
class PhoneScreenTest {
    @get:Rule val compose = createComposeRule()

    @Test fun sharingDefaultsToLandscapeAndCanKeepTheCurrentRotation() {
        var rotate: Boolean? = null
        compose.setContent {
            AppChooser(listOf(App("Clock", 10)), canRotate = false, dismiss = {}) { _, lock -> rotate = lock }
        }
        compose.onNodeWithText("Clock").performClick()
        compose.onNodeWithText("Lock phone in landscape").assertIsOn()
        compose.onNodeWithText("Next").performClick()
        assertEquals(true, rotate)
        compose.onNodeWithText("Lock phone in landscape").performClick().assertIsOff()
        compose.onNodeWithText("Next").performClick()
        assertEquals(false, rotate)
    }

    @Test fun changingRoomsChangesTheDestination() {
        val choices = listOf(TvInfo("1", "Kitchen", true, true), TvInfo("2", "Lounge", true, true))
        var selected by mutableStateOf("1")
        var picked = ""
        compose.setContent {
            MaterialTheme(colorScheme = flightColors()) {
                PhoneScreen(null, null, choices, selected, false, false, { selected = it.id }, {}, {},
                    { picked = selected }, {}, {}, {}, {})
            }
        }
        compose.onNodeWithText("Kitchen").performClick()
        compose.onNodeWithText("Lounge").performClick()
        compose.onNodeWithText("Video from this phone").performClick()
        assertEquals("2", picked)
    }

    @Test fun aPairingCodeCanStartWithZero() {
        var sent = ""
        compose.setContent {
            PairingScreen(Pairing("Lounge", R.string.pair_code, true), {}) { sent = it }
        }
        compose.onNode(hasSetTextAction()).performTextInput("021")
        compose.onNodeWithText("Next").assertIsNotEnabled()
        compose.onNode(hasSetTextAction()).performTextInput("043")
        compose.onNodeWithText("Next").performClick()
        assertEquals("021043", sent)
    }

    @Test fun playbackControlsUseTheCurrentCast() {
        val actions = mutableListOf<String>()
        val info = PlaybackInfo(
            Any(), "Lounge", "paused", 5_000_000, 30_000_000, .5f, null, true,
            { action, amount -> actions.add("$action $amount") }, {}, {}
        )
        compose.setContent {
            MaterialTheme(colorScheme = flightColors()) {
                PhoneScreen(info, null, emptyList(), "", false, false, {}, {}, {}, {}, {}, {}, {}) {
                    actions.add("stop")
                }
            }
        }
        compose.onNodeWithContentDescription("Play").performClick()
        compose.onNodeWithContentDescription("Forward 10 s").performClick()
        compose.onNodeWithContentDescription("Back 10 s").performClick()
        compose.onNodeWithText("Stop casting").performScrollTo().performClick()
        assertEquals(listOf("toggle 0", "seek 10", "seek -10", "stop"), actions)
    }
}

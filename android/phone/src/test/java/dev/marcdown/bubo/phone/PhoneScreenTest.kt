package dev.marcdown.bubo.phone

import android.content.ContentResolver
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.net.Uri
import android.util.Size
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.*
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.mockito.Mockito.*
import java.util.concurrent.atomic.AtomicInteger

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
            { action, amount -> actions.add("$action $amount") }, { actions.add("position $it") }, { actions.add("volume $it") }
        )
        compose.setContent {
            MaterialTheme(colorScheme = flightColors()) {
                PhoneScreen(info, null, emptyList(), "", false, false, {}, {}, {}, {}, {}, {}, {}, { actions.add("stop") })
            }
        }
        compose.onNodeWithContentDescription("Play").performClick()
        compose.onNodeWithContentDescription("Forward 10 s").performClick()
        compose.onNodeWithContentDescription("Back 10 s").performClick()
        compose.onNodeWithContentDescription("Position").performSemanticsAction(SemanticsActions.SetProgress) { it(.5f) }
        compose.onNodeWithContentDescription("TV volume").performSemanticsAction(SemanticsActions.SetProgress) { it(.75f) }
        compose.onNodeWithText("Stop casting").performScrollTo().performClick()
        assertEquals(listOf("toggle 0", "seek 10", "seek -10", "position 15000000", "volume 0.75", "stop"), actions)
    }

    @Test fun nightglassShowsWhatToTypeUntilTheTvIsWatching() {
        val tv = TvInfo("n", "Nightglass", true, true, "Address 192.168.1.20 · Code 1234 5678")
        var state by mutableStateOf("buffering")
        compose.setContent {
            MaterialTheme(colorScheme = flightColors()) {
                PhoneScreen(PlaybackInfo(Any(), tv.name, state, 0, 0, .5f, null, true, { _, _ -> }, {}, {}), null,
                    listOf(tv), tv.id, false, false, {}, {}, {}, {}, {}, {}, {}, {})
            }
        }
        compose.onNodeWithText(tv.setup!!).assertExists()
        compose.onNodeWithText("Open the Bubo Cast channel in Nightglass on the TV.").assertExists()
        state = "playing"
        compose.onNodeWithText(tv.setup).assertDoesNotExist()
    }

    @Test @Config(qualifiers = "w400dp-h800dp-night")
    fun unavailableArtworkDoesNotPreventControlOfTheNextSession() {
        val uri = Uri.parse("content://media/42")
        val bitmap = Bitmap.createBitmap(160, 90, Bitmap.Config.ARGB_8888)
        val resolver = mock(ContentResolver::class.java)
        val requests = AtomicInteger()
        `when`(resolver.loadThumbnail(uri, Size(800, 450), null)).thenAnswer {
            when (requests.incrementAndGet()) {
                1 -> throw java.io.IOException()
                2 -> throw IllegalArgumentException()
                else -> bitmap
            }
        }
        var playback by mutableStateOf(PlaybackInfo(
            Any(), "Bedroom", "playing", 0, 0, .5f, uri, false, { _, _ -> }, {}, {}
        ))
        compose.setContent {
            val context = LocalContext.current
            val wrapper = remember { object : ContextWrapper(context) {
                override fun getContentResolver() = resolver
            } }
            CompositionLocalProvider(LocalContext provides wrapper) {
                MaterialTheme(colorScheme = flightColors()) {
                    PhoneScreen(playback, null, emptyList(), "", false, false, {}, {}, {}, {}, {}, {}, {}, {})
                }
            }
        }
        for (i in 1..3) {
            compose.waitForIdle()
            compose.waitUntil(5000) { requests.get() >= i }
            compose.onNodeWithText("Playing on").assertExists()
            compose.onNodeWithText("Stop casting").assertExists()
            if (i < 3) compose.runOnIdle { playback = playback.copy(session = Any()) }
        }
        verify(resolver, times(3)).loadThumbnail(uri, Size(800, 450), null)
    }
}

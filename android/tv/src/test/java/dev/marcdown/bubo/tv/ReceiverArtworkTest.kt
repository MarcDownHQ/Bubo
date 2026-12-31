package dev.marcdown.bubo.tv

import androidx.compose.runtime.*
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w960dp-h540dp-land-television")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReceiverArtworkTest {
    @get:Rule val compose = createComposeRule()

    @Test fun changingFromIdleToPairingReplacesBackdropAndShowsTheCode() {
        var request by mutableStateOf<PairRequest?>(null)
        var playing by mutableStateOf(false)
        lateinit var root: View
        fun render() = compose.runOnIdle {
            val image = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
            root.draw(Canvas(image))
            image
        }
        compose.setContent {
            root = LocalView.current.rootView
            ReceiverScreen("Lounge", null, R.string.idle_steps, false, request, playing, "Paused", {}, {}, {})
        }
        compose.onNodeWithText("Lounge").assertIsDisplayed()
        val idle = render()
        request = PairRequest("Phone", "042318")
        compose.onNodeWithText("042 318").assertIsDisplayed()
        val pairing = render()
        assertTrue((1..8).any { column ->
            val x = idle.width * column / 9
            val y = idle.height / 2
            idle.getPixel(x, y) != pairing.getPixel(x, y)
        })
        playing = true
        request = null
        compose.onNodeWithText("Paused").assertIsDisplayed()
        compose.onNodeWithText("042 318").assertDoesNotExist()
    }
}

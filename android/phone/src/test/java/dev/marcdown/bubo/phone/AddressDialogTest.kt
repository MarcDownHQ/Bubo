package dev.marcdown.bubo.phone

import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.AnnotatedString
import androidx.core.view.allViews
import java.time.Duration
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h800dp")
@OptIn(ExperimentalComposeUiApi::class)
class AddressDialogTest {
    @Test fun onlyNonblankAddressesCanBeSubmitted() {
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
            var address = ""
            controller.get().setContent { AddressDialog({}, { address = it }) }
            fun nodes(): List<SemanticsNode> {
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(120))
                val decor = ShadowDialog.getLatestDialog().window!!.decorView
                val root = decor.allViews.filterIsInstance<ViewRootForTest>().single()
                return root.semanticsOwner.getAllSemanticsNodes(mergingEnabled = true)
            }
            fun next() = nodes().single { node ->
                node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == "Next" } == true
            }
            assertTrue(SemanticsProperties.Disabled in next().config)
            val field = nodes().single { SemanticsActions.SetText in it.config }
            field.config[SemanticsActions.SetText].action!!.invoke(AnnotatedString("192.168.10.1"))
            assertFalse(SemanticsProperties.Disabled in next().config)
            next().config[SemanticsActions.OnClick].action!!.invoke()
            assertEquals("192.168.10.1", address)
        }
    }
}

package dev.marcdown.bubo.phone

import android.Manifest.permission.POST_NOTIFICATIONS
import android.Manifest.permission.RECORD_AUDIO
import android.app.Activity.RESULT_OK
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.net.Uri
import android.net.nsd.NsdServiceInfo
import java.net.InetAddress
import android.provider.Settings
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import dev.marcdown.bubo.core.Link
import dev.marcdown.bubo.core.Peers
import dev.marcdown.bubo.testing.LocalDiscovery
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.*
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w500dp-h950dp", shadows = [LocalDiscovery::class, LandscapeLockTest.RotationSettings::class])
class MainActivityTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()
    private val app get() = compose.activity
    private val tvs get() = Tvs.of(app)
    private val room = Peers.Peer("a".repeat(64), "Kitchen", "", 0)
    private val uri = Uri.parse("content://media/1")

    @After fun reset() {
        CastService.running = null
        CastService.ended = null
        ReflectionHelpers.setStaticField(Tvs::class.java, "shared", null)
    }

    private fun text(label: String) = compose.onNodeWithText(label)
    private fun tap(label: String) = text(label).performSemanticsAction(SemanticsActions.OnClick)
    private fun icon(label: String) = compose.onNodeWithContentDescription(label).performClick()
    private fun redraw() = compose.runOnIdle { CastService.screen.run() }
    private fun add(vararg peers: Peers.Peer) {
        compose.runOnIdle {
            peers.forEach(tvs.peers::save)
            tvs.changed()
        }
        compose.waitForIdle()
    }

    @Test fun chooseAndForgetPairedDevices() {
        val other = Peers.Peer("b".repeat(64), "Den", "", 0)
        add(room, other)
        icon("Remove Den?")
        tap("Cancel")
        assertNotNull(tvs.peers.find(other.id()))
        tap("Kitchen")
        assertEquals(room.id(), CastService.settings(app).getString("tv", null))
        tap("Kitchen")
        icon("Remove Den?")
        tap("Remove")
        tap("Close")
        assertNull(tvs.peers.find(other.id()))
        text("Not seen on the network").assertExists()
    }

    @Test fun nightglassIsAddedWithAnAddressAndCode() {
        val networks = app.getSystemService(android.net.ConnectivityManager::class.java)
        shadowOf(networks).clearAllNetworks()
        tap("Use Nightglass on a TV")
        text("Connect to Wi-Fi to see the address").assertExists()
        tap("Cancel")
        assertNull(tvs.peers.find(Nightglass.ID))
        val wifi = org.robolectric.shadows.ShadowNetwork.newInstance(7)
        val can = org.robolectric.shadows.ShadowNetworkCapabilities.newInstance()
        shadowOf(can).addTransportType(android.net.NetworkCapabilities.TRANSPORT_WIFI)
        shadowOf(can).addCapability(android.net.NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
        val link = android.net.LinkProperties()
        for (each in listOf("fe80::1", "8.8.8.8", "192.168.1.20"))
            org.robolectric.util.ReflectionHelpers.callInstanceMethod<Boolean>(link, "addLinkAddress",
                org.robolectric.util.ReflectionHelpers.ClassParameter.from(android.net.LinkAddress::class.java,
                    org.robolectric.util.ReflectionHelpers.callConstructor(android.net.LinkAddress::class.java,
                        org.robolectric.util.ReflectionHelpers.ClassParameter.from(InetAddress::class.java, InetAddress.getByName(each)),
                        org.robolectric.util.ReflectionHelpers.ClassParameter.from(Int::class.javaPrimitiveType!!, 24))))
        shadowOf(networks).addNetwork(wifi, null)
        shadowOf(networks).setNetworkCapabilities(wifi, can)
        shadowOf(networks).setLinkProperties(wifi, link)
        tap("Use Nightglass on a TV")
        val code = Nightglass.code(CastService.settings(app)).chunked(4).joinToString(" ")
        text("Address 192.168.1.20 · Code $code").assertExists()
        tap("Done")
        compose.waitForIdle()
        assertEquals(Nightglass.ID, CastService.settings(app).getString("tv", null))
        assertTrue(tvs.list().single().online)
        text("Address 192.168.1.20 · Code $code").assertExists()
        icon("Manage TVs and browsers")
        text("Use Nightglass on a TV").assertDoesNotExist()
        shadowOf(networks).setLinkProperties(wifi, android.net.LinkProperties())
        assertNull(tvs.address())
        shadowOf(networks).setLinkProperties(wifi, null)
        assertNull(tvs.address())
    }

    @Test fun nightglassCanBeAddedFromTheSettings() {
        add(room)
        icon("Manage TVs and browsers")
        tap("Use Nightglass on a TV")
        text(app.getString(R.string.nightglass_install)).assertExists()
        tap("Cancel")
        text("Kitchen").assertExists()
    }

    @Test fun aNewCastClearsTheLastMessage() {
        CastService.ended = "sharing"
        redraw()
        text(app.getString(R.string.end_sharing)).assertExists()
        val service = mock(CastService::class.java)
        `when`(service.cast()).thenReturn(Cast(service, mock(Link::class.java), room, null, null))
        CastService.running = service
        redraw()
        text(app.getString(R.string.end_sharing)).assertDoesNotExist()
    }

    private fun discover() {
        val info = NsdServiceInfo().apply {
            serviceName = room.name
            setAttribute("id", room.id())
            host = InetAddress.getLoopbackAddress()
            port = 46980
        }
        compose.runOnIdle { LocalDiscovery.browser.onServiceFound(info) }
        compose.runOnIdle { LocalDiscovery.resolver.onServiceResolved(info) }
        text("New, tap to add").assertExists()
    }

    @Test fun pairDiscoveredTvAndRetryTheCode() {
        discover()
        lateinit var events: Pairer.View
        mockConstruction(Pairer::class.java) { _, context ->
            assertEquals(room.id(), context.arguments()[2])
            events = context.arguments()[4] as Pairer.View
        }.use { constructor ->
            tap(room.name)
            val field = compose.onNode(hasSetTextAction())
            text("Contacting the TV").assertExists()
            compose.runOnIdle { events.code(false) }
            field.performTextInput("00x01234")
            field.performImeAction()
            verify(constructor.constructed().single()).type("000123")
            compose.runOnIdle { events.code(true) }
            text(app.getString(R.string.pair_again)).assertExists()
            compose.runOnIdle { events.confirm() }
            text(app.getString(R.string.pair_confirm)).assertExists()
            compose.runOnIdle {
                tvs.peers.save(room)
                events.paired(room)
            }
            text("Kitchen is ready.").assertExists()
            assertEquals(room.id(), CastService.settings(app).getString("tv", null))
        }
    }

    @Test fun cancelAndRetryPairing() {
        lateinit var events: Pairer.View
        mockConstruction(Pairer::class.java) { _, context -> events = context.arguments()[4] as Pairer.View }.use {
            discover()
            repeat(2) { attempt ->
                tap(room.name)
                if (attempt == 0) {
                    tap("Cancel")
                    verify(it.constructed().single()).cancel()
                    compose.runOnIdle { events.confirm() }
                    text(app.getString(R.string.pair_confirm)).assertDoesNotExist()
                } else {
                    compose.runOnIdle { events.failed("refused") }
                    text(app.getString(R.string.end_refused)).assertExists()
                }
            }
        }
    }

    @Test fun translatesEndReasonsAndConsumesThemOnce() {
        val reasons = listOf("ended", "stopped", "user", "busy", "closed", "unreachable", "lost", "identity",
            "unpaired", "unsupported", "protected", "version", "refused", "code", "timeout", "address",
            "unreadable", "sharing", "taken", "other")
        val notices = listOf(R.string.end_ended, R.string.end_stopped, R.string.end_user, R.string.end_busy,
            R.string.end_closed, R.string.end_unreachable, R.string.end_lost, R.string.end_identity,
            R.string.end_unpaired, R.string.end_unsupported, R.string.end_protected, R.string.end_version,
            R.string.end_refused, R.string.end_code, R.string.end_timeout, R.string.end_address,
            R.string.end_unreadable, R.string.end_sharing, R.string.browser_taken, R.string.end_error)
        reasons.zip(notices).forEach { (reason, notice) ->
            CastService.ended = reason
            redraw()
            text(app.getString(notice)).assertExists()
            assertNull(CastService.ended)
        }
    }

    @Test fun browserSwitchApprovalAndRevocation() {
        tap("Browser casting")
        assertTrue(CastService.browserOn(app))
        assertEquals(POST_NOTIFICATIONS, shadowOf(app).lastRequestedPermission.requestedPermissions.single())
        assertEquals(CastService::class.java.name, shadowOf(app).nextStartedService.component!!.className)
        val service = mock(CastService::class.java)
        CastService.running = service
        val allow = mock(Runnable::class.java)
        val refuse = mock(Runnable::class.java)
        val ask = Bridge.Ask("Browser", "028391", allow, refuse)
        for (answer in listOf("Refuse", "Allow")) {
            `when`(service.asked()).thenReturn(ask, null)
            redraw()
            text("028 391").assertExists()
            tap(answer)
            text("Connect Browser?").assertDoesNotExist()
        }
        verify(service, times(2)).unask(ask)
        verify(allow).run()
        verify(refuse).run()
        Bridge.browsers(app).edit().putString("browser", "key").apply()
        redraw()
        icon("Manage TVs and browsers")
        tap("Disconnect linked browsers")
        assertTrue(Bridge.browsers(app).all.isEmpty())
        tap("Close")
        text(app.getString(R.string.browser_forgotten)).assertExists()
        tap("Browser casting")
        assertFalse(CastService.browserOn(app))
    }

    @Test fun playbackUpdatesAndRemoteControlsUseTheRunningService() {
        val service = mock(CastService::class.java)
        val link = mock(Link::class.java)
        val cast = Cast(service, link, room, null, null)
        `when`(service.cast()).thenReturn(cast)
        CastService.running = service
        redraw()
        text("Connecting to").assertExists()
        cast.state = "buffering"
        redraw()
        text("Waiting for").assertExists()
        cast.state = "playing"
        redraw()
        text("Playing on").assertExists()
        icon("Pause")
        compose.onNodeWithContentDescription("TV volume").performSemanticsAction(SemanticsActions.SetProgress) { it(.25f) }
        verify(link).send("volume", "level", .25)
        tap("Stop casting")
        verify(service).stop()
    }

    private fun accept(intent: Intent) {
        compose.runOnIdle { InstrumentationRegistry.getInstrumentation().callActivityOnNewIntent(app, intent) }
    }

    @Test fun sharingRequiresASelectionAndContentUriAndConfirmation() {
        accept(Intent(Intent.ACTION_VIEW, uri))
        text(app.getString(R.string.pick_tv)).assertExists()
        add(room)
        tap("Cancel")
        accept(Intent(Intent.ACTION_VIEW, Uri.parse("https://example.invalid/m")))
        text("Play this video on Kitchen?").assertDoesNotExist()
        accept(Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uri))
        compose.activityRule.scenario.recreate()
        text("Play this video on Kitchen?").assertExists()
        tap("Play")
        val sent = shadowOf(app).nextStartedService
        assertEquals(CastService.FILE, sent.action)
        assertEquals(uri, sent.data)
        assertEquals(room.id(), sent.getStringExtra(CastService.TV))
        assertTrue(sent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
    }

    @Test fun picksOnlyVideoFiles() {
        add(room)
        tap("Video from this phone")
        val picker = shadowOf(app).nextStartedActivityForResult.intent
        assertEquals(Intent.ACTION_OPEN_DOCUMENT, picker.action)
        assertEquals("video/*", picker.getStringArrayExtra(Intent.EXTRA_MIME_TYPES)!!.single())
        compose.runOnIdle { shadowOf(app).receiveResult(picker, RESULT_OK, Intent().setData(uri)) }
        assertEquals(uri, shadowOf(app).nextStartedService.data)
    }

    private fun chooseApp() {
        add(room)
        val query = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        fun launcher(label: String, id: Int) = ResolveInfo().apply {
            nonLocalizedLabel = label
            activityInfo = ActivityInfo().apply {
                packageName = "example." + label.lowercase()
                name = "Main"
                applicationInfo = ApplicationInfo().apply { uid = id; packageName = "example." + label.lowercase() }
            }
        }
        shadowOf(app.packageManager).addResolveInfoForIntent(query, listOf(launcher("Time", 200), launcher("Calendar", 300)))
        LandscapeLockTest.RotationSettings.allowed = false
        tap("Share an app")
        text("Which app do you want to share?").assertExists()
        tap("Time")
        text("Lock phone in landscape").assertIsOn()
    }

    @Test fun sharingRequiresAudioConsent() {
        chooseApp()
        tap("Lock phone in landscape")
        tap("Next")
        val audio = shadowOf(app).lastRequestedPermission
        assertTrue(RECORD_AUDIO in audio.requestedPermissions)
        compose.runOnIdle {
            app.onRequestPermissionsResult(audio.requestCode, audio.requestedPermissions,
                IntArray(audio.requestedPermissions.size) { PackageManager.PERMISSION_DENIED })
        }
        text(app.getString(R.string.share_audio)).assertExists()
        assertNull(shadowOf(app).nextStartedService)
    }

    @Test fun rotationAndCaptureConsentReachTheSelectedApp() {
        chooseApp()
        tap("Next")
        val access = shadowOf(app).nextStartedActivityForResult.intent
        assertEquals(Settings.ACTION_MANAGE_WRITE_SETTINGS, access.action)
        assertEquals("package:" + app.packageName, access.dataString)
        compose.runOnIdle {
            shadowOf(app.application).grantPermissions(RECORD_AUDIO)
            LandscapeLockTest.RotationSettings.allowed = true
            shadowOf(app).receiveResult(access, RESULT_OK, Intent())
        }
        val projection = shadowOf(app).nextStartedActivityForResult.intent
        val consent = Intent("capture")
        compose.runOnIdle { shadowOf(app).receiveResult(projection, RESULT_OK, consent) }
        val sent = shadowOf(app).nextStartedService
        assertEquals(CastService.SHARE, sent.action)
        assertEquals(room.id(), sent.getStringExtra(CastService.TV))
        assertEquals(200, sent.getIntExtra(CastService.UID, -1))
        assertTrue(sent.getBooleanExtra(CastService.LANDSCAPE, false))
        assertEquals("capture", sent.getParcelableExtra(CastService.CONSENT, Intent::class.java)?.action)
    }
}

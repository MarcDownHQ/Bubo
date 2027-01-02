package dev.marcdown.bubo.phone

import android.Manifest.permission.POST_NOTIFICATIONS
import android.Manifest.permission.RECORD_AUDIO
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import dev.marcdown.bubo.core.Peers

private const val CHOSEN = "tv"

internal data class PlaybackInfo(
    val session: Any, val tv: String, val state: String, val position: Long, val duration: Long,
    val volume: Float, val preview: Uri?, val controllable: Boolean, val control: (String, Long) -> Unit,
    val seek: (Long) -> Unit, val setVolume: (Float) -> Unit
)

private fun Cast.snapshot() = PlaybackInfo(
    this, tv, state, position, duration(), volume.toFloat(), preview(), controllable(), ::control, ::seek
) { link.send("volume", "level", it.toDouble()) }

internal data class TvInfo(val id: String, val name: String, val paired: Boolean, val online: Boolean, val setup: String? = null)

internal data class Pairing(val name: String, val message: Int, val entering: Boolean = false)
internal data class App(val label: String, val uid: Int)

class MainActivity : ComponentActivity() {
    private val tvs by lazy { Tvs.of(this) }
    private val settings by lazy { CastService.settings(this) }
    private var devices by mutableStateOf<List<TvInfo>>(emptyList())
    private var selected by mutableStateOf("")
    private var playback by mutableStateOf<PlaybackInfo?>(null)
    private var notice by mutableStateOf<String?>(null)
    private var browserOn by mutableStateOf(false)
    private var linked by mutableStateOf(false)
    private var browserAsk by mutableStateOf<Bridge.Ask?>(null)
    private var pairing by mutableStateOf<Pairing?>(null)
    private var guide by mutableStateOf(false)
    private var pairer: Pairer? = null
    private var attempt = 0
    private var shared by mutableStateOf<Uri?>(null)
    private var apps by mutableStateOf<List<App>?>(null)
    private var captureUid = -1
    private var landscape = false
    private var target: String? = null

    private val refresh = Runnable {
        devices = tvs.list().map { TvInfo(it.id, it.name, it.paired, it.online, if (it.id == Nightglass.ID) setup() else null) }
        selected = chosen()?.id().orEmpty()
        redraw.run()
    }

    private val redraw = Runnable {
        val service = CastService.running
        val before = playback
        playback = service?.cast()?.snapshot()
        if (before == null && playback != null) notice = null
        if (playback == null) CastService.ended?.let {
            notice = getString(errorMessage(it))
            CastService.ended = null
        }
        browserAsk = service?.asked()
        browserOn = CastService.browserOn(this)
        linked = Bridge.browsers(this).all.isNotEmpty()
    }

    private val notifications = registerForActivityResult(RequestPermission()) {}
    private val pick = registerForActivityResult(OpenDocument()) { it?.let(::play) }
    private val project = registerForActivityResult(StartActivityForResult()) { result ->
        val data = result.data
        val tv = target
        if (result.resultCode == RESULT_OK && data != null && tv != null && captureUid != -1) {
            CastService.send(this, Intent(CastService.SHARE).putExtra(CastService.CONSENT, data)
                .putExtra(CastService.LANDSCAPE, landscape)
                .putExtra(CastService.UID, captureUid).putExtra(CastService.TV, tv))
        }
    }
    private val permissions = registerForActivityResult(RequestMultiplePermissions()) {
        if (granted(RECORD_AUDIO)) capture() else notice = getString(R.string.share_audio)
    }
    private val rotationAccess = registerForActivityResult(StartActivityForResult()) {
        if (CastService.running?.cast() == null) LandscapeLock.restore(this)
        requestAudio()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val state = savedInstanceState
        enableEdgeToEdge()
        if (CastService.running?.cast() == null) {
            LandscapeLock.restore(this)
            MediaMute.restore(this)
        }
        captureUid = state?.getInt("uid") ?: -1
        landscape = state?.getBoolean(CastService.LANDSCAPE) ?: false
        target = state?.getString("target")
        if (state == null) take(intent) else shared = state.getString("shared")?.let(Uri::parse)
        setContent {
            MaterialTheme(colorScheme = flightColors()) {
                PhoneScreen(
                    playback, notice, devices, selected, browserOn, linked,
                    select = ::select, remove = ::remove, address = { pair("", it, it) },
                    pickFile = { target = selected; pick.launch(arrayOf("video/*")) },
                    share = { target = selected; chooseApp() },
                    switchBrowser = ::setBrowser, disconnect = ::disconnect,
                    stop = { CastService.running?.stop() }, nightglass = { guide = true }
                )
                if (guide) NightglassGuide(setup(), { guide = false }) {
                    guide = false
                    tvs.peers.save(Nightglass.peer(getString(R.string.nightglass)))
                    tvs.changed()
                    settings.edit().putString(CHOSEN, Nightglass.ID).apply()
                }
                pairing?.let { state ->
                    PairingScreen(state, cancel = ::cancelPairing, submit = { pairer?.type(it) })
                }
                shared?.let { uri ->
                    val name = devices.firstOrNull { it.id == selected }?.name
                    if (name != null && pairing == null) {
                        Confirm(getString(R.string.play_shared, name), R.string.play, dismiss = { shared = null }) {
                            shared = null
                            target = selected
                            play(uri)
                        }
                    }
                }
                apps?.let { choices ->
                    AppChooser(choices, Settings.System.canWrite(this), dismiss = { apps = null }) { app, rotate ->
                        apps = null
                        captureUid = app.uid
                        landscape = rotate
                        prepareCapture()
                    }
                }
                browserAsk?.let { ask ->
                    BrowserApproval(ask.name, ask.code) { allowed ->
                        (if (allowed) ask.allow else ask.refuse).run()
                        CastService.running?.unask(ask)
                        redraw.run()
                    }
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        val out = outState
        out.putInt("uid", captureUid)
        out.putBoolean(CastService.LANDSCAPE, landscape)
        out.putString("target", target)
        out.putString("shared", shared?.toString())
        super.onSaveInstanceState(out)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        take(intent)
    }

    @Suppress("DEPRECATION")
    private fun take(intent: Intent) {
        val uri = when (intent.action) {
            Intent.ACTION_SEND -> intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
            Intent.ACTION_VIEW -> intent.data
            else -> null
        }
        shared = uri?.takeIf { it.scheme == "content" }
        if (shared != null && chosen() == null) notice = getString(R.string.pick_tv)
    }

    override fun onStart() {
        super.onStart()
        CastService.screen = redraw
        tvs.watch(refresh)
        if (browserOn && CastService.running == null) CastService.send(this, Intent())
    }

    override fun onStop() {
        CastService.screen = null
        tvs.unwatch(refresh)
        super.onStop()
    }

    override fun onDestroy() {
        cancelPairing()
        super.onDestroy()
    }

    private fun setup() = tvs.address()?.let {
        getString(R.string.nightglass_setup, it, Nightglass.code(settings).chunked(4).joinToString(" "))
    } ?: getString(R.string.nightglass_offline)

    private fun chosen() = tvs.peers.find(settings.getString(CHOSEN, "")) ?: tvs.peers.all().singleOrNull()

    private fun select(tv: TvInfo) {
        if (tv.paired) {
            settings.edit().putString(CHOSEN, tv.id).apply()
            selected = tv.id
            notice = null
        } else pair(tv.id, null, tv.name)
    }

    private fun remove(tv: TvInfo) {
        tvs.peers.find(tv.id)?.let { tvs.peers.forget(it.fingerprint) }
        tvs.changed()
    }

    private fun cancelPairing() {
        attempt++
        pairer?.cancel()
        pairer = null
        pairing = null
    }

    private fun pair(id: String, address: String?, name: String) {
        notice = null
        val current = ++attempt
        fun update(block: () -> Unit) = runOnUiThread { if (current == attempt) block() }
        pairing = Pairing(name, R.string.pair_contacting)
        pairer = Pairer(tvs, CastService.name(this), id, address, object : Pairer.View {
            override fun code(again: Boolean) = update {
                pairing = Pairing(name, if (again) R.string.pair_again else R.string.pair_code, true)
            }

            override fun confirm() = update { pairing = Pairing(name, R.string.pair_confirm) }

            override fun paired(peer: Peers.Peer) = update {
                pairing = null
                pairer = null
                settings.edit().putString(CHOSEN, peer.id()).apply()
                refresh.run()
                notice = getString(R.string.pair_done, peer.name)
            }

            override fun failed(reason: String) = update {
                if (reason != "cancelled") {
                    pairing = null
                    pairer = null
                    notice = getString(errorMessage(reason))
                }
            }
        })
    }

    private fun setBrowser(on: Boolean) {
        settings.edit().putBoolean(CastService.BROWSER, on).apply()
        if (on) askNotifications()
        CastService.send(this, Intent())
        browserOn = on
    }

    private fun disconnect() {
        Bridge.browsers(this).edit().clear().apply()
        linked = false
        notice = getString(R.string.browser_forgotten)
    }

    private fun granted(permission: String) = checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    private fun askNotifications() {
        if (Build.VERSION.SDK_INT >= 33 && !granted(POST_NOTIFICATIONS)) notifications.launch(POST_NOTIFICATIONS)
    }

    private fun play(uri: Uri) {
        val tv = target ?: return
        askNotifications()
        startForegroundService(Intent(CastService.FILE).setClass(this, CastService::class.java).setData(uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).putExtra(CastService.TV, tv))
    }

    private fun chooseApp() {
        if (Build.VERSION.SDK_INT < 34) return
        val query = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        apps = packageManager.queryIntentActivities(query, 0)
            .filterNot { it.activityInfo.packageName == packageName }
            .map { App(it.loadLabel(packageManager).toString(), it.activityInfo.applicationInfo.uid) }
            .sortedBy { it.label.lowercase() }
    }

    private fun prepareCapture() {
        if (landscape && !Settings.System.canWrite(this)) {
            try {
                rotationAccess.launch(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:$packageName")))
                return
            } catch (_: ActivityNotFoundException) {
                landscape = false
            }
        }
        requestAudio()
    }

    private fun requestAudio() {
        if (granted(RECORD_AUDIO)) capture()
        else permissions.launch(arrayOf(RECORD_AUDIO, POST_NOTIFICATIONS))
    }

    private fun capture() {
        if (Build.VERSION.SDK_INT < 34) return
        project.launch(getSystemService(MediaProjectionManager::class.java).createScreenCaptureIntent())
    }
}

private fun errorMessage(reason: String) = when (reason) {
    "ended" -> R.string.end_ended
    "stopped" -> R.string.end_stopped
    "user" -> R.string.end_user
    "busy" -> R.string.end_busy
    "closed" -> R.string.end_closed
    "unreachable" -> R.string.end_unreachable
    "lost" -> R.string.end_lost
    "identity" -> R.string.end_identity
    "unpaired" -> R.string.end_unpaired
    "unsupported" -> R.string.end_unsupported
    "protected" -> R.string.end_protected
    "version" -> R.string.end_version
    "refused" -> R.string.end_refused
    "code" -> R.string.end_code
    "timeout" -> R.string.end_timeout
    "address" -> R.string.end_address
    "unreadable" -> R.string.end_unreadable
    "sharing" -> R.string.end_sharing
    "taken" -> R.string.browser_taken
    else -> R.string.end_error
}

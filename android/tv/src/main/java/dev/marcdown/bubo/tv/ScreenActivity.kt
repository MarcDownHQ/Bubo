package dev.marcdown.bubo.tv

import android.Manifest
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.KeyEvent
import android.view.SurfaceView
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.compose.runtime.*
import androidx.compose.ui.platform.ComposeView
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import dev.marcdown.bubo.core.Peers
import dev.marcdown.bubo.core.Wire
import java.net.Inet4Address
import java.util.concurrent.CompletableFuture

internal data class PairRequest(
    val sender: String, val digits: String, val matches: Boolean = false, val enabled: Boolean = false
)

@UnstableApi
class ScreenActivity : ComponentActivity() {
    private val handler = Handler(Looper.getMainLooper())
    private val permission = registerForActivityResult(RequestPermission()) {}
    private var pairing by mutableStateOf<PairRequest?>(null)
    private var answer: CompletableFuture<Boolean>? = null
    private var casting by mutableStateOf(false)
    private var name by mutableStateOf("")
    private var address by mutableStateOf<String?>(null)
    private var help by mutableIntStateOf(R.string.idle_steps)
    private var auto by mutableStateOf(false)
    private var note by mutableStateOf<String?>(null)
    private var sender = ""
    private var waitingForPermission = false
    private lateinit var stage: FrameLayout
    private lateinit var surface: SurfaceView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        stage = FrameLayout(this)
        stage.setBackgroundColor(android.graphics.Color.BLACK)
        surface = SurfaceView(this)
        surface.visibility = View.GONE
        stage.addView(surface, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
        stage.addView(ComposeView(this).apply {
            setContent {
                ReceiverScreen(
                    name, address, help, auto, pairing, casting, note,
                    ::devices, ::toggleAuto, ::answer
                )
            }
        })
        setContentView(stage)
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED) permission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    override fun onStart() {
        super.onStart()
        ReceiverService.start(this)
        attach()
    }

    private fun attach() {
        val service = ReceiverService.running
        if (service == null) {
            handler.postDelayed(::attach, 50)
            return
        }
        idle(null)
        service.attach(this)
    }

    override fun onResume() {
        super.onResume()
        if (waitingForPermission && Settings.canDrawOverlays(this)) {
            ReceiverService.settings(this).edit().putBoolean("always", true).apply()
        }
        waitingForPermission = false
        auto = ReceiverService.alwaysReady(this)
    }

    override fun onStop() {
        handler.removeCallbacksAndMessages(null)
        ReceiverService.running?.detach(this)
        super.onStop()
    }

    fun stage(): SurfaceView {
        surface.visibility = View.VISIBLE
        return surface
    }

    fun idle(reason: String?) {
        casting = false
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        surface.visibility = View.GONE
        handler.removeCallbacks(showLoading)
        handler.removeCallbacks(hideNote)
        handler.removeCallbacks(allowing)
        note = null
        answer = null
        pairing = null
        help = when (reason) {
            "lost" -> R.string.ended_lost
            "unsupported" -> R.string.ended_unsupported
            "error" -> R.string.ended_error
            else -> R.string.idle_steps
        }
        auto = ReceiverService.alwaysReady(this)
        val service = ReceiverService.running ?: return
        name = service.name()
        val network = getSystemService(ConnectivityManager::class.java)
        val ip = network.getLinkProperties(network.activeNetwork)?.linkAddresses
            ?.map { it.address }?.filterIsInstance<Inet4Address>()?.firstOrNull()?.hostAddress
        val port = service.port()
        address = if (ip != null && port != Wire.PORT && port > 0) "$ip:$port" else ip
    }

    fun pairing(name: String, digits: String, result: CompletableFuture<Boolean>) {
        answer = result
        handler.removeCallbacks(allowing)
        pairing = PairRequest(name, digits)
    }

    private val allowing = Runnable { pairing = pairing?.copy(enabled = true) }

    fun pairingConfirmed() {
        pairing = pairing?.copy(matches = true)
        handler.postDelayed(allowing, 1000)
    }

    private fun answer(allowed: Boolean) {
        if (allowed && pairing?.enabled != true) return
        answer?.complete(allowed)
        answer = null
        if (!allowed) idle(null)
    }

    fun playing(name: String) {
        casting = true
        sender = name
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        pairing = null
        showNote(getString(R.string.loading, name))
    }

    fun waiting(waiting: Boolean, paused: Boolean) {
        if (!casting) return
        when {
            paused -> showNote(getString(R.string.paused))
            waiting -> handler.postDelayed(showLoading, 400)
            else -> {
                showNote(getString(R.string.from, sender))
                handler.postDelayed(hideNote, 3000)
            }
        }
    }

    private val showLoading = Runnable { showNote(getString(R.string.loading, sender)) }
    private val hideNote = Runnable { note = null }

    private fun showNote(text: String) {
        handler.removeCallbacks(hideNote)
        handler.removeCallbacks(showLoading)
        note = text
    }

    fun lost(name: String) = showNote(getString(R.string.lost, name))

    fun size(size: VideoSize) {
        if (size.width == 0 || size.height == 0) return
        val ratio = size.width * size.pixelWidthHeightRatio / size.height
        val width = stage.width.takeIf { it > 0 } ?: window.decorView.width
        val height = stage.height.takeIf { it > 0 } ?: window.decorView.height
        surface.layoutParams = FrameLayout.LayoutParams(
            minOf(width, Math.round(height * ratio)),
            minOf(height, Math.round(width / ratio)), Gravity.CENTER
        )
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val service = ReceiverService.running
        if (casting && service != null) {
            val action = when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
                KeyEvent.KEYCODE_SPACE -> "toggle"
                KeyEvent.KEYCODE_MEDIA_PLAY -> "play"
                KeyEvent.KEYCODE_MEDIA_PAUSE -> "pause"
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MEDIA_REWIND -> "back"
                KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> "forward"
                KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_MEDIA_STOP -> "stop"
                else -> return super.dispatchKeyEvent(event)
            }
            if (event.action == KeyEvent.ACTION_DOWN) {
                when (action) {
                    "back" -> service.control("seek", -10)
                    "forward" -> service.control("seek", 10)
                    "stop" -> if (event.repeatCount == 0) service.stopCast()
                    else -> if (event.repeatCount == 0) service.control(action, 0)
                }
            }
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    private fun devices() {
        val peers = Peers(this)
        val all = peers.all()
        val dialog = AlertDialog.Builder(this).setTitle(R.string.devices)
        if (all.isEmpty()) dialog.setMessage(R.string.no_devices).setPositiveButton(android.R.string.ok, null)
        else dialog.setItems(all.map { it.name }.toTypedArray()) { _, index ->
            val peer = all[index]
            AlertDialog.Builder(this).setTitle(getString(R.string.remove, peer.name)).setMessage(R.string.remove_text)
                .setPositiveButton(R.string.remove_yes) { _, _ ->
                    ReceiverService.running?.forget(peer.fingerprint) ?: peers.forget(peer.fingerprint)
                }
                .setNegativeButton(R.string.cancel, null).show()
        }
        dialog.show()
    }

    private fun toggleAuto() {
        if (auto || Settings.canDrawOverlays(this)) {
            auto = !auto
            ReceiverService.settings(this).edit().putBoolean("always", auto).apply()
        } else {
            try {
                waitingForPermission = true
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                Toast.makeText(this, R.string.open_auto_help, Toast.LENGTH_LONG).show()
            } catch (_: ActivityNotFoundException) {
                waitingForPermission = false
                Toast.makeText(this, R.string.open_auto_missing, Toast.LENGTH_LONG).show()
            }
        }
    }
}

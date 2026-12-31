package dev.marcdown.bubo.phone

import android.os.Build
import android.text.format.DateUtils
import android.util.Size
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import dev.marcdown.bubo.design.*
import kotlin.math.roundToInt

@Composable
internal fun flightColors() = if (isSystemInDarkTheme()) darkColorScheme(
    primary = Lavender, onPrimary = Indigo, secondaryContainer = Color(0xFF372D5E),
    surface = Color(0xFF17132B), onSurface = Color(0xFFF8F6FF), onSurfaceVariant = Color(0xFFC9C0E3)
) else lightColorScheme(
    primary = Violet, onPrimary = Color.White, secondaryContainer = Color(0xFFEAE5FB),
    surface = Color(0xFFF8F6FF), onSurface = Indigo, onSurfaceVariant = Color(0xFF635D7E)
)

@Composable
internal fun PhoneScreen(
    playback: PlaybackInfo?, notice: String?, devices: List<TvInfo>, selected: String,
    browserOn: Boolean, linked: Boolean, select: (TvInfo) -> Unit, remove: (TvInfo) -> Unit,
    address: (String) -> Unit, pickFile: () -> Unit, share: () -> Unit, switchBrowser: (Boolean) -> Unit,
    disconnect: () -> Unit, stop: () -> Unit, nightglass: () -> Unit = {}
) {
    var manage by remember { mutableStateOf(false) }
    var manual by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf<TvInfo?>(null) }
    val tv = devices.firstOrNull { it.id == selected }
    Surface(Modifier.fillMaxSize()) {
        Box(Modifier.safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = 530.dp).fillMaxWidth().verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Badge(Modifier.size(42.dp))
                    Text(stringResource(R.string.app), Modifier.padding(start = 11.dp).weight(1f),
                        fontSize = 26.sp, fontWeight = FontWeight.Bold)
                    IconButton(onClick = { manage = true }) {
                        Icon(Icons.Default.Settings, stringResource(R.string.manage))
                    }
                }
                notice?.let {
                    Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                        .fillMaxWidth().background(MaterialTheme.colorScheme.secondaryContainer, RoundedCornerShape(14.dp))
                        .padding(14.dp))
                }
                if (playback != null) {
                    key(playback.session) { Remote(playback, tv?.setup, stop) }
                } else {
                    NightSky(Modifier.fillMaxWidth().aspectRatio(2f).clip(RoundedCornerShape(20.dp)))
                    if (tv == null) {
                        TvChoices(devices, select, { removing = it }, { manual = true }, nightglass)
                    } else {
                        Row(
                            Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = stringResource(R.string.tvs)) {
                                manage = true
                            }.padding(vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Status(if (tv.online) R.string.tv_ready else R.string.tv_away, tv.online)
                                Title(tv.name)
                            }
                            Icon(Icons.Default.ArrowDropDown, stringResource(R.string.tvs),
                                Modifier.background(MaterialTheme.colorScheme.secondaryContainer, CircleShape).padding(5.dp))
                        }
                        tv.setup?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        Button(onClick = pickFile, Modifier.fillMaxWidth().heightIn(min = 60.dp), shape = RoundedCornerShape(16.dp)) {
                            Icon(Icons.Default.PlayArrow, null)
                            Text(stringResource(R.string.file), Modifier.padding(start = 10.dp), fontSize = 17.sp)
                        }
                        if (Build.VERSION.SDK_INT >= 34) {
                            Row(Modifier.clickable(role = Role.Button, onClick = share).heightIn(min = 52.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Glyph("M3 3h7v7H3zM14 3h7v7h-7zM3 14h7v7H3zM14 14h7v7h-7z")
                                Text(stringResource(R.string.share), Modifier.padding(start = 14.dp).weight(1f), fontSize = 18.sp)
                                Glyph("M9 6l6 6-6 6")
                            }
                            Hint(R.string.share_help)
                        }
                    }
                    HorizontalDivider()
                    BrowserSwitch(browserOn, switchBrowser)
                }
            }
        }
    }
    if (manage) SettingsDialog(
        devices, browserOn, linked, { manage = false },
        { manage = false; select(it) }, { removing = it }, { manage = false; manual = true },
        switchBrowser, disconnect, { manage = false; nightglass() }
    )
    if (manual) AddressDialog({ manual = false }) { manual = false; address(it) }
    removing?.let { toRemove ->
        Confirm(stringResource(R.string.tv_remove, toRemove.name), R.string.remove,
            detail = stringResource(R.string.tv_remove_help), dismiss = { removing = null }) {
            remove(toRemove)
            removing = null
        }
    }
}

@Composable
internal fun Title(name: String) {
    Text(name, fontSize = 34.sp, lineHeight = 38.sp, fontWeight = FontWeight.Bold, letterSpacing = (-1).sp)
}

@Composable
internal fun Hint(text: Int) {
    Text(stringResource(text), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
}

@Composable
private fun Status(label: Int, ready: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.size(10.dp).background(if (ready) Mint else Amber, CircleShape))
        Text(stringResource(label))
    }
}

@Composable
internal fun Glyph(data: String, modifier: Modifier = Modifier) {
    val path = remember(data) { PathParser().parsePathString(data).toPath() }
    val tint = MaterialTheme.colorScheme.primary
    Canvas(modifier.size(24.dp)) {
        scale(size.width / 24f, Offset.Zero) { drawPath(path, tint, style = Stroke(1.75f)) }
    }
}

@Composable
private fun Remote(info: PlaybackInfo, setup: String?, stop: () -> Unit) {
    val paused = info.state == "paused"
    Column {
        Status(when (info.state) {
            "connecting" -> R.string.now_connecting_label
            "buffering" -> R.string.now_waiting_label
            "paused" -> R.string.now_paused_label
            else -> R.string.now_label
        }, info.state == "playing")
        Title(info.tv)
        if (setup != null && info.state == "buffering") {
            Hint(R.string.nightglass_waiting)
            Text(setup, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    val resolver = LocalContext.current.contentResolver
    val cover by produceState<ImageBitmap?>(null, info.session) {
        val uri = info.preview ?: return@produceState
        value = withContext(Dispatchers.IO) {
            try {
                resolver.loadThumbnail(uri, Size(800, 450), null).asImageBitmap()
            } catch (_: java.io.IOException) { null } catch (_: SecurityException) { null }
            catch (_: IllegalArgumentException) { null } catch (_: UnsupportedOperationException) { null }
        }
    }
    val frame = Modifier.fillMaxWidth().aspectRatio(16f / 9).clip(RoundedCornerShape(16.dp))
    cover?.let { Image(it, null, frame, contentScale = ContentScale.Crop) } ?: NightSky(frame)
    if (info.controllable) {
        if (info.duration > 0) {
            Level(info.position.toFloat() / info.duration, R.string.position, info.duration) {
                info.seek((it * info.duration).toLong())
            }
        }
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceEvenly, Alignment.CenterVertically) {
            Skip(R.string.back, false) { info.control("seek", -10) }
            FilledIconButton(onClick = { info.control("toggle", 0) }, Modifier.size(78.dp)) {
                if (paused) Icon(Icons.Default.PlayArrow, stringResource(R.string.play), Modifier.size(40.dp))
                else {
                    val label = stringResource(R.string.pause)
                    Row(Modifier.semantics { contentDescription = label }, Arrangement.spacedBy(6.dp)) {
                        repeat(2) { Box(Modifier.size(8.dp, 26.dp).background(LocalContentColor.current)) }
                    }
                }
            }
            Skip(R.string.forward, true) { info.control("seek", 10) }
        }
    }
    Level(info.volume, R.string.volume) { info.setVolume(it) }
    FilledTonalButton(onClick = stop, Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
        Box(Modifier.size(14.dp).background(LocalContentColor.current, RoundedCornerShape(2.dp)))
        Text(stringResource(R.string.stop), Modifier.padding(start = 12.dp), fontSize = 17.sp)
    }
}

@Composable
private fun Skip(label: Int, forward: Boolean, click: () -> Unit) {
    val description = stringResource(label)
    IconButton(onClick = click, Modifier.size(60.dp).semantics { contentDescription = description }) {
        Glyph(if (forward) "M20 2v6h-6M20 8a9 9 0 1 0 1 8" else "M4 2v6h6M4 8a9 9 0 1 1-1 8", Modifier.size(34.dp))
        Text("10", Modifier.padding(top = 5.dp).clearAndSetSemantics {}, fontSize = 12.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun Level(value: Float, label: Int, duration: Long = 0, send: (Float) -> Unit) {
    var drag by remember { mutableStateOf<Float?>(null) }
    val fraction = drag ?: value.coerceIn(0f, 1f)
    val title = stringResource(label)
    val start = if (duration > 0) DateUtils.formatElapsedTime((fraction * duration / 1_000_000).toLong()) else title
    val end = if (duration > 0) DateUtils.formatElapsedTime(duration / 1_000_000) else "${(fraction * 100).roundToInt()}%"
    val description = if (duration > 0) stringResource(R.string.playback_voice, start, end)
        else stringResource(R.string.volume_voice, (fraction * 100).roundToInt())
    Column {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
            Text(start, style = MaterialTheme.typography.bodyMedium)
            Text(end, style = MaterialTheme.typography.bodyMedium)
        }
        Slider(
            fraction, { drag = it },
            Modifier.semantics { contentDescription = title; stateDescription = description },
            onValueChangeFinished = { drag?.let(send); drag = null }
        )
    }
}

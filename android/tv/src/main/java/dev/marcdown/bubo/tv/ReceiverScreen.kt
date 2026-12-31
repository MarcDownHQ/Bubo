package dev.marcdown.bubo.tv

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.*
import dev.marcdown.bubo.design.*

@Composable
internal fun ReceiverScreen(
    name: String, address: String?, help: Int, auto: Boolean, pairing: PairRequest?,
    casting: Boolean, note: String?, devices: () -> Unit, toggleAuto: () -> Unit, answer: (Boolean) -> Unit
) {
    MaterialTheme(colorScheme = darkColorScheme(primary = Amber, onPrimary = Radio)) {
        when {
            pairing != null -> Pairing(pairing, answer)
            !casting -> Idle(name, address, help, auto, devices, toggleAuto)
            note != null -> Box(Modifier.fillMaxSize().padding(48.dp), contentAlignment = Alignment.BottomStart) {
                Text(note, Modifier.background(Radio.copy(.9f), RoundedCornerShape(14.dp))
                    .padding(22.dp, 12.dp), color = Color.White, fontSize = 20.sp)
            }
        }
    }
}

@Composable
private fun Brand() {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Badge(Modifier.size(46.dp))
        Text(stringResource(R.string.brand), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 30.sp)
    }
}

@Composable
private fun Idle(
    name: String, address: String?, help: Int, auto: Boolean, devices: () -> Unit, toggleAuto: () -> Unit
) {
    val focus = remember { FocusRequester() }
    Box(Modifier.fillMaxSize()) {
        NightSky(Modifier.matchParentSize())
        val shade = Brush.horizontalGradient(
            0f to Color(0xF0140A38), .43f to Color(0xD51C0C47), .78f to Color.Transparent
        )
        Column(
            Modifier.fillMaxSize().background(shade).padding(horizontal = 62.dp, vertical = 45.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Brand()
            Column(Modifier.fillMaxWidth(.65f), Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                    Box(Modifier.size(11.dp).background(if (address == null) Amber else Mint, CircleShape))
                    Text(stringResource(if (address == null) R.string.offline else R.string.idle_title), color = Color.White, fontSize = 18.sp)
                }
                Text(name, color = Color.White, fontSize = 52.sp, lineHeight = 56.sp,
                    fontWeight = FontWeight.Bold, letterSpacing = (-1.6).sp, maxLines = 2,
                    overflow = TextOverflow.Ellipsis)
                Text(stringResource(help), color = Color.White, fontSize = 21.sp, lineHeight = 26.sp)
                address?.let { Text(it, color = Lavender, fontSize = 18.sp) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(22.dp)) {
                Action(R.string.devices, devices, Modifier.focusRequester(focus))
                Action(if (auto) R.string.open_auto_on else R.string.open_auto_off, toggleAuto)
            }
        }
    }
    LaunchedEffect(Unit) { focus.requestFocus() }
}

@Composable
private fun Pairing(request: PairRequest, answer: (Boolean) -> Unit) {
    val refuse = remember { FocusRequester() }
    Box(Modifier.fillMaxSize().background(Radio)) {
        PairingSignal(Modifier.align(Alignment.CenterEnd).fillMaxHeight().aspectRatio(1f))
        val shade = Brush.horizontalGradient(0f to Radio, .45f to Radio, .66f to Color.Transparent)
        Column(
            Modifier.fillMaxSize().background(shade).padding(horizontal = 62.dp, vertical = 45.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Brand()
            Column(Modifier.fillMaxWidth(.62f), Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.pair_title, request.sender),
                    fontWeight = FontWeight.Bold, color = Color.White, fontSize = 24.sp, lineHeight = 30.sp,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(request.digits.chunked(3).joinToString(" "), fontSize = 78.sp,
                    fontWeight = FontWeight.Bold, letterSpacing = 3.sp, color = Amber)
                Text(stringResource(if (request.matches) R.string.pair_match else R.string.pair_type),
                    color = Color.White, fontSize = 21.sp, lineHeight = 26.sp)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                Action(R.string.refuse, { answer(false) }, Modifier.focusRequester(refuse), pairing = true)
                Action(R.string.allow, { answer(true) }, enabled = request.enabled, pairing = true)
            }
        }
    }
    LaunchedEffect(Unit) { refuse.requestFocus() }
}

@Composable
private fun Action(label: Int, click: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, pairing: Boolean = false) {
    val shape = if (pairing) RoundedCornerShape(8.dp) else CircleShape
    Button(
        onClick = click,
        modifier = modifier,
        contentPadding = PaddingValues(0.dp),
        enabled = enabled,
        shape = ButtonDefaults.shape(shape = shape, focusedShape = shape, pressedShape = shape),
        colors = ButtonDefaults.colors(
            containerColor = if (pairing) Color(0xFF2A323D) else Indigo,
            contentColor = Color.White, focusedContainerColor = if (pairing) Amber else Color.White,
            focusedContentColor = if (pairing) Radio else Indigo
        )
    ) {
        Box(
            Modifier.sizeIn(minWidth = 142.dp, minHeight = 52.dp).padding(ButtonDefaults.ContentPadding),
            contentAlignment = Alignment.Center
        ) {
            Text(stringResource(label), fontWeight = FontWeight.Bold, fontSize = 17.sp)
        }
    }
}

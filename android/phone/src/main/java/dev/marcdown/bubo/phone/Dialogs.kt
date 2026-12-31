package dev.marcdown.bubo.phone

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.marcdown.bubo.design.*

@Composable
internal fun Confirm(
    title: String, confirm: Int, detail: String? = null,
    dismiss: () -> Unit, accept: () -> Unit
) {
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(title) },
        text = detail?.let { { Text(it) } },
        dismissButton = { TextButton(dismiss) { Text(stringResource(R.string.cancel)) } },
        confirmButton = { Button(accept) { Text(stringResource(confirm)) } }
    )
}

@Composable
internal fun AppChooser(choices: List<App>, canRotate: Boolean, dismiss: () -> Unit, select: (App, Boolean) -> Unit) {
    var chosen by remember { mutableStateOf<App?>(null) }
    var landscape by remember { mutableStateOf(true) }
    val app = chosen
    if (app != null) {
        AlertDialog(
            onDismissRequest = dismiss,
            title = { Text(app.label) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(stringResource(R.string.share_next, app.label))
                    Row(
                        Modifier.fillMaxWidth().toggleable(landscape, role = Role.Checkbox) { landscape = it }
                            .heightIn(min = 52.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(checked = landscape, onCheckedChange = null)
                        Text(stringResource(R.string.share_landscape), Modifier.padding(start = 12.dp))
                    }
                    if (landscape && !canRotate) Hint(R.string.share_rotation_access)
                }
            },
            dismissButton = { TextButton(dismiss) { Text(stringResource(R.string.cancel)) } },
            confirmButton = { Button({ select(app, landscape) }) { Text(stringResource(R.string.next)) } }
        )
    } else {
        AlertDialog(
            onDismissRequest = dismiss,
            title = { Text(stringResource(R.string.share_title)) },
            text = {
                LazyColumn {
                    items(choices) {
                        Text(it.label, Modifier.fillMaxWidth().clickable { chosen = it }.padding(vertical = 16.dp))
                    }
                }
            },
            confirmButton = { TextButton(dismiss) { Text(stringResource(R.string.cancel)) } }
        )
    }
}

@Composable
internal fun SettingsDialog(
    devices: List<TvInfo>, browserOn: Boolean, linked: Boolean, dismiss: () -> Unit,
    select: (TvInfo) -> Unit, remove: (TvInfo) -> Unit, address: () -> Unit,
    switch: (Boolean) -> Unit, disconnect: () -> Unit, nightglass: () -> Unit
) {
    Dialog(onDismissRequest = dismiss) {
        Surface(shape = RoundedCornerShape(24.dp)) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(20.dp), Arrangement.spacedBy(14.dp)) {
                TvChoices(devices, select, remove, address, nightglass)
                HorizontalDivider()
                BrowserSwitch(browserOn, switch)
                if (linked) TextButton(disconnect) { Text(stringResource(R.string.browser_forget)) }
                TextButton(dismiss, Modifier.align(Alignment.End)) { Text(stringResource(R.string.close)) }
            }
        }
    }
}

@Composable
internal fun BrowserSwitch(on: Boolean, switch: (Boolean) -> Unit) {
    Column {
        Row(
            Modifier.fillMaxWidth().toggleable(on, role = Role.Switch, onValueChange = switch),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Glyph("M2 12a10 10 0 1 1 20 0a10 10 0 1 1 -20 0M2 12h20M12 2q-8 10 0 20q8-10 0-20")
            Text(stringResource(R.string.browser), Modifier.padding(horizontal = 12.dp).weight(1f), fontSize = 17.sp)
            Switch(on, null)
        }
        Hint(R.string.browser_help)
    }
}

@Composable
internal fun TvChoices(
    devices: List<TvInfo>, select: (TvInfo) -> Unit, remove: (TvInfo) -> Unit, address: () -> Unit, nightglass: () -> Unit
) {
    Text(stringResource(R.string.tvs), style = MaterialTheme.typography.titleLarge)
    if (devices.isEmpty()) Hint(R.string.tvs_none)
    for (device in devices) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.weight(1f).clickable { select(device) }.heightIn(min = 60.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Glyph("M2 4H22V18H2ZM8 21h8")
                Column {
                    Text(device.name, fontSize = 18.sp, fontWeight = FontWeight.Medium)
                    Hint(when {
                        !device.paired -> R.string.tv_new
                        device.online -> R.string.tv_ready
                        else -> R.string.tv_away
                    })
                }
            }
            if (device.paired) IconButton(onClick = { remove(device) }) {
                Icon(Icons.Default.Delete, stringResource(R.string.tv_remove, device.name))
            }
        }
    }
    TextButton(address) {
        Icon(Icons.Default.Add, null)
        Text(stringResource(R.string.tv_address))
    }
    if (devices.none { it.setup != null }) TextButton(nightglass) {
        Icon(Icons.Default.Add, null)
        Text(stringResource(R.string.nightglass_add))
    }
}

@Composable
internal fun NightglassGuide(setup: String, dismiss: () -> Unit, done: () -> Unit) {
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(stringResource(R.string.nightglass_add)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) {
                Hint(R.string.nightglass_help)
                Text(stringResource(R.string.nightglass_install))
                Text(stringResource(R.string.nightglass_source))
                Text(setup, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                Text(stringResource(R.string.nightglass_open))
            }
        },
        confirmButton = { Button(done) { Text(stringResource(R.string.done)) } },
        dismissButton = { TextButton(dismiss) { Text(stringResource(R.string.cancel)) } }
    )
}

@Composable
internal fun AddressDialog(dismiss: () -> Unit, add: (String) -> Unit) {
    var input by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(stringResource(R.string.tv_address)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Hint(R.string.tv_address_help)
                OutlinedTextField(input, { input = it }, singleLine = true,
                    label = { Text(stringResource(R.string.tv_address)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
                    keyboardActions = KeyboardActions(onNext = { if (input.isNotBlank()) add(input) }))
            }
        },
        confirmButton = { Button({ add(input) }, enabled = input.isNotBlank()) { Text(stringResource(R.string.next)) } },
        dismissButton = { TextButton(dismiss) { Text(stringResource(R.string.cancel)) } }
    )
}

@Composable
private fun RadioTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = darkColorScheme(primary = Amber, onPrimary = Radio, surface = Radio), content = content)
}

@Composable
internal fun PairingScreen(state: Pairing, cancel: () -> Unit, submit: (String) -> Unit) {
    Dialog(cancel, DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false)) {
        RadioTheme {
            Surface(Modifier.fillMaxSize()) {
                Column(
                    Modifier.safeDrawingPadding().imePadding().verticalScroll(rememberScrollState()).padding(26.dp),
                    Arrangement.spacedBy(18.dp)
                ) {
                    TextButton(cancel) {
                        Icon(Icons.Default.Close, null)
                        Text(stringResource(R.string.cancel))
                    }
                    Badge(Modifier.size(58.dp))
                    Hint(R.string.pair_title)
                    Title(state.name)
                    Text(stringResource(state.message))
                    if (state.entering) {
                        var input by remember { mutableStateOf("") }
                        val focus = remember { FocusRequester() }
                        LaunchedEffect(Unit) { focus.requestFocus() }
                        fun send() {
                            if (input.length == 6) {
                                submit(input)
                                input = ""
                            }
                        }
                        OutlinedTextField(
                            input, { input = it.filter { digit -> digit in '0'..'9' }.take(6) },
                            Modifier.fillMaxWidth().focusRequester(focus),
                            textStyle = MaterialTheme.typography.headlineLarge.copy(
                                fontWeight = FontWeight.Bold, color = Amber, textAlign = TextAlign.Center, letterSpacing = 6.sp
                            ),
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next),
                            keyboardActions = KeyboardActions(onNext = { send() })
                        )
                        Button(::send, Modifier.fillMaxWidth().heightIn(min = 56.dp),
                            enabled = input.length == 6, shape = RoundedCornerShape(8.dp)) {
                            Text(stringResource(R.string.next), fontSize = 18.sp)
                        }
                    } else LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            }
        }
    }
}

@Composable
internal fun BrowserApproval(name: String, code: String, answer: (Boolean) -> Unit) {
    RadioTheme {
        AlertDialog(
            onDismissRequest = {},
            title = { Text(stringResource(R.string.browser_ask, name)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(code.chunked(3).joinToString(" "), color = Amber, fontWeight = FontWeight.Bold, fontSize = 36.sp)
                    Text(stringResource(R.string.browser_ask_help), color = Color.White)
                }
            },
            confirmButton = { Button({ answer(true) }) { Text(stringResource(R.string.allow)) } },
            dismissButton = { TextButton({ answer(false) }) { Text(stringResource(R.string.refuse)) } }
        )
    }
}

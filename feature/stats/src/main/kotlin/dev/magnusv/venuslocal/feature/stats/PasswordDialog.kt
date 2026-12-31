package dev.magnusv.venuslocal.feature.stats

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import dev.magnusv.venuslocal.core.designsystem.component.BusyIndicator
import dev.magnusv.venuslocal.core.hubapi.HubSettings
import kotlinx.coroutines.launch

/** Asks for the password of the server at [address], ready to type; [onConnected] once the server takes it. */
@Composable
internal fun PasswordDialog(address: String, onDismiss: () -> Unit, onConnected: suspend (HubSettings) -> Unit) {
    val scope = rememberCoroutineScope()
    val focus = remember { FocusRequester() }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var refused by remember { mutableStateOf<Refusal?>(null) }
    LaunchedEffect(Unit) { focus.requestFocus() }

    fun connect() {
        if (busy || password.isEmpty()) return
        busy = true
        scope.launch {
            val settings = HubSettings(address, password)
            refused = tryServer(settings)
            busy = false
            if (refused == null) onConnected(settings)
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(address.substringAfter("://")) },
        text = {
            OutlinedTextField(
                value = password,
                onValueChange = { password = it.trim(); refused = null },
                label = { Text(stringResource(R.string.hub_token)) },
                supportingText = { Text(refused?.text().orEmpty()) },
                isError = refused != null,
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { connect() }),
                modifier = Modifier.fillMaxWidth().focusRequester(focus).testTag("hub.token"),
            )
        },
        confirmButton = {
            if (busy) BusyIndicator()
            else TextButton(::connect, enabled = password.isNotEmpty(), modifier = Modifier.testTag("hub.save")) { Text(stringResource(R.string.hub_connect)) }
        },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(android.R.string.cancel)) } },
    )
}

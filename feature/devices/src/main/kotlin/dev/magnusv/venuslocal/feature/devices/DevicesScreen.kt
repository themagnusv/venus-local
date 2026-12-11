package dev.magnusv.venuslocal.feature.devices

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.magnusv.venuslocal.core.designsystem.component.ChargeRing
import dev.magnusv.venuslocal.core.designsystem.component.MessagePanel
import dev.magnusv.venuslocal.core.designsystem.component.flow
import androidx.compose.foundation.Canvas
import androidx.compose.ui.text.style.TextOverflow
import dev.magnusv.venuslocal.core.designsystem.component.PrimaryButton
import dev.magnusv.venuslocal.core.designsystem.component.QuantityText
import dev.magnusv.venuslocal.core.designsystem.component.VenusTopBar
import dev.magnusv.venuslocal.core.designsystem.format.quantity
import dev.magnusv.venuslocal.core.designsystem.theme.EnergyColors
import dev.magnusv.venuslocal.core.device.DeviceDirectory
import dev.magnusv.venuslocal.core.model.DeviceIdentity
import dev.magnusv.venuslocal.core.model.deliveredPower
import kotlinx.coroutines.launch
import dev.magnusv.venuslocal.core.ui.label

@Composable
internal fun DevicesScreen(directory: DeviceDirectory, onOpenDevice: (String) -> Unit, onAddDevice: () -> Unit) {
    val saved by directory.saved.collectAsStateWithLifecycle()
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            VenusTopBar(stringResource(R.string.devices_title)) {
                IconButton(onAddDevice) { Icon(Icons.Rounded.Add, stringResource(R.string.devices_add)) }
            }
        },
    ) { padding ->
        if (saved.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                MessagePanel(
                    stringResource(R.string.devices_empty),
                    action = { PrimaryButton(stringResource(R.string.devices_add), onAddDevice) },
                )
            }
            return@Scaffold
        }
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(saved, key = { it.id }) { identity -> DeviceCard(directory, identity) { onOpenDevice(identity.id) } }
        }
    }
}

@Composable
private fun DeviceCard(directory: DeviceDirectory, identity: DeviceIdentity, onClick: () -> Unit) {
    val device = directory.device(identity.id)
    val status = device?.status?.collectAsStateWithLifecycle()?.value
    val online = device?.online?.collectAsStateWithLifecycle()?.value == true
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth().testTag("device.${identity.id}").clickable(onClick = onClick),
    ) {
        Row(Modifier.padding(start = 20.dp, top = 16.dp, bottom = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            ChargeRing(status?.stateOfCharge ?: 0, status?.activity?.flow() ?: 0)
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(identity.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val dot = if (online) EnergyColors.Charging else MaterialTheme.colorScheme.outline
                    Canvas(Modifier.size(8.dp)) { drawCircle(dot) }
                    Spacer(Modifier.width(8.dp))
                    Text(
                        listOfNotNull(
                            stringResource(if (online) R.string.devices_online else R.string.devices_offline),
                            status?.activity?.label(),
                        ).joinToString(" · "),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
            status?.deliveredPower()?.let { QuantityText(it.abs.quantity(), MaterialTheme.typography.titleLarge) }
            DeviceMenu(directory, identity)
        }
    }
}

/** Rename / remove, like the vendor app's per-device menu. Removing only makes the app forget it. */
@Composable
private fun DeviceMenu(directory: DeviceDirectory, identity: DeviceIdentity) {
    val scope = rememberCoroutineScope()
    var open by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf(false) }

    Box {
        IconButton({ open = true }, Modifier.testTag("device.menu")) { Icon(Icons.Rounded.MoreVert, stringResource(R.string.devices_menu)) }
        DropdownMenu(open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.devices_rename)) },
                leadingIcon = { Icon(Icons.Rounded.Edit, null) },
                onClick = { open = false; renaming = true },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.devices_remove), color = MaterialTheme.colorScheme.error) },
                leadingIcon = { Icon(Icons.Rounded.Delete, null, tint = MaterialTheme.colorScheme.error) },
                onClick = { open = false; removing = true },
            )
        }
    }

    if (renaming) {
        var name by remember { mutableStateOf(identity.name) }
        AlertDialog(
            onDismissRequest = { renaming = false },
            title = { Text(stringResource(R.string.devices_rename_title)) },
            text = { OutlinedTextField(name, { name = it.take(MAX_NAME) }, singleLine = true, label = { Text(stringResource(R.string.devices_name)) }) },
            confirmButton = {
                TextButton({ renaming = false; scope.launch { directory.rename(identity.id, name.trim()) } }, enabled = name.isNotBlank()) {
                    Text(stringResource(R.string.save))
                }
            },
            dismissButton = { TextButton({ renaming = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    if (removing) {
        AlertDialog(
            onDismissRequest = { removing = false },
            title = { Text(stringResource(R.string.devices_remove_title, identity.name)) },
            text = { Text(stringResource(R.string.devices_remove_body)) },
            confirmButton = {
                TextButton({ removing = false; scope.launch { directory.forget(identity.id) } }) {
                    Text(stringResource(R.string.devices_remove), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton({ removing = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

private const val MAX_NAME = 40

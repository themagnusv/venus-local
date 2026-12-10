package dev.magnusv.venuslocal.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.magnusv.venuslocal.core.designsystem.component.SectionCard
import dev.magnusv.venuslocal.core.designsystem.component.VenusTopBar
import dev.magnusv.venuslocal.core.device.DeviceDirectory
import dev.magnusv.venuslocal.core.device.change.pendingValue
import dev.magnusv.venuslocal.core.device.setting.SettingId
import dev.magnusv.venuslocal.core.ui.ConfigLinkBanner
import dev.magnusv.venuslocal.core.ui.ConnectionIcons
import dev.magnusv.venuslocal.core.ui.HoldConfigLink
import dev.magnusv.venuslocal.core.ui.WithDevice

/** Maximum charging power and output limit on one screen, as in the vendor app. */
@Composable
internal fun GridLimitScreen(directory: DeviceDirectory, deviceId: String, onBack: () -> Unit) = WithDevice(directory, deviceId) { device, changes ->
    HoldConfigLink(device)
    val capabilities by device.capabilities.collectAsStateWithLifecycle()
    val inFlight by changes.inFlight.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf<SettingId?>(null) }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = { VenusTopBar(stringResource(R.string.setting_grid_limit), onBack = onBack) { ConnectionIcons(device) } },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            ConfigLinkBanner(device, actionableOnly = true)
            SectionCard {
                GRID_LIMIT_SETTINGS.forEach { id ->
                    val setting = capabilities.setting(id) ?: return@forEach
                    val presentation = SettingPresentation.of(id) ?: return@forEach
                    SettingItem(setting, presentation, inFlight.pendingValue(id), onEdit = { editing = id }, onApply = changes::set)
                }
            }
            // The plug-in rules note belongs to the output limit; some firmware doesn't offer one.
            if (OUTPUT_LIMIT_SETTINGS.any { capabilities.setting(it) != null }) {
                Text(
                    stringResource(R.string.grid_limit_note),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 8.dp),
                )
            }
        }
    }

    editing?.let { id ->
        capabilities.setting(id)?.let { setting ->
            SettingEditor(setting, onDismiss = { editing = null }, onApply = { s, v -> changes.set(s, v); editing = null })
        }
    }
}

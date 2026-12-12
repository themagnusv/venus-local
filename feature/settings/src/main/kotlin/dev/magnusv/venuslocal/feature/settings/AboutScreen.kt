package dev.magnusv.venuslocal.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.magnusv.venuslocal.core.designsystem.component.SectionCard
import dev.magnusv.venuslocal.core.designsystem.component.SettingRow
import dev.magnusv.venuslocal.core.designsystem.component.ValueRow
import dev.magnusv.venuslocal.core.designsystem.component.VenusTopBar
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.StateFlow

/** Replaces the vendor app's "Help & feedback": what this app is, its version, and whose work it builds on. */
@Composable
internal fun AboutScreen(onBack: () -> Unit, untested: StateFlow<Boolean>, onUntestedChange: (Boolean) -> Unit) {
    val showUntested by untested.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val uri = LocalUriHandler.current
    val version = remember {
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "?"
    }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = { VenusTopBar(stringResource(R.string.about_title), onBack = onBack) },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            Text(stringResource(R.string.about_intro), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(horizontal = 8.dp))
            SectionCard {
                ValueRow(stringResource(R.string.about_version), version)
                SettingRow(stringResource(R.string.about_licence), description = "AGPL-3.0", onClick = { uri.openUri("$SOURCE/blob/main/LICENSE") }) {}
                SettingRow(stringResource(R.string.about_source), description = SOURCE.removePrefix("https://"), onClick = { uri.openUri(SOURCE) }) {}
                SettingRow(stringResource(R.string.about_privacy), onClick = { uri.openUri("$SOURCE/blob/main/PRIVACY.md") }) {}
            }
            SectionCard(title = stringResource(R.string.about_testing)) {
                SettingRow(
                    title = stringResource(R.string.about_untested),
                    description = stringResource(R.string.about_untested_desc),
                    testTag = "about.untested",
                ) {
                    Switch(checked = showUntested, onCheckedChange = onUntestedChange)
                }
            }
            SectionCard(title = stringResource(R.string.about_credits)) {
                CREDITS.forEach { (name, licence) -> SettingRow(title = name, description = licence) {} }
            }
            Text(
                stringResource(R.string.about_trademark),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 8.dp),
            )
        }
    }
}

/** AGPL: whoever ships a changed copy points this at their own source. */
private const val SOURCE = "https://github.com/themagnusv/venus-local"

/** Projects whose published protocol work this app builds on (see THIRD_PARTY_NOTICES.md). */
private val CREDITS = listOf(
    "marstek-ble-control (sphings79, Hypfer)" to "Apache-2.0",
    "marstek-venus-monitor (rweijnen)" to "MIT",
    "Marstek-offline-endpoint (sphings79)" to "MIT",
    "hm2mqtt (tomquist)" to "MQTT field names",
)

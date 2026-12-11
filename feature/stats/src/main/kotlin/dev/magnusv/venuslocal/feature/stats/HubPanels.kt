package dev.magnusv.venuslocal.feature.stats

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.magnusv.venuslocal.core.designsystem.component.MessagePanel
import dev.magnusv.venuslocal.core.designsystem.component.PrimaryButton

/** Shows loading, "no hub" and error states; [ready] renders the data. */
@Composable
internal fun <T> HubContent(state: HubState<T>, onSetup: () -> Unit, onRetry: () -> Unit, ready: @Composable (T) -> Unit) {
    when (state) {
        HubState.Loading -> Box(Modifier.fillMaxWidth().padding(48.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        HubState.NotConfigured -> MessagePanel(
            stringResource(R.string.hub_missing_title),
            stringResource(R.string.hub_missing_body),
        ) { PrimaryButton(stringResource(R.string.hub_setup_action), onSetup, testTag = "hub.setup") }
        is HubState.Failed -> MessagePanel(
            stringResource(R.string.hub_failed_title),
            state.message ?: stringResource(R.string.hub_failed_body),
        ) { TextButton(onRetry, Modifier.testTag("hub.retry")) { Text(stringResource(R.string.hub_retry)) } }
        is HubState.Ready -> ready(state.data)
    }
}

package dev.magnusv.venuslocal

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.unit.dp
import dev.magnusv.venuslocal.core.designsystem.theme.VenusTheme
import dev.magnusv.venuslocal.core.ui.ChangeMessageHost

@OptIn(ExperimentalComposeUiApi::class)
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val app = application as VenusApp
        val directory = app.directory
        setContent {
            VenusTheme {
                // Test tags become resource ids, so UI tests can find elements independent of language and layout.
                Box(Modifier.semantics { testTagsAsResourceId = true }) {
                    VenusNavHost(directory, app.hub, app.hubLive, app.network, app.testing)
                    // One place for change progress and results, above every screen.
                    ChangeMessageHost(directory, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 72.dp))
                }
            }
        }
    }
}

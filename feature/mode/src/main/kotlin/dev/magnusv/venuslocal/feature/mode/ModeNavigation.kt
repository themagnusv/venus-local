package dev.magnusv.venuslocal.feature.mode

import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import androidx.navigation.toRoute
import dev.magnusv.venuslocal.core.device.DeviceDirectory
import kotlinx.serialization.Serializable

@Serializable
data class ModeRoute(val deviceId: String)

/** [slot] is the device slot to edit; a new rule passes a free slot and [isNew] = true. */
@Serializable
data class RuleRoute(val deviceId: String, val slot: Int, val isNew: Boolean)

fun NavGraphBuilder.modeScreens(
    directory: DeviceDirectory,
    onBack: () -> Unit,
    onEditRule: (deviceId: String, slot: Int, isNew: Boolean) -> Unit,
) {
    composable<ModeRoute> { entry ->
        val id = entry.toRoute<ModeRoute>().deviceId
        ModeScreen(directory, id, onBack, onEditRule = { slot, isNew -> onEditRule(id, slot, isNew) })
    }
    composable<RuleRoute> { entry ->
        val route = entry.toRoute<RuleRoute>()
        RuleEditorScreen(directory, route.deviceId, route.slot, route.isNew, onDone = onBack)
    }
}

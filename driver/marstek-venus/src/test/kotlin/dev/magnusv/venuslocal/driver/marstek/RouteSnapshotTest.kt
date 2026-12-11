package dev.magnusv.venuslocal.driver.marstek

import dev.magnusv.venuslocal.driver.marstek.features.VenusFeatures
import org.junit.Test

/**
 * Pins which features every model gets on which firmware, over which channels. A change here is a
 * change in what users can do; review the snapshot diff like code.
 */
class RouteSnapshotTest {
    @Test fun `routes per model and firmware`() {
        val text = buildString {
            for (model in VenusModel.entries) for (firmware in FIRMWARES) for (untested in listOf(false, true)) {
                appendLine("## ${model.name} on $firmware${if (untested) ", untested routes shown" else ""}")
                for (feature in VenusFeatures.all) {
                    val routes = feature.routesFor(model, firmware, untested)
                    if (routes.isEmpty()) continue
                    appendLine("$feature: " + routes.joinToString { r ->
                        r.channel.name + listOfNotNull("write-only".takeIf { !r.readable }, "untested".takeIf { !r.tested(model) })
                            .takeIf { it.isNotEmpty() }?.joinToString(prefix = " (", postfix = ")").orEmpty()
                    })
                }
            }
        }
        assertSnapshot("routes", text)
    }

    private companion object {
        /** 0 = unknown; 1476 and 1511 are test builds; 401 is the special build for Ukraine; 160 a future release. */
        val FIRMWARES = listOf(0, 147, 1476, 148, 149, 150, 151, 1511, 401, 160)
    }
}

package dev.magnusv.venuslocal.driver.marstek

import dev.magnusv.venuslocal.driver.marstek.features.VenusFeatures
import dev.magnusv.venuslocal.driver.marstek.spec.Channel
import dev.magnusv.venuslocal.driver.marstek.spec.FirmwareRange
import dev.magnusv.venuslocal.driver.marstek.spec.Route
import dev.magnusv.venuslocal.driver.marstek.spec.VenusFirmware
import org.junit.Test
import java.io.File

/** Generates `docs/feature-routes.md` from the feature specs; fails while the committed page is out of date. */
class CoverageTableTest {
    @Test fun `feature routes page is current`() {
        val text = buildString {
            appendLine("# Feature routes (generated)")
            appendLine()
            appendLine("Generated from the driver's feature specs (`driver/marstek-venus/.../features/`) by `CoverageTableTest`;")
            appendLine("edit the specs, then run the driver tests with `UPDATE_SNAPSHOTS=1`. Hardware results and notes are in")
            appendLine("[firmware-coverage.md](firmware-coverage.md).")
            appendLine()
            appendLine("Firmware is the Control release line: test builds count as their line, special builds as the release")
            appendLine("they're built on (" + VenusFirmware.SPECIAL_BUILDS.entries.joinToString { "${it.key} → ${it.value}" } + ").")
            appendLine("*write-only*: the value can't be read back over that channel. *verified*: worked on that hardware;")
            appendLine("*untested*: only offered with the testing switch. Routes without either come from the protocol references.")
            for (model in VenusModel.entries) {
                appendLine()
                appendLine("## ${model.displayName}")
                appendLine()
                appendLine("| Feature | Bluetooth | Local API | MQTT |")
                appendLine("|---|---|---|---|")
                for (feature in VenusFeatures.all) {
                    val routes = feature.routes.filter { model in it.models }
                    if (routes.isEmpty()) continue
                    fun cell(channel: Channel) = routes.filter { it.channel == channel }.joinToString("; ") { describe(it, model) }.ifEmpty { "—" }
                    appendLine("| ${feature.name} | ${cell(Channel.Bluetooth)} | ${cell(Channel.Wifi)} | ${cell(Channel.Mqtt)} |")
                }
            }
        }
        assertSnapshot(File("../../docs/feature-routes.md"), text)
    }

    private fun describe(route: Route<*>, model: VenusModel): String = listOfNotNull(
        when (val f = route.firmware) {
            is FirmwareRange.Lines -> when {
                f.from == 0 && f.until == Int.MAX_VALUE -> "all firmware"
                f.until == Int.MAX_VALUE -> "from ${f.from}"
                f.from == 0 -> "before ${f.until}"
                else -> "${f.from} to ${f.until - 1}"
            }
            is FirmwareRange.Builds -> "builds " + f.codes.sorted().joinToString()
        },
        "write-only".takeIf { !route.readable },
        route.verified?.let { v ->
            val here = v.filter { it.model == model }
            if (here.isEmpty()) "untested" else "verified on " + here.joinToString { "${it.firmware}" }
        },
    ).joinToString(", ")
}

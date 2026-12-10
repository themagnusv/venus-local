# Writing an integration

An integration connects the home server to another system: a notification service, Home Assistant,
a home automation bus, a dashboard. It sees the batteries through the same device model the app uses,
so it needs no battery protocol knowledge, and every change it makes goes through the same queue as
the app's (one at a time, sent to the battery once, never resent).

There are two ways in:

- **Any language:** API v2 over HTTP plus its live event stream, described in
  [api-v2.yaml](api-v2.yaml). Nothing to install on the server.
- **In the server (JVM):** a small Kotlin or Java library against `server/integration-api`. This is how
  the built-in ones (ntfy, the Home Assistant webhook) are made.

## The contract

`server/integration-api` is all an integration may use:

| Type | What it is |
|---|---|
| `IntegrationFactory` | `id`, `fields` (the settings it reads, so the web page can show and change them) and `create(settings)`: the integration, or null when its settings are missing |
| `Integration` | `start(hub, scope)`: subscribe, publish, serve; stops when `scope` is cancelled (at shutdown, or when the web page changes its settings and starts it again: close connections then). `test()`: "Save and test" in the web page |
| `Hub` | `batteries` (by id, grows as the hub records new ones), `alerts`, `zone`, `log()`, `report(ok, text)` (how it is doing, for the web page) |
| `Battery` | `id`, `name`, `model`, `firmware`, `device` (status, capabilities, settings) and `apply(change)` |
| `Settings` | the server's settings by environment name, e.g. `settings["NTFY_URL"]`: `.env` first, then what the web page stored |
| `Field` | one setting: its environment name, whether it is a secret (never shown again) and required |

Settings come from `.env` or the web page (a value in `.env` wins there and is locked). Pick names with
your integration's prefix (`MYSYSTEM_URL`), list them in `fields`, and return null from `create` when
they're missing, so nothing runs unless the user configured it. The web page can switch an integration
off and leave alert kinds out; both are handled by the server, not the integration.

## Example

```kotlin
class LowBatteryLamp : IntegrationFactory {
    override val id = "lamp"

    override fun create(settings: Settings): Integration? {
        val url = settings["LAMP_URL"] ?: return null
        return Integration { hub, scope ->
            scope.launch {
                hub.alerts.filter { it.kind == AlertKind.LowBattery }.collect { alert ->
                    hub.log("lamp: ${alert.deviceName} is low")
                    // ... switch the lamp at url
                }
            }
        }
    }
}
```

Changing a battery:

```kotlin
val battery = hub.batteries.value.values.first()
battery.apply(Change.SetNumber(SettingId.DepthOfDischarge, 80))   // Result<Unit>
battery.apply(Change.SelectMode(WorkMode.Ups))
```

What a battery offers depends on its model and firmware: read `battery.device.capabilities` (it can
change, e.g. after a firmware update) and only use what's there. Settings carry their kind (toggle,
number with range and step, choice with options); ids outside `SettingId.wellKnown` come with the
driver's own `title`.

## Packaging

1. List the factory in `META-INF/services/dev.magnusv.venuslocal.server.integration.IntegrationFactory`.
2. Build a JAR with your classes and any libraries the server doesn't already ship.
3. Put it into the plugins directory (`PLUGINS_DIR`, `/plugins` in the image; mount a volume there)
   and restart the server. The log lists what was loaded and started:
   `integrations: plugins lamp.jar` and `integrations: lamp, ntfy`.

A plugin that fails to load or start is logged and left out; the rest keep running.

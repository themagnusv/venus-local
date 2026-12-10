# Firmware coverage (Venus E 3.0)

What has been tried on real hardware, per feature, and what is coded but waits for newer firmware or
other hardware. Test unit: Venus E 3.0, Control (EMS) 148, BMS 114, inverter 117, no smart meter.

Over Ethernet, Control 151 without the vendor cloud restarted every ~3 minutes and refused a local
broker ("unknown ca"); 148 refused it over Ethernet as well. Over Wi-Fi, 148 accepts the local
broker. 151 (and 401, built on it) over Wi-Fi with a local broker is untested.

Routes per model and firmware are declared in the driver's `features/` package; the generated table is
[feature-routes.md](feature-routes.md).

✅ verified on hardware · 🟡 partly verified · ⏳ coded, untested · ⛔ not available on this firmware

MQTT = Wi-Fi through the home hub's broker ([mqtt-protocol.md](mqtt-protocol.md)). Verified on 148 by
sending each command through the hub: work mode (manual, self-consumption, AI), schedule rules, UPS
(slot 9 on/off, power), depth of discharge, max charge power, power class, backup output, LED, local
API (on/off, port), Bluetooth off and back on (no restart needed), clock. Other models get the same
commands only with "Show untested controls" (About).
From the app with the phone's Bluetooth off: settings, mode and UPS power read over MQTT; LED off/on,
reserve 88 → 85 → 88 and max charge 2500 → 2400 → 2500 set and confirmed by the battery.

## Works on Control 148

| Feature | Channel | Status | Notes |
|---|---|---|---|
| Live status, energy totals | Wi-Fi, Bluetooth | ✅ | Bluetooth fallback when Wi-Fi is silent |
| Discovery, follow a new IP | Wi-Fi | ✅ | |
| Device details, firmware versions | Wi-Fi, Bluetooth | ✅ | |
| Wi-Fi setup (join a network) | Bluetooth | ✅ | switching networks verified |
| Clock sync | Bluetooth | ✅ | |
| Manual mode, rules add / edit / delete | Bluetooth, MQTT | ✅ | read back via 0x0A, or `tim_<n>` in the MQTT status |
| UPS mode, UPS charge power | Bluetooth | ✅ | slot 9 |
| Charge now / Supply now (passive) | Wi-Fi | ✅ | app restores the mode afterwards; watchdog re-sends after interruptions |
| Backup output on / off | Bluetooth | ✅ | |
| LED on / off | Bluetooth, MQTT | ✅ | |
| Depth of discharge | Bluetooth, MQTT | ✅ | a change triggers a cloud fetch on 148 (stand-in cloud answers it) |
| Max charge power | Bluetooth, MQTT | ✅ | |
| Local API on / off, port | Bluetooth | ✅ | the app follows a port change |
| Meter type, three-phase | Bluetooth | ⛔ | not included (no meter to test with) |
| Bluetooth off | Bluetooth | ⏳ | deliberately untested: on 148 only a battery restart brings it back, which cuts the backup socket |
| Bluetooth back on after a restart | Bluetooth | ⏳ | queued and retried by the app; the 10-minute window after a restart is from marstek-ble-control ([ble-protocol.md](ble-protocol.md) §1.6) |
| Adding a unit over Bluetooth only | Bluetooth | ⏳ | coded, including switching to Wi-Fi once the battery reports its IP; untested |
| Self-consumption mode | Wi-Fi, Bluetooth | ⏳ | needs a smart meter to do anything useful |
| AI mode | Wi-Fi | ⏳ | depends on cloud price data; out of scope |
| Grid target offset | Bluetooth | ⏳ | only matters in self-consumption mode |
| Meter readings, phase detection | Wi-Fi, Bluetooth | ⛔ | removed; `EM.GetStatus` hung Control 148 (no meter attached) |
| Factory reset | Bluetooth | ⏳ | never tested on purpose |
| Firmware update (control only) | Bluetooth | ✅ | 148 → 151 from the archive; MTU 512; version read back over Bluetooth and Wi-Fi |

## Ignored or missing on Control 148

| Feature | What happens on 148 | Coded for |
|---|---|---|
| Power class (600 / 800 / 2500 W, command 0x15) | no acknowledgement, no change | Bluetooth from 150; Wi-Fi `Set.Ver` from 150 |
| Free discharge limit (0x17) | ignored by the E 3.0 on any firmware; it follows the power class | Venus A / D / E only |

## Coded for firmware 150+, untested

All of these are hidden on 148 and appear automatically when the battery reports 150 or newer.

| Feature | Channel | Notes |
|---|---|---|
| LED, depth of discharge over Wi-Fi | Wi-Fi `Led.Ctrl`, `DOD.SET` | write-only; Bluetooth stays the readable route |
| Bluetooth on / off over Wi-Fi | Wi-Fi `Ble.Adv` | makes turning Bluetooth back on possible without a restart; note the inverted flag |
| Power class | Bluetooth 0x15, Wi-Fi `Set.Ver` | |
| UPS mode over Wi-Fi | Wi-Fi `ES.SetMode` UPS | Bluetooth slot 9 remains the readable route |
| Factory reset over Wi-Fi | Wi-Fi `Reset.Factory` | |
| Peak shaving | Bluetooth 0x29 | write-only |

Control 149 (a regular release) is said to add Open API functions and a maximum output power
setting, so some of the above may already work there; the app gates them at 150 until verified.

## Firmware updates

Settings → Device firmware (`VenusFirmwareUpdate`, `ota/`). Control (EMS) images only; BMS, inverter
and MPPT images are refused, as are images whose own model tag isn't the connected model (the battery
checks neither). Sources: the community archive ([ble-protocol.md](ble-protocol.md) §5.4, fetched
by the phone only when the screen is open) or a file on the phone. The transfer follows
[marstek-ble-control](https://github.com/sphings79/marstek-ble-control) (`OtaManager`, direct
Bluetooth timings) step for step; while it runs the link carries nothing else. After the battery
accepts the image the app keeps the link, waits for the restart and reads `dev_ver` back.

On hardware: Control 148 → 151 from the archive. Android negotiated MTU 512; the battery reported
151 over Bluetooth after the restart and `ver: 151` over the Wi-Fi API. Control 151 reports the
model as `VenusE3.0` (148: `VenusE 3.0`); model lookup ignores spaces. Once, right after re-adding
the unit, 151 left the first Bluetooth link unanswered (STATE polls ignored for ~25 s); the app's
reconnect got answers within 5 s. STATE is 144 bytes and parses as on 148.

Community reports: failed **BMS** flashes have left units with BMS version 0 that neither
Bluetooth nor RS485 brought back (the BMS receives images itself, over CAN from the control board), so
BMS images stay blocked. Failed control updates are mostly "still on the old version"; Control 150 is
reported to stall Modbus TCP every ~35 min (fixed by a downgrade to 148).

Test versions report four digits (`1511` = 151.1); feature gates count them as their release line.
Real-image check: `VENUS_FIRMWARE_DIR=<folder with archive .bin files> ./gradlew :driver:marstek-venus:test`.

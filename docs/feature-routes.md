# Feature routes (generated)

Generated from the driver's feature specs (`driver/marstek-venus/.../features/`) by `CoverageTableTest`;
edit the specs, then run the driver tests with `UPDATE_SNAPSHOTS=1`. Hardware results and notes are in
[firmware-coverage.md](firmware-coverage.md).

Firmware is the Control release line: test builds count as their line, special builds as the release
they're built on (401 → 151).
*write-only*: the value can't be read back over that channel. *verified*: worked on that hardware;
*untested*: only offered with the testing switch. Routes without either come from the protocol references.

## Venus E 3.0

| Feature | Bluetooth | Local API | MQTT |
|---|---|---|---|
| Status | all firmware | all firmware | — |
| ModeSelfConsumption | all firmware | all firmware | all firmware, verified on 148 |
| ModeManual | all firmware | all firmware | all firmware, verified on 148 |
| ModeAi | — | all firmware | all firmware, verified on 148 |
| ModeUps | all firmware | from 150 | all firmware, verified on 148 |
| ModePassive | — | all firmware, write-only | — |
| Schedule | all firmware | — | all firmware, verified on 148 |
| DepthOfDischarge | all firmware | from 150, write-only | all firmware, verified on 148 |
| MaxChargePower | all firmware | — | all firmware, verified on 148 |
| PowerClass | from 150 | from 150, write-only | all firmware, verified on 148 |
| BackupPower | all firmware | — | all firmware, verified on 148 |
| LedLight | all firmware | from 150, write-only | all firmware, verified on 148 |
| Bluetooth | all firmware | from 150, write-only | all firmware, write-only, verified on 148 |
| PeakShaving | from 150, write-only | — | from 150, untested |
| GridTargetOffset | all firmware | — | — |
| LocalApi | all firmware | — | all firmware, verified on 148 |
| Clock | all firmware, write-only | — | all firmware, write-only, verified on 148 |
| FactoryReset | all firmware, write-only | from 150, write-only | — |
| DeviceDetails | all firmware | all firmware | all firmware, verified on 148 |
| WifiSetup | all firmware, write-only | — | — |
| FirmwareUpdate | all firmware, write-only | — | — |

## Venus A

| Feature | Bluetooth | Local API | MQTT |
|---|---|---|---|
| Status | all firmware | all firmware | — |
| ModeSelfConsumption | all firmware | all firmware | all firmware, untested |
| ModeManual | all firmware | all firmware | all firmware, untested |
| ModeAi | — | all firmware | all firmware, untested |
| ModeUps | all firmware | from 150 | all firmware, untested |
| ModePassive | — | all firmware, write-only | — |
| Schedule | all firmware | — | all firmware, untested |
| DepthOfDischarge | all firmware | from 150, write-only | all firmware, untested |
| MaxChargePower | all firmware | — | all firmware, untested |
| MaxDischargePower | all firmware | — | — |
| PowerClass | all firmware, write-only | from 150, write-only | all firmware, untested |
| BackupPower | all firmware | — | all firmware, untested |
| LedLight | all firmware | from 150, write-only | all firmware, untested |
| Bluetooth | all firmware | from 150, write-only | all firmware, write-only, untested |
| PeakShaving | from 150, write-only | — | from 150, untested |
| GridTargetOffset | all firmware | — | — |
| SurplusFeedIn | all firmware | — | all firmware, untested |
| LocalApi | all firmware | — | all firmware, untested |
| Clock | all firmware, write-only | — | all firmware, write-only, untested |
| FactoryReset | all firmware, write-only | from 150, write-only | — |
| DeviceDetails | all firmware | all firmware | all firmware, untested |
| FirmwareUpdate | all firmware, write-only | — | — |

## Venus D

| Feature | Bluetooth | Local API | MQTT |
|---|---|---|---|
| Status | all firmware | all firmware | — |
| ModeSelfConsumption | all firmware | all firmware | all firmware, untested |
| ModeManual | all firmware | all firmware | all firmware, untested |
| ModeAi | — | all firmware | all firmware, untested |
| ModeUps | all firmware | from 150 | all firmware, untested |
| ModePassive | — | all firmware, write-only | — |
| Schedule | all firmware | — | all firmware, untested |
| DepthOfDischarge | all firmware | from 150, write-only | all firmware, untested |
| MaxChargePower | all firmware | — | all firmware, untested |
| MaxDischargePower | all firmware | — | — |
| PowerClass | all firmware, write-only | from 150, write-only | all firmware, untested |
| BackupPower | all firmware | — | all firmware, untested |
| LedLight | all firmware | from 150, write-only | all firmware, untested |
| Bluetooth | all firmware | from 150, write-only | all firmware, write-only, untested |
| PeakShaving | from 150, write-only | — | from 150, untested |
| GridTargetOffset | all firmware | — | — |
| SurplusFeedIn | all firmware | — | all firmware, untested |
| LocalApi | all firmware | — | all firmware, untested |
| Clock | all firmware, write-only | — | all firmware, write-only, untested |
| FactoryReset | all firmware, write-only | from 150, write-only | — |
| DeviceDetails | all firmware | all firmware | all firmware, untested |
| FirmwareUpdate | all firmware, write-only | — | — |

## Venus E

| Feature | Bluetooth | Local API | MQTT |
|---|---|---|---|
| Status | all firmware | all firmware | — |
| ModeSelfConsumption | all firmware | all firmware | all firmware, untested |
| ModeManual | all firmware | all firmware | all firmware, untested |
| ModeAi | — | all firmware | all firmware, untested |
| ModeUps | — | from 150 | all firmware, untested |
| ModePassive | — | all firmware, write-only | — |
| Schedule | all firmware | — | all firmware, untested |
| DepthOfDischarge | all firmware | from 150, write-only | all firmware, untested |
| MaxChargePower | all firmware | — | all firmware, untested |
| MaxDischargePower | all firmware | — | — |
| PowerClass | all firmware, write-only | from 150, write-only | all firmware, untested |
| BackupPower | all firmware | — | all firmware, untested |
| LedLight | — | from 150, write-only | all firmware, untested |
| Bluetooth | all firmware | from 150, write-only | all firmware, write-only, untested |
| LocalApi | all firmware | — | all firmware, untested |
| Clock | all firmware, write-only | — | all firmware, write-only, untested |
| FactoryReset | — | from 150, write-only | — |
| DeviceDetails | all firmware | all firmware | all firmware, untested |

## Venus C

| Feature | Bluetooth | Local API | MQTT |
|---|---|---|---|
| Status | — | all firmware | — |
| ModeSelfConsumption | — | all firmware | — |
| ModeManual | — | all firmware | — |
| ModeAi | — | all firmware | — |
| ModeUps | — | from 150 | — |
| ModePassive | — | all firmware, write-only | — |
| DepthOfDischarge | — | from 150, write-only | — |
| PowerClass | — | from 150, write-only | — |
| LedLight | — | from 150, write-only | — |
| Bluetooth | — | from 150, write-only | — |
| FactoryReset | — | from 150, write-only | — |
| DeviceDetails | — | all firmware | — |

# Marstek Venus BLE protocol (focus: Venus E 3.0)

How Marstek Venus batteries talk over Bluetooth LE, in detail for the **Venus E 3.0**
(`MST_VNSE3_xxxx`, device type `VNSE3-0`). Other models (Venus A, Venus D, Venus E v1/v2) are
covered where they differ, so features can be gated per model.

Sources. Citations give the tag and a path inside that repository:

- **[C]** = [sphings79/marstek-ble-control](https://github.com/sphings79/marstek-ble-control)
  (Apache-2.0). Primary source.
- **[M]** = [rweijnen/marstek-venus-monitor](https://github.com/rweijnen/marstek-venus-monitor)
  (MIT). Secondary source. It targets mainly the **Venus E v1/v2** (`MST_ACCP_xxxx`, HMG-50 firmware
  line), **not** the E 3.0: good for cross-checking framing and OTA, not authoritative for E 3.0
  payloads.
- Related: [sphings79/Marstek-offline-endpoint](https://github.com/sphings79/Marstek-offline-endpoint)
  (cloud stand-in) and [tomquist/hm2mqtt](https://github.com/tomquist/hm2mqtt) (MQTT, see
  [mqtt-protocol.md](mqtt-protocol.md)).

Confidence tags used throughout:

- **HW**: confirmed on real hardware, per [C]'s comments or changelog, or on this project's test
  unit (§8).
- **FW**: from [C]'s static analysis of the firmware (noted in its source comments), not observed
  live.
- **CAP**: seen in the vendor-app Bluetooth capture published with [M] (`ota_sequence_annotated.txt`).
  That capture was taken on a Venus E, very likely v1/v2.
- **ASSUMED**: inferred from protocol similarity with other models. Unverified on E 3.0.

All multi-byte integers are **little-endian** unless stated otherwise. The exceptions are the
2-byte frame-length fields of Transition-HM and OTA frames, which are big-endian.

---

## 1. GATT, connection, model detection

Sources: [C] `src/lib/transport/WebBluetoothTransport.ts`, `src/lib/transport/Transport.ts`,
`src/lib/BLEConnectionManager.ts`, `src/lib/DeviceUtils.ts`, `src/lib/ota/FirmwareAnalysis.ts`
(`detectConnectedDeviceModel`), `src/App.tsx`; [M] `js/ble-protocol.js` (constants,
`connectAndDiscoverOnce`, keepalive), [M] `ota_sequence_annotated.txt`.

### 1.1 UUIDs

| Role | UUID | Notes |
|---|---|---|
| Primary service | `0000ff00-0000-1000-8000-00805f9b34fb` | |
| TX (app → device), write | `0000ff01-0000-1000-8000-00805f9b34fb` | All commands **and** all OTA frames go here. |
| RX (device → app), notify | `0000ff02-0000-1000-8000-00805f9b34fb` | Enable notifications (CCCD). All responses, including OTA ACKs, arrive here. |

In the CAP, the vendor app used ATT handle `0x0012` for writes (FF01) and handle `0x0015` for
notifications (FF02). The same pair carries both normal and OTA traffic.

### 1.2 Write type

- [C] sends **normal commands** with an acknowledged write (`writeValue`, i.e. Write Request /
  write-with-response).
- [C] sends **OTA frames** with `writeValueWithoutResponse`.
- [M] and the vendor app (CAP, ATT opcode `0x52`) use **Write Without Response for everything**.

[C] reports both working. On the E 3.0 (Control 148) acknowledged writes are accepted by Android but ignored by the battery
(§8): use Write Without Response (`WRITE_TYPE_NO_RESPONSE`) for everything.

### 1.3 MTU

Neither source requests an MTU explicitly. Web Bluetooth/Chrome negotiates one automatically. [C]
notes that notifications are capped at the negotiated ATT MTU, so large responses arrive split
across several notifications and must be reassembled (§2.4).

**Client guidance (inferred, not in the sources):** on Android, call `requestMtu(247)` or higher
after connecting. Two reasons:

- The OTA data frame is **138 bytes**, which needs MTU ≥ 141 for a Write Without Response.
- The largest normal command is CT type at 18 bytes. That fits the default MTU of 23 (20-byte
  payload), but barely.

Still keep the reassembler: the device may chunk notifications regardless of MTU.

### 1.4 Scan / name prefixes per model

All Marstek storage units advertise names starting with `MST_`; [C] filters scans on
`namePrefix: 'MST_'`. The name is `MST_<TYPE>_<4 chars>`, from the Control FW format string
`AT+QBLENAME=MST_<TYPE>_%c%c%c%c`.

| BLE name | Model (app label) | DEVICE_INFO `type=` | UI view |
|---|---|---|---|
| `MST_VNSE3_xxxx` | **Venus E 3.0** | `VNSE3-0` | `VenusEView` |
| `MST_VNSA_xxxx` | Venus A | `VNSA-0` | `VenusAView` |
| `MST_VNSD_xxxx` | Venus D | `VNSD-0` | `VenusDView` |
| `MST_ACCP_xxxx` | Venus E v1/v2 | `HMG-50` | `VenusE12View` |
| anything else | Unknown | – | `GenericDeviceView` (no controls) |

[M] `APP_CROSSCHECK_FINDINGS.md` §3 also lists non-storage Marstek prefixes: `MST-TPM` (CT002
meter), `MST-SMR`, `MST-P1`, `MST-IR`, `MST-TIC` and `MST-CHAR`. These use `-`, not `_`, and are
out of scope.

### 1.5 How the model is detected

**Model detection uses the advertised name only.** It does not use DEVICE_INFO.

- `parseDeviceName(name)` in [C] `DeviceUtils.ts`:
  - If the name does not start with `MST_`, the model is "Unknown Device".
  - Otherwise it splits on `_`. `parts[1]` maps as: `VNSA` → Venus A, `VNSD` → Venus D, `VNSE3` →
    Venus E 3.0, `ACCP` → Venus E 1/2.
  - `parts[2]` is the short ID.
- The OTA guard uses `detectConnectedDeviceModel`, which works on substrings: `includes('VNSA')`,
  then `'VNSD'`, then `'VNSE3'`, then `'ACCP'`.
- DEVICE_INFO `type=` (e.g. `VNSE3-0`) is only displayed. A client can use it as a secondary check.

### 1.6 Connection lifecycle, timing, keepalive

**Connect sequence:**

1. `gatt.connect()`
2. `getPrimaryService(FF00)`
3. Get characteristics FF01 and FF02.
4. `startNotifications(FF02)`.
5. The state becomes CONNECTED, and a STATE poll starts immediately ([C] `BLEConnectionManager`
   constructor → `doPoll()`).

**Settle delay.** [M] waits **2 s** after link-up before service discovery
(`POST_CONNECT_SETTLE_MS = 2000`). Its comment says: "Marstek devices need time between link-up
and GATT operations; getPrimaryService called too soon either hangs or the device drops the
link". [M] also uses a 10 s connect timeout and a 7 s discovery timeout.

**Commands ignored right after connect.** "The device tends to ignore commands for the first
~1–2 s after connecting." [C] works around this with retry loops: DEVICE_INFO and
GET_WORK_MODE_SETTINGS are re-sent every 3 s, first at +800 ms, up to 6 attempts, until a response
arrives ([C] `DeviceInfoWidget.tsx`, `WorkModeWidget.tsx`).

**TX mutex.** Every write goes through a single mutex. The mutex is released **25 ms after** each
write completes ([C] `writeLocked`). The source comment calls this a "give the firmware some time"
gap. OTA raw writes share the same mutex.

**STATE poll.** Command 0x03 is sent every **5 s** (`doPoll` → `setTimeout(5_000)`). The next poll
is always scheduled, even if the current one failed. `pollState()` cancels the timer and polls
immediately. The UI calls it after almost every write (read-after-write, §4).

**Idle timeout and keepalive.** [M] reports a firmware idle disconnect after roughly **30–35 s** of
no traffic. [M] reads FF02 every 25 s of idle as a keepalive. [C] needs no keepalive because its
5 s STATE poll keeps the link busy.

**Reconnect.** [C] reconnects to the same device without rescanning. On disconnect it stops
polling and clears the reassembly buffer. It also clears the buffer on every CONNECTING
transition.

**Bluetooth switched off (cmd 0x53 = 0).** The unit stops accepting BLE connections. Power-cycling
the storage makes it reachable again for **10 minutes** ([C] `i18n/en.ts`
`toggles.confirm.body2.*`).

---

## 2. Framing

Sources: [C] `src/lib/VenusPacket.ts`, `src/lib/BLEConnectionManager.ts` (`feedReassembler`,
`dispatchAssembledFrame`), `src/lib/ota/OtaFrameCodec.ts`; [M] `js/ble-protocol.js`
(`createCommandMessage`, `buildOtaFrame`, `buildTransitionHMFrame`), [M] `ota_sequence_annotated.txt`.

### 2.1 Normal HM frame (all regular commands, both directions)

```
offset  0      1      2      3      4 .. N-2     N-1
        0x73   LEN    0x23   CMD    PAYLOAD      XOR
```

- `LEN` (u8) is the **total frame length**, including the magic byte and the checksum:
  `LEN = 5 + payload.size`. The maximum is 255, so the maximum payload is 250 bytes. [C] throws if
  the frame would be longer.
- `XOR` is the XOR of **all preceding bytes** (0x73 through the last payload byte).
- Example: STATE request with an empty payload is `73 05 23 03 56`.

**Checksum note.** [M] also contains `createHMFrame`/`createMeterIPMessage`, which XOR only
`0x23 ^ CMD ^ payload`. Those helpers are not used for normal sends; [M] `createCommandMessage`
XORs everything, the same as [C]. The two variants differ only by `0x73 ^ LEN`, so **always use
XOR over all preceding bytes**. Vendor captures confirm this, e.g. `73 06 23 03 01 54`.

**Encode (Kotlin):**

```kotlin
fun hm(cmd: Int, p: ByteArray = byteArrayOf()): ByteArray {
    val n = 5 + p.size; require(n <= 255)
    val f = ByteArray(n)
    f[0] = 0x73; f[1] = n.toByte(); f[2] = 0x23; f[3] = cmd.toByte()
    p.copyInto(f, 4)
    var x = 0; for (i in 0 until n - 1) x = x xor (f[i].toInt() and 0xFF)
    f[n - 1] = x.toByte(); return f
}
```

### 2.2 Transition HM frame (2-byte length, with the 0x23 marker)

```
0x73  LEN_HI  LEN_LO  0x23  CMD  PAYLOAD...  XOR        (LEN = 6 + payload.size, big-endian)
```

This frame shape is used **only** in the OTA activation exchange (§5): the app sends
`73 00 07 23 10 AA ED` and the device replies `73 00 08 23 00 01 AA F3`. [C]'s reassembler accepts
it generically in case the device uses it elsewhere.

### 2.3 OTA frame (2-byte length, no marker)

```
0x73  LEN_HI  LEN_LO  CMD  PAYLOAD...  XOR              (LEN = 5 + payload.size, big-endian)
```

Used for OTA commands 0x54, 0x3A, 0x50, 0x51 and 0x52 in both directions. Details in §5.

### 2.4 Receive and reassembly rules ([C] `feedReassembler`)

Notifications can **split** a frame across several notifications, and can also **pack several
frames** into one notification. [C] appends every notification to a rolling buffer `buf`, then
loops:

1. **Resync.** Drop leading bytes until `buf[0] == 0x73`.
2. If `buf.size < 4`, wait for more data.
3. **Classify the frame:**
   - If `buf[2] == 0x23 && buf[1] >= 5`: **normal**, `declaredLen = buf[1]`.
   - Else if `buf[3] == 0x23`: **transition**, `declaredLen = (buf[1] << 8) | buf[2]`.
   - Else: **ota**, `declaredLen = (buf[1] << 8) | buf[2]`.

   The `buf[1] >= 5` guard matters: an OTA frame whose low length byte happens to be 0x23 has
   `buf[1] == 0x00`, so it is not mistaken for a normal frame.
4. **Bounds check.** `minLen` is 6 for transition frames and 5 otherwise. If
   `declaredLen < minLen` or `declaredLen > 4096`, drop one byte (`buf.shift()`) and go to step 1.
5. If `buf.size < declaredLen`, the frame is incomplete. Arm a **1 s stale timer**: if no further
   bytes complete the frame within 1 s, the whole buffer is discarded. Then wait.
6. Take `frame = buf[0 until declaredLen]` and verify the XOR checksum over `frame[0 until last]`.
   - **Bad checksum:** drop **one** byte (not the whole frame) and resync. This preserves a valid
     frame that a corrupt prefix had claimed.
   - **Good checksum:** remove `declaredLen` bytes from the buffer, then:
     - Hand the raw frame to the raw-frame subscribers (used by OTA).
     - If the frame is normal or transition, decode it and dispatch to the per-command
       listeners. Normal: `cmd = frame[3]`, `payload = frame[4 .. len-2]`. Transition:
       `cmd = frame[4]`, `payload = frame[5 .. len-2]`.
7. Loop for more frames.
8. **Overflow guard.** If the buffer grows beyond 8192 bytes, reset it.

**Response correlation.** A response carries the **same CMD byte** as the request. Dispatch is by
CMD only: there are no sequence numbers or tags. [M] additionally names `0x00` "Generic Response"
(used by the OTA activation ACK).

### 2.5 Timing summary

| Item | Value | Source |
|---|---|---|
| Post-write mutex hold | 25 ms | [C] `BLEConnectionManager.writeLocked` |
| STATE poll interval | 5 s | [C] `doPoll` |
| Reassembly stale timeout | 1 s | [C] `armReassemblyTimeout` |
| Initial-fetch retry (DEVICE_INFO, 0x0A) | first at 800 ms, then every 3 s, max 6 attempts | [C] widgets |
| UI "busy" timeout waiting for read-back | 7.5 s (10 s for a schedule slot) | [C] widgets |
| Vendor-app per-command retry | 3 attempts, 5 s timeout each | [M] `sendCommandWithRetry` |
| Post-connect settle | 2 s | [M] |
| Idle keepalive | 25 s (device idle drop ~30–35 s) | [M] |

---

## 3. Commands

Command IDs come from [C] `src/lib/VenusConst.ts` (`COMMAND_ID`). The parsers live in
[C] `src/lib/payloads/*.ts` and are registered in [C] `src/lib/payloads/VenusPayloads.ts`.

### 3.0 Overview and model support

| CMD | Name | Request payload | Response used by UI? | E 3.0 | A | D | E v1/v2 |
|---|---|---|---|---|---|---|---|
| 0x03 | STATE (RuntimeInfo) | empty (vendor app sends `[0x01]`) | yes, the main data source | ✔ HW | ✔ | ✔ HW | ✔ (FW) |
| 0x04 | DEVICE_INFO | empty | yes | ✔ | ✔ | ✔ | ✔ |
| 0x06 | FACTORY_RESET | `[type]` | no | ✔ (shown) | ✔ | ✔ | hidden |
| 0x09 | SET_WORK_MODE (global mode or schedule slot) | 1 or 10 bytes | no (re-reads) | ✔ modes 0, 1 | ✔ | ✔ | ✔ modes 0, 1, 5 |
| 0x0A | GET_WORK_MODE_SETTINGS | `[0x01]` | yes | ✔ ASSUMED layout | ✔ | ✔ | ✔ |
| 0x0B | SET_TIME | 7 bytes | no | ✔ FW | ✔ | ✔ | ✔ |
| 0x0F | BACKUP_POWER_CONTROL | `[0/1]` | no (STATE) | ✔ | ✔ | ✔ | ✔ |
| 0x15 | DEVICE_POWER_CLASS_CONTROL | u16 W | no (not readable) | ✔ 600/800/2500 FW | 800/1200/1500 | 800/2200/2500 | 800/2500 |
| 0x16 | CHARGE_POWER_LIMIT_CONTROL | u16 W | no (STATE) | ✔ FW | ✔ | ✔ | ✔ |
| 0x17 | DISCHARGE_POWER_LIMIT_CONTROL | u16 W | no (STATE) | **✘ value reverts** (HW) | ✔ | ✔ | ✔ |
| 0x18 | CT_TYPE_CONTROL | 13 bytes | no (STATE) | ✔ | ✔ | ✔ | hidden |
| 0x19 | CT_MODE_CONTROL | `[mode]` | no (STATE) | ✔ | ✔ | ✔ | ✔ |
| 0x1A | CT_READINGS | `[0x0A,0x0B,0x0C]` | yes | ✔ ASSUMED | ✔ | ✔ | ✔ |
| 0x1D | PHASE_AUTODETECTION | `[0x0A,0x0B,0x0C]` | no (STATE) | ✔ ASSUMED | ✔ | ✔ | ✔ (see §6 conflict) |
| 0x28 | LOCAL_API_CONTROL | 3 bytes | no (STATE) | ✔ FW | ✔ | ✔ | ✔ |
| 0x29 | PEAK_SHAVING_CONTROL | 3 bytes | no (not readable) | ✔ FW (Control 150) | ✔ (Control 150+) | ✔ (v150+) | ✘ |
| 0x41 | SURPLUS_FEED_IN_CONTROL | `[0/1]` | no (STATE) | **✘ not in FW** | ✔ | ✔ | ✘ |
| 0x42 | BATTERY_MODULES_STATE | `[0x01]` | yes | **✘ not in FW** | ✔ | ✔ HW | ✘ |
| 0x53 | BLUETOOTH_CONTROL | `[0x0A, 0/1]` | no (STATE) | ✔ | ✔ | ✔ | ✔ (Control 156+) |
| 0x54 | DEPTH_OF_DISCHARGE_CONTROL | `[percent]` | no (STATE) | ✔ 30–88 FW+HW | 30–88 FW | 30–88 (unconfirmed) | 30–90 (Control 156+) |
| 0x55 | SELF_CONTROL_POWER_OFFSET | i16 W | no (STATE) | ✔ HW read-back (FW 148) | ✔ | ✔ | ✘ |
| 0x59 | LED_CONTROL | `[0/1]` | no (STATE) | ✔ | ✔ | ✔ | hidden (no read-back) |

E 3.0 support evidence is in the big header comment of [C] `src/components/views/VenusEView.tsx`.
It decompiles Control 149/150 VNSE3-0 and finds handler log strings for peak shaving, local API,
time, self-control offset, the charge/discharge setters, schedule slots, CT/meter, LED, backup
power and factory reset.

**What set-command responses look like.** For all set commands, [C] registers a `FROM_BYTES` that
simply mirrors the request layout, but **no widget consumes these responses**. The UI confirms
changes by re-reading STATE or 0x0A. [M] documents some responses for E v1/v2:

- 0x0F: 1 byte, `0x01` = enabled, `0x00` = disabled.
- 0x15: 1 byte, `0x00` = changed, `0x01` = already set.
- 0x54: 1 byte, the stored DoD.
- 0x53: `[subcmd, status]`.
- 0x06: `[type, status]`, status `1` = success.

These are unverified on E 3.0. Do not depend on them; poll STATE instead.

Example request frames below were computed with the checksum rule from §2.1. The ones marked CAP
match the vendor capture byte for byte.

---

### 3.1 STATE (0x03): RuntimeInfo

**Request.** Empty payload: `73 05 23 03 56`. The vendor app (CAP) sends `73 06 23 03 01 54`
(payload `[0x01]`). Both work.

**Response.** A model-specific payload, distinguished **by payload length** ([C]
`src/lib/payloads/StatePayload.ts`):

| Payload length | Layout |
|---|---|
| 104, 109, 111 | Venus E v1/v2 (Control 153 / 155 / 156+) |
| ≥ 153 | Venus A / D extended layout. Venus D sends 167. |
| 125 – 152 | **Venus E 3.0** extended layout. E3 sends **133** on EMS 147 and **139** on EMS 150. |
| ≥ 107, other | Common fields plus local API only |

[C] gates on length, not on the model name. Gating on both is safer: model from the BLE name, then
a sanity check of the length.

Bounds-check every read: [C]'s Venus D extended parser once read `getInt16(140)` from E3's 133-byte
payload and lost the whole STATE parse (fixed in [C] v1.3.3).

#### 3.1.1 Common block (all models; E 3.0 uses these offsets)

Offsets are into the payload, i.e. frame offset minus 4. "[M]" in the Notes column is the
monitor's label for the same offset (E v1/v2 firmware v155, [M] `js/protocol/payloads/RuntimeInfo.ts`).

| Off (dec / hex) | Type | Field ([C] name) | Scale / unit | Notes |
|---|---|---|---|---|
| 0 / 0x00 | i16 | BackupLoadPower | W | Off-grid/EPS load. User-confirmed: 0 W normally, ~93 W with a backup load. [M] calls it "gridPower"; that label is wrong per [C]. |
| 2 / 0x02 | i16 | AcOutputPower | W | Total AC/inverter output; matches HA "AC power". [M]: "batteryPower". |
| 4 / 0x04 | u8 | InverterState | enum | 0 SLEEP, 1 STANDBY, 2 CHARGE, 3 DISCHARGE, 4 BACKUP, 5 OTA, 6 BYPASS (`INVERTER_STATE`). No value table is known for E v1/v2. |
| 5, 6 | u8 | – | | [M]: statusB/statusC (bitfields, unverified) |
| 7 / 0x07 | u8 | CTConnected | bool (`== 1`) | [M]: statusD |
| 8 | u8 | – | | unknown |
| 9 / 0x09 | i16 | RemainingEnergy | ×10 → Wh | [M]: unknown u16 |
| 11 / 0x0B | u8 | SoC | % | |
| 12 / 0x0C | u16 | – | | [M]: device FW version |
| 14 / 0x0E | u32 | DailyEnergyIn | ×10 → Wh | charge today |
| 18 / 0x12 | u32 | MonthlyEnergyIn | **×1 → Wh** | Different scale from its siblings. [M] reads it as raw/1000 → kWh, which is consistent. |
| 22 / 0x16 | u32 | DailyEnergyOut | ×10 → Wh | |
| 26 / 0x1A | u32 | MonthlyEnergyOut | ×10 → Wh | |
| 30–37 | – | – | | unknown |
| 38 / 0x26 | u8 | WorkMode | enum | 0 self-consumption, 1 manual, 5 economy (E v1/v2 only) |
| 39 / 0x27 | u8 | – | | [M]: autoWorkModeChange |
| 41 / 0x29 | u32 | TotalEnergyIn | ×10 → Wh | |
| 45 / 0x2D | u32 | TotalEnergyOut | ×10 → Wh | |
| 49 / 0x31 | u8 | BackupPower | bool (`== 1`) | EPS output enabled (cmd 0x0F) |
| 61 / 0x3D | u8 | – | | [M]: WiFi RSSI |
| 71 / 0x47 | u8 | – | | [M]: EU 800 W mode flag (set by 0x15) |
| 72 / 0x48 | u16 | ChargePowerLimit | W | cmd 0x16 |
| 74 / 0x4A | u16 | DischargePowerLimit | W | cmd 0x17. **On E3 this reflects the power class** (cmd 0x15). |
| 76 / 0x4C | u8 | CTType | enum | configured meter type (`CT_TYPE`). [M]: "detected CT type". |
| 77 / 0x4D | u8 | Phase | enum | 0 scanning, 1 L1, 2 L2, 3 L3, 5 error; 4 unknown (FIXME) |
| 78 / 0x4E | u8 | CTMode | enum | 0 single-phase, 1 three-phase. [M]: "parallelMode". |
| 79 / 0x4F | u16 | – | | [M]: BMS version |
| 81 / 0x51 | ASCII[12] | CommunicationModuleFirmwareVersion | string | bytes 81..92, e.g. `202409090159`. May contain NULs; trim them. |
| 93–100 | – | – | | [M] (E v1/v2): 0x5F CT timing profile, 0x60 parallel state, 0x61 generator, 0x62 Shelly port (u16 **BE**). Unverified on E3. |
| 101 / 0x65 | u8 | LocalApiEnabled | bool | all models (needs length ≥ 107 on A/D/E3) |
| 102–104 | – | – | | E3/A/D: unknown |
| 105 / 0x69 | u16 | ApiPort | port | **E3/A/D**. E v1/v2 has it at **102**. |

#### 3.1.2 Venus E 3.0 extended block (payload length 125–152)

Source: [C] `StatePayload.ts`, the `else if (bytes.length >= 125)` branch. The builder is
`BLE_Build_RuntimeInfo_VNSE3 @0x0800a79c`. Offsets were confirmed against a real EMS-147 capture,
where DoD 88 %, Bluetooth on and LED on all landed on these exact bytes (**HW**). The offset of the
self-control offset field was confirmed on FW 148 (**HW**). These fields sit 28 bytes earlier than
on Venus D because E3 has no MPPT or multi-pack fields.

| Off | Type | Field | Unit | Notes |
|---|---|---|---|---|
| 107–111 | – | – | | unknown (on A/D this is the MPPT block; E3 has no PV) |
| 112 / 0x70 | i16 | BatteryPower | W | negative = discharging |
| 114–115 | – | – | | unknown |
| 116 / 0x74 | i16 | GridPower | W | firmware formula: AC output − backup load |
| 118–119 | – | – | | unknown |
| 120 / 0x78 | u8 | BluetoothEnabled | bool (`== 1`) | cmd 0x53 |
| 121 / 0x79 | u8 | DepthOfDischarge | % | cmd 0x54; value equals the DoD set (88 → 12 % reserve) |
| 122 / 0x7A | i16 | SelfControlPowerOffset | W, signed | cmd 0x55 (config+0x83) |
| 124 / 0x7C | u8 | LEDLight | bool (`== 1`) | cmd 0x59 |
| 125–132 (138) | – | – | | unknown. EMS 150 adds a 6-byte trailing block past all known fields. |

E3 has **no** `SurplusFeedIn` field and **no** `MPPTn` fields. Leave them null; the UI hides them.

#### 3.1.3 Venus A / D extended block (payload length ≥ 153), for reference

| Field | Offset and type |
|---|---|
| MPPT1..4 power | u16 / 10 → W at 107, 110, 113, 116 |
| MPPT1..4 enabled flag | u8 at 109, 112, 115, 118 |
| SurplusFeedIn | u8 at 133 |
| BatteryPower | i16 at 140 |
| GridPower | i16 at 144 |
| BluetoothEnabled | u8 at 148 |
| DoD | u8 at 149 |
| SelfControlPowerOffset | i16 at 150 |
| LEDLight | u8 at 152 |

#### 3.1.4 Venus E v1/v2 (lengths 104 / 109 / 111), for reference

These fields are read only when the payload is 111 bytes:

| Field | Offset and type |
|---|---|
| LocalApiEnabled | u8 at 101 |
| ApiPort | u16 at 102 |
| BluetoothEnabled | u8 at 109 |
| DoD | u8 at 110 (comment: "100 - stored value") |

The v1/v2 payload has no battery power, grid power, LED, offset, MPPT or surplus fields.

**Unresolved conflict for 0x6B–0x6F.** [M] `APP_CROSSCHECK_FINDINGS.md` (its notes on the vendor Android
app) says that on E v1/v2, payload 0x6D is the working pack index and 0x6E is the subscription
status, **not** BLE lock / DoD. The app gets BLE lock and DoD from MQTT or the dedicated commands
instead. [C] maps 109 = 0x6D → Bluetooth and 110 = 0x6E → DoD for E v1/v2. This does not affect
E3, whose offsets are different and HW-confirmed.

---

### 3.2 DEVICE_INFO (0x04)

**Request.** Empty payload: `73 05 23 04 51`.

**Response.** ASCII text of comma-separated `key=value` pairs. Parse it by:

1. UTF-8 decoding the payload.
2. Splitting on `,`.
3. Splitting each pair on `=`, trimming both sides, and keeping the pair only if both key and value
   are non-empty.

Source: [C] `src/lib/payloads/DeviceInfoPayload.ts`.

Venus A example: `type=VNSA-0,id=234567890123456789012345,mac=0a1b2c3de4f7,dev_ver=147,bms_ver=106,fc_ver=202409090159,inv_ver=113,mppt_v=0t`

| Key | Meaning | UI label | E 3.0 |
|---|---|---|---|
| `type` | device type | Model type | `VNSE3-0` |
| `id` | 24-hex device ID | Device ID | ✔ |
| `mac` | MAC, no separators | MAC | ✔ |
| `dev_ver` | Control/EMS FW | EMS firmware | ✔ |
| `bms_ver` | BMS FW | BMS firmware | ✔ |
| `inv_ver` | inverter (VNS / Micro) FW | VNS firmware | ✔ |
| `fc_ver` | comm module (FC41D) FW build stamp | Comm module | ✔ |
| `mppt_v` | MPPT FW | MPPT firmware | **absent on E3**. Its format string ends at `inv_ver=%d`, so the row is hidden (`showMppt={false}`). |

**Version formatting.** A 4-digit version is a beta: insert a dot before the last digit (`1492` →
`149.2 (Beta)`). Anything else is shown as-is. Source: [C] `src/lib/ota/FirmwareArchive.ts`
(`formatVersion`, `versionLabel`).

**UI behaviour.**

- On connect, send at +800 ms, then every 3 s, up to 6 attempts, until data arrives.
- There is a manual refresh button; its spinner times out after 5 s.
- [C] `src/components/widgets/DeviceInfoWidget.tsx`.

---

### 3.3 SET_WORK_MODE (0x09)

Source: [C] `src/lib/payloads/SetWorkModePayload.ts`, `ManualWorkModeSlotControlPayload.ts`,
`src/lib/VenusConst.ts`. 0x09 has **two forms**.

#### 3.3.1 Set the global mode: 1-byte payload

```
[0] mode u8
```

| Mode | Meaning | Models |
|---|---|---|
| 0x00 | SELF_CONSUMPTION | all |
| 0x01 | MANUAL (schedule) | all |
| 0x05 | ECONOMY ("AI" in the vendor app) | **Venus E v1/v2 only**. Not offered on E3. |

Mode 3 ("Passive") exists in the firmware but cannot be set over BLE.

Examples: `73 06 23 09 00 5F` (self-consumption), `73 06 23 09 01 5E` (manual).

#### 3.3.2 Write one schedule slot: 10-byte payload

```
[0] 0x01                 (constant: the "manual" selector)
[1] slotIndex u8         0..9 (9 = UPS slot, see §3.4)
[2] startHour u8         0..23
[3] startMinute u8       0..59
[4] endHour u8
[5] endMinute u8
[6] days u8              bitmask: Mon 0x01, Tue 0x02, Wed 0x04, Thu 0x08, Fri 0x10, Sat 0x20, Sun 0x40; every day = 0x7F
[7..8] power i16 LE      signed, encodes the action (below)
[9] enabled u8           1 / 0
```

**Power encoding** (`ManualWorkModeSlotControlPayload.toBytes`):

| Action (`MANUAL_MODE_SCHEDULE_ITEM_ACTION`) | Raw i16 |
|---|---|
| CHARGE (0) | `-powerW` |
| DISCHARGE (1) | `+powerW` |
| SELF_CONSUMPTION (2) | `-1` (`0xFFFF`) |
| UPS (3), slot 9 only | `-powerW` (encoded like charge) |

**CAP example.** Slot 0, 13:00–16:00, Thursday only, charge 2000 W, disabled:
`73 0F 23 09 01 00 0D 00 10 00 08 30 F8 00 8A` (`0xF830` = −2000).

**Deleting a slot.** The UI writes the same slot back with `00:00–00:00` and `enabled = 0`,
keeping the other fields. A slot counts as "empty" when all four time bytes are 0 and it is
disabled.

**Unknowns:**

- Whether writing a slot also switches the global mode to MANUAL. Byte [0] = 0x01 suggests it
  might.
- How overlapping slots and end < start (overnight) are handled. The UI does not validate times.

#### 3.3.3 E 3.0 specifics

- Global modes offered: self-consumption and manual only (`economyModeSupported` defaults to
  false).
- Slot power range in the UI: **100..2500 W** (`scheduleItemMinPower` default 100,
  `scheduleItemMaxPower={2500}`). The minimum of 100 also avoids a 1 W charge encoding as −1, which
  would read back as self-consumption.
- UPS slot is enabled in the UI (`scheduleItemUPSSupported={true}`). **HW (this project, E 3.0
  Control 148):** with UPS mode at 2500 W charge power set from the vendor app, 0x0A returned
  slot 9 = `00:00–23:59, days 0x7F, power -2500, enabled` while STATE byte 38 (WorkMode) and the
  Wi-Fi API both reported plain "Manual". UPS must therefore be derived from slot 9.
- Selecting the **800 W power class** (0x15) makes the firmware clamp all slot powers to 800 W.

---

### 3.4 GET_WORK_MODE_SETTINGS (0x0A), a.k.a. "Settings Info"

**Request.** Payload `[0x01]`: `73 06 23 0A 01 5D` ([C] `WorkModeWidget.tsx` `REQUEST_PAYLOAD`).
[M] sends it with an empty payload.

**Response.** 10 slots × 8 bytes = **80 bytes** ([M] also observed an 80-byte payload). Parse with
`for i in 0..9: off = i*8; stop if off + 8 > len` ([C] `GetWorkModeSettingsPayload.ts`).

| Slot byte | Field | Type |
|---|---|---|
| +0 | startHour | u8 |
| +1 | startMinute | u8 |
| +2 | endHour | u8 |
| +3 | endMinute | u8 |
| +4 | days | u8 bitmask (as in §3.3.2) |
| +5..+6 | rawPower | i16 LE |
| +7 | enabled | u8 (`== 1`) |

Note that the read layout has **no** slot index and **no** leading 0x01, and the field order
differs from the write payload, which carries 2 extra leading bytes.

**Decoding `rawPower`:**

| Condition | Action | Power shown |
|---|---|---|
| `i == 9` | UPS | `abs(rawPower)` |
| `rawPower == -1` | SELF_CONSUMPTION | 0 |
| `rawPower < 0` | CHARGE | `abs(rawPower)` |
| otherwise (including 0) | DISCHARGE | `rawPower` |

`isEmpty = startH == 0 && startM == 0 && endH == 0 && endM == 0 && !enabled`.

**E3 status: ASSUMED.** The layout is shared with Venus A/D and was not separately verified on E3.
The firmware log string `Set time period, ...` exists in E3 Control 150.

---

### 3.5 SET_TIME (0x0B)

Payload, 7 bytes ([C] `src/lib/payloads/SetTimePayload.ts`):

```
[0..1] year u16 LE (full year, e.g. 2026; the firmware subtracts 2000)
[2] month 1..12   [3] day 1..31   [4] hour 0..23   [5] minute   [6] second
```

- The firmware calls `RTC_SetDateTime()`. The values are **local wall-clock time**, which is what
  the schedules run on.
- Example for 2026-11-14 13:05:09: `73 0C 23 0B EA 07 0B 0E 0D 05 09 BE`.
- The device clock cannot be read back via [C]. The device normally gets its time from the cloud
  or from a stand-in such as [Marstek-offline-endpoint](https://github.com/sphings79/Marstek-offline-endpoint).
- E3: FW log `Sys time set, ...` is present (**FW**).
- UI: a datetime input prefilled with "now" plus a "now" button. Apply sends, then polls STATE.
  No other validation beyond rejecting an invalid date ([C] `SetTimeWidget.tsx`).

---

### 3.6 FACTORY_RESET (0x06)

**Payload:** `[type]` ([C] `src/lib/payloads/FactoryResetPayload.ts`).

| Value | [C] meaning (UI label) | [M] meaning (E v1/v2) |
|---|---|---|
| 0x01 | FULL: "Factory Reset, Delete All Data" (also wipes energy history) | "WiFi Settings Reset" |
| 0x02 | SETTINGS_ONLY: "Factory Reset and Keep Data" (resets settings only) | "Complete Factory Reset" |

**⚠ The two sources contradict each other.** The [C] E v1/v2 view comment says "modes 1 and 2
exist, the effect of each was not fully read out". **No source confirms the effect on E 3.0.**

**UI:**

- Two buttons, each guarded by a confirm dialog with different warning text per type.
- After sending, show a toast and **disconnect after 1 s**.
- Example: `73 06 23 06 02 52`.
- [C] `FactoryResetWidget.tsx`.

---

### 3.7 BACKUP_POWER_CONTROL (0x0F)

- **Payload:** `[1]` = on, `[0]` = off. Example: `73 06 23 0F 01 58`.
- **Read-back:** STATE byte 49.
- Enables the EPS / backup socket. UPS-slot behaviour only makes sense with this on.
- [C] `BackupPowerControlPayload.ts`, `TogglesWidget.tsx`.

---

### 3.8 Power class and limits (0x15, 0x16, 0x17)

#### 0x15 DEVICE_POWER_CLASS_CONTROL

Source: [C] `src/lib/payloads/DevicePowerClassControlPayload.ts`, `VenusConst.ts` comment.

- **Payload:** `u16 LE watts`. Examples: 800 W = `73 07 23 15 20 03 61`; 600 W =
  `73 07 23 15 58 02 18`.
- The firmware accepts **only a fixed, model-specific set** and silently ignores other values:

  | Model | Accepted classes (W) |
  |---|---|
  | **Venus E 3.0** | **600, 800, 2500** (no 2200) |
  | Venus A | 800, 1200, 1500 |
  | Venus D | 800, 2200, 2500 |
  | Venus E v1/v2 | 800, 2500 |

- The setting persists to EEPROM. Selecting **800 W also clamps all schedule slot powers to
  800 W**. 600 W is for countries that cap output at 600 W.
- **Not reported in STATE.** The UI keeps a local selection with no initial value: the button
  group starts unselected.
- On E3, the power class is how discharge power is set. It writes the max-discharge register
  (config+4, read back as STATE DischargePowerLimit at byte 74).

#### 0x16 CHARGE_POWER_LIMIT_CONTROL

- **Payload:** `u16 LE watts`. Example for 2500 W: `73 07 23 16 C4 09 8C`.
- **Read-back:** STATE byte 72.
- E3 ceiling: 2500 W. The config parser defaults both max charge and max discharge to
  `0x9C4` = 2500 (**FW**).
- Working setter `FUN_0800663c` (config+2) on E3.

#### 0x17 DISCHARGE_POWER_LIMIT_CONTROL

- **Payload:** `u16 LE watts`.
- **Read-back:** STATE byte 74.
- **Not usable on E 3.0.** A value set via 0x17 "just reverts". The firmware writes config+4 only
  from the power-class path and the config default. This was confirmed on real FW-147 hardware,
  where the value springs back to 2500 (**HW**), and in the decompiled v150 builder. The E3 view
  hides it (`showDischargeLimit={false}`).
- Works on A, D and E v1/v2.

**Note on the old bug.** 0x15 was previously misused as "max discharge". The free discharge limit
is 0x17.

**UI** ([C] `src/components/widgets/PowerLimitsWidget.tsx`, `VenusEView.tsx`):

- Charge slider from 0 to `max(chargeOptions)` = 2500 on E3, in **50 W steps**. It sends only on
  release, and only if the value changed.
- After sending, it calls `pollState()`. A pending indicator stays until STATE shows the new
  value, or for 7.5 s.
- Power class: an exclusive button group (E3: 600 / 800 / 2500) that sends immediately.
- No confirmation dialogs. A note reads "Observe the legal regulations in your country".

---

### 3.9 CT / meter (0x18, 0x19, 0x1A, 0x1D)

Sources: [C] `src/lib/payloads/CTTypeControlPayload.ts`, `CTModeControlPayload.ts`,
`CTReadingsPayload.ts`, `src/components/widgets/CTWidget.tsx`; [M] `CT_METER_POLLING.md`.

#### 0x18 CT_TYPE_CONTROL

- **Payload, 13 bytes:** `[type u8] + 12 × 0x30` (ASCII `"000000000000"`).
- [M] identifies the 12 bytes as the meter's **ASCII MAC** (`g_ct_meter_mac_ascii`); [C] always
  sends zeros.
- Example (CT003): `73 12 23 18 04 30 30 30 30 30 30 30 30 30 30 30 30 5E`.
- **Read-back:** STATE byte 76.

| Value | [C] label (UI options) | [M] (E v1/v2 FW v155) |
|---|---|---|
| 0x01 | Shelly Pro 3EM | Shelly EM (Gen2), JSON `EM.GetStatus` |
| 0x03 | – | CT002 (`HME-4`) |
| 0x04 | Marstek CT003 | CT003 (`HME-3`) |
| 0x05 | Shelly 3EM | Shelly EM Gen3 / Pro EM 50 (`EM1.GetStatus`) |
| 0x06 | Shelly Pro EM 50 | " |

- [M]: types 0, 2 and 7 bypass normal CT polling. E v1/v2 accepts 0..11 with an unknown mapping,
  so [C] hides the selector on E v1/v2.
- The Shelly-emulation trick (from the [C] README): the battery polls UDP port **1010** on the LAN.
  The firmware does substring parsing; a reply like
  `a_act_power==${l1},b_act_power==${l2},c_act_power==${l3},total_act_power==${total}` suffices.

#### 0x19 CT_MODE_CONTROL

- **Payload:** `[mode]`: `0x00` single-phase, `0x01` three-phase.
- **Read-back:** STATE byte 78.

#### 0x1A CT_READINGS

- **Request:** `[0x0A, 0x0B, 0x0C]`, i.e. `73 08 23 1A 0A 0B 0C 4F`.
- **Response** (≥ 18 bytes):

  | Off | Type | Field |
  |---|---|---|
  | 0 | i32 | L1 power (W) |
  | 4 | i32 | L2 power |
  | 8 | i32 | L3 power |
  | 12 | i32 | Total power |
  | 16 | i16 | "device" (unused by the UI, meaning unknown) |

- On-demand only: a "Fetch" button with a 7.5 s timeout.

#### 0x1D PHASE_AUTODETECTION

- **Request:** `[0x0A, 0x0B, 0x0C]`, i.e. `73 08 23 1D 0A 0B 0C 48`.
- No useful response. The result appears in **STATE byte 77** (`Phase`): 0 = scanning/detecting,
  1/2/3 = L1/L2/L3, 5 = detection failed, 4 = unknown.
- UI: poll STATE 2 s after sending. The spinner shows while `Phase == 0` or for 8 s (the code
  comment says "A lie!").

**CT UI logic:**

- CT type select and mode toggle are synced from STATE unless a config write is in flight (busy
  for up to 7.5 s, then `pollState`).
- If `CTConnected == false` (STATE byte 7), show "No CT meter connected" and hide the phase and
  readings sections. Otherwise Phase 0 would spin forever.
- The phase-detect button is disabled while scanning or busy.

**E3 status.** Present: E3 FW contains the `Recv ip_len`/`meter_ip` CT/meter handler (**FW**). The
README says "CT confirmed working by a user". The exact 0x1A / 0x1D layouts on E3 are **ASSUMED**
shared.

---

### 3.10 LOCAL_API_CONTROL (0x28)

- **Payload, 3 bytes:** `[enabled u8][port u16 LE]`. Example (enable, port 30000):
  `73 08 23 28 01 30 75 34`.
- The firmware always writes the port, so always send the desired port, even when disabling. [M]
  sends `[0,0,0]` to disable.
- Controls the device's local **UDP JSON-RPC** API (EEPROM 0x371). **This is not Modbus TCP**, which
  cannot be toggled here.
- The flag is read live by the UDP server task, so the change takes effect immediately.
- **Read-back:** STATE byte 101 (enabled) and **u16 LE at 105** (port) on E3/A/D. Default port is
  30000.
- **UI:**
  - A switch plus a port field (1–65535) and an Apply button, enabled only when edited ("dirty").
  - Fields sync from STATE only when not dirty and not busy.
  - After Apply: `pollState()`, then hold busy for 2 s before re-syncing.
- E3: FW log `Set local api enable` / `port` is present (**FW**); the read-back was confirmed in
  [C] v1.3.3.
- [C] `src/lib/payloads/LocalApiControlPayload.ts`, `LocalApiWidget.tsx`.

---

### 3.11 PEAK_SHAVING_CONTROL (0x29)

- **Payload, 3 bytes:** `[state u8 1/0][power i16 LE W]`. Example (on, 600 W):
  `73 08 23 29 01 58 02 2A`.
- The firmware persists both values (EEPROM 0x394) and caps grid power at the threshold.
- **Not reported in STATE.** The widget is fire-and-forget: local defaults are off / 600 W, and it
  always starts from those after a reload.
- UI input hints: 0–2500 W, step 50. There is no hard validation. The power field is disabled
  while the switch is off, but its value is still sent.
- E3: present in **Control 150** (`Set Peak shaving, power = %d, peak_state = %d.`). On Venus A it
  is absent in Control 149, so **E3 units on EMS < 150 likely ignore it** (unverified).
- [C] `src/lib/payloads/PeakShavingControlPayload.ts`, `PeakShavingWidget.tsx`.

---

### 3.12 SELF_CONTROL_POWER_OFFSET (0x55)

- **Payload:** `i16 LE watts`, signed. Examples: +50 W = `73 07 23 55 32 00 30`; −50 W =
  `73 07 23 55 CE FF 33`.
- Biases the self-consumption controller to target this grid power instead of 0 W.
- **The firmware clamps the value:** a positive offset to the charge limit, a negative offset to
  −(discharge limit). The read-back can therefore be smaller than what was sent; for example, a
  positive offset becomes 0 when the charge limit is 0.
- **Read-back:** STATE **i16 at 122** on E3 (**HW**, FW 148); at 150 on A/D.
- UI: number field from −2500 to 2500, step 10. Same dirty/busy/2 s-hold pattern as Local API.
- [C] `src/lib/payloads/SelfControlPowerOffsetPayload.ts`, `SelfControlPowerOffsetWidget.tsx`.

---

### 3.13 SURPLUS_FEED_IN_CONTROL (0x41): not on E 3.0

- **Payload:** `[1/0]`. **Read-back:** STATE byte 133 on A/D.
- **E 3.0 firmware has neither the BLE handler (`[BLE] Set val = %d, full_en = %d.`) nor the MQTT
  counterpart.** The E3 view hides the row (`showSurplusFeedIn={false}`).
- [C] `src/components/widgets/TogglesWidget.tsx`.

---

### 3.14 BATTERY_MODULES_STATE (0x42): not on E 3.0

- **Request:** `[0x01]`. The UI polls it every 5 s.
- **Response:**
  - Header of 7 bytes. Byte 0 = reported module count; bytes 1–6 are unknown.
  - Then N entries of 5 bytes each: `soc u16 /10 %`, `status u8` (0 idle/running, 1 charging,
    2 discharging), `temp u16 /10 °C`.
  - Parse `min(reported, floor((len - 7) / 5))` entries. Venus D with 7 packs reports 7 but sends
    only 6 entries.
- **E 3.0 has no multi-module BMS report.** It scales via parallel units, not internal packs. Not
  shown in the E3 view.
- [C] `src/lib/payloads/BatteryModulesStatePayload.ts`.

---

### 3.15 BLUETOOTH_CONTROL (0x53)

- **Payload:** `[0x0A, enabled]`, where `0x0A` is the "set" subcommand. Example (on):
  `73 07 23 53 0A 01 0F`.
- **Read-back:** STATE byte 120 on E3 (**HW**: "Bluetooth on" read as 1).
- [M] also has a **get** form `[0x0B]`, with response `[subcmd, status]`.
- **⚠ Semantic conflict:** [M] calls this "BLE Lock" and labels `[0x0A, 0x01]` "Enable BLE Lock".
  [C] treats 1 as "Bluetooth enabled" and 0 as off. [C]'s reading is supported by the E3 HW
  capture (value 1 while connected over BLE). Treat **0 as "turn BLE off"**.
- **Guard:** turning BLE off shows a confirm dialog. The command is sent over the very link it cuts,
  and recovery needs a power cycle, which re-enables BLE for 10 minutes. Turning it on needs no
  confirmation.
- [C] `src/lib/payloads/BluetoothControlPayload.ts`, `TogglesWidget.tsx`.

---

### 3.16 DEPTH_OF_DISCHARGE_CONTROL (0x54)

- **Payload:** `[percent u8]`. Example (88 %): `73 06 23 54 58 5A`.
- The value is the usable depth. Reserve = 100 − DoD.
- **E 3.0 valid values: 0, or 30..88.** The setter (`0x0800673c`) rejects anything else; the same
  bounds appear in the local-API and MQTT handlers (**FW**).

  | Model | Valid DoD |
  |---|---|
  | Venus A | 30..88 |
  | Venus E v1/v2 | 0 or 30..90 (Control 156+) |
  | Venus D | 30..88 (unconfirmed default) |

- **Read-back:** STATE byte 121 on E3 (**HW**: 88 read back as 88).
- **UI:**
  - Slider from min to max (E3: 30..88), step 1. It sends on release and calls `pollState()`.
  - Busy until STATE equals the target, or 7.5 s, after which it reverts to the server value.
  - Label: "{100-DoD}% Reserved for Emergency Power". If the STATE field is absent, the widget
    shows "Not supported".
- [C] `src/lib/payloads/DepthOfDischargeControlPayload.ts`, `DepthOfDischargeWidget.tsx`.
- **Opcode clash with OTA:** the OTA activation also uses opcode 0x54, but inside an **OTA frame**
  (`73 00 06 54 10 31`, no 0x23 marker). The framing disambiguates the two.

---

### 3.17 LED_CONTROL (0x59)

- **Payload:** `[1/0]`. Example (on): `73 06 23 59 01 0E`.
- **Read-back:** STATE byte 124 on E3 (**HW**: LED on read as 1).
- The switch is disabled if the STATE field is absent.
- [C] `src/lib/payloads/LedControlPayload.ts`, `TogglesWidget.tsx`.

---

### 3.18 Commands seen in [M] but not in [C] (E v1/v2 line; do **not** use on E3 without verification)

| CMD | [M] label | [M] payload |
|---|---|---|
| 0x02 | Set server type | – |
| 0x05 | URL broker config | – |
| 0x08 | WiFi info | – |
| 0x0C | Dev mode / system reset | `[0A 0B 0C x]` |
| 0x0D | Developer mode info | – |
| 0x0E | Auto mode change | `[0/1]` |
| 0x10 | Read config | – |
| 0x13 | BLE event log | vendor CAP: `73 08 23 13 0A 0B 0C 46` |
| 0x14 | BMS data | – |
| 0x1C | HM event log | – |
| 0x1F | Upgrade mode | `[0A 0B 0C]` |
| 0x20 | Parallel machine | `[0A 0B 0C 0/1/2]` |
| 0x21 | P1 meter IP | – |
| 0x22 | CT timing profile ("Report Interval Setting") | 0..2 |
| 0x23 | Generator | – |
| 0x24 | Network info | – |
| 0x27 | Power array | – |
| 0x51 | VID / GID / XID reads | – |

[M] also labels **0x1A "HM Summary"** and **0x1D "System Restart"**, which conflicts with [C]'s
CT_READINGS and PHASE_AUTODETECTION. See §6.

---

## 4. How the [C] UI uses all of this on Venus E 3.0

Source: [C] `src/components/views/VenusEView.tsx`, `src/App.tsx`, the widgets in
`src/components/widgets/`, and `src/contexts/BLEContext.ts` (`useVenusData`, which subscribes by
CMD and parses with the registry). Parse errors are caught and logged; the last good value is kept.

### 4.1 Widgets shown on E 3.0, by group

| Group | Widget (props) | Commands |
|---|---|---|
| Overview | `StateWidget` | 0x03 |
| Overview | `DeviceInfoWidget showMppt={false}` | 0x04 |
| Power | `TogglesWidget showSurplusFeedIn={false}`: backup, LED, Bluetooth | 0x0F, 0x59, 0x53 |
| Power | `WorkModeWidget scheduleItemMaxPower={2500} scheduleItemUPSSupported` | 0x09, 0x0A, 0x03 |
| Power | `PowerLimitsWidget chargeOptions=[800,1200,1500,2000,2500] powerClassOptions=[600,800,2500] showDischargeLimit={false}` | 0x16, 0x15 |
| Power | `PeakShavingWidget` | 0x29 |
| Power | `SelfControlPowerOffsetWidget` | 0x55 |
| Battery | `DepthOfDischargeWidget min=30 max=88` | 0x54 |
| Meter | `CTWidget` (type select shown) | 0x18, 0x19, 0x1A, 0x1D |
| System | `LocalApiWidget` | 0x28 |
| System | `SetTimeWidget` | 0x0B |
| System | `FactoryResetWidget` | 0x06 |
| System | `OtaWidget` | OTA |

**Not shown on E3:** `BatteryModulesStateWidget` (0x42), the surplus feed-in toggle (0x41), the
free discharge limit (0x17), the economy mode button, and PV/MPPT tiles. `StateWidget` hides PV by
itself when no MPPT channel is enabled or above 0 W.

### 4.2 StateWidget (E 3.0)

Displays:

- InverterState chip.
- SoC and remaining energy (kWh).
- BatteryPower and GridPower (only if defined; E3 has both).
- AC output power and backup load.
- Energy in/out for today, this month and lifetime (Wh → kWh with 2 decimals).

### 4.3 Read-after-write pattern (all set widgets)

1. Send the command.
2. Immediately call `pollState()`, or after 1.5 s for a global mode change.
3. Keep a "busy/pending" state until the STATE value equals the target, or until the timeout
   (7.5 s typical) expires, then fall back to the device value.

**Exceptions:**

| Write | Behaviour |
|---|---|
| Schedule slot (0x09, 10 bytes) | Re-fetch **0x0A** after 1.5 s; busy up to 10 s. |
| Power class (0x15), peak shaving (0x29) | Not readable: fire-and-forget. |
| Local API, self-control offset | Hold the applied value for 2 s, then adopt the device value (which may be clamped). |
| Factory reset | Disconnect after 1 s. |

### 4.4 WorkModeWidget details

- **Global mode buttons:** self-consumption / manual (plus economy on E v1/v2).
- **Schedule section:**
  - Lists non-empty slots 0..8.
  - "Add" takes the first empty slot with index < 9, up to 9 regular slots.
  - New draft defaults: Charge, 00:00–06:00, every day, enabled, `power = clamp(500, min, max)`.
  - Per-slot action select: Charge / Discharge / Self-consumption. The power field is hidden for
    self-consumption.
  - Validation: power must be in [min, max] unless the action is self-consumption. There is **no
    validation of the times**.
  - Each slot has its own Save button, active only when the slot is dirty and valid.
- **UPS slot (index 9):**
  - Rendered separately with only an enable switch and a power field.
  - Saved with a forced 00:00–23:59, every day.
  - While UPS is enabled, the regular slots are disabled in the UI.
  - Info text: "charges with the given power as soon as grid is available; overrides other slots;
    requires Backup Power enabled".
- Schedule editing is disabled unless the global mode is MANUAL.

### 4.5 Guards and confirmations summary

| Action | Guard |
|---|---|
| Bluetooth off (0x53) | Confirm dialog. Extra warning when connected through the ESP32 bridge. |
| Factory reset (0x06) | Confirm dialog per type. |
| OTA | Always a confirm dialog. It adds a model-mismatch warning when the file's model ≠ the connected model (warning only, **not a block**). The component chip is highlighted for MPPT / Micro images. |
| Everything else | No confirmation. |

---

## 5. OTA firmware update

Sources:

- [C] `src/lib/ota/OtaManager.ts`, `OtaFrameCodec.ts`, `OtaTimings.ts`, `FirmwareAnalysis.ts`,
  `FirmwareArchive.ts`
- [C] `src/components/widgets/OtaWidget.tsx`, `ArchiveDialog.tsx`
- [C] `OTA_IMPLEMENTATION.md`, `tests/ota-acks.test.mjs`
- [M] `js/ble-protocol.js` (`sendOTAActivate`, `sendFirmwareSize`, `performOTAUpdate`)
- [M] `ota_sequence_annotated.txt` (CAP)

**Status on E 3.0:** EMS, BMS and VNS/Micro flashes are reported **confirmed on real hardware on a
Venus D and a Venus E 3.0** ([C] `CHANGELOG.md` v1.3.8, README "What's new"). MPPT is unverified,
but irrelevant on E3, which has no MPPT.

In this repository: `driver/marstek-venus/.../ota/` (`OtaTransfer` follows [C] `OtaManager.run`
step for step; keep the two in step) and `capability/VenusFirmwareUpdate.kt`.

### 5.1 Pre-flight analysis of the firmware file

**Checksum.** Ones' complement of the 32-bit sum of all bytes:

```
sum = Σ bytes (mod 2^32)
checksum = (~sum) & 0xFFFFFFFF
```

**Component and OTA type flag**, from the **last two bytes** of the image (`detectFirmwareComponentType`):

| Trailer (last 2 bytes) | Component | OTA type flag |
|---|---|---|
| `44 44` | Micro/Inverter (VNS) | 0x04 |
| `33 33` | BMS | 0x03 |
| `22 22` | MPPT | 0x02 |
| `FF FF` | Control/EMS | 0x00 |
| other | Unknown | default 0x00 |

**Device-side validation** (`BLE_Cmd_OTA_Validate`, run at finalize). An image is accepted when
one of these holds, where "magic" is the image's last 2 bytes:

- `type == 0` and the device-side model check passes and magic is `0x0000` or `0xFFFF`.
- `type == 2` and magic is `0x2222`.
- `type == 3` and magic is `0x3333`.
- `type == 4` and magic is `0x4444`.

The E3 validator at `0x0802c7a4` (Control 150) has the same 4-way table.

**Model of the image** (`detectFirmwareTargetModel`):

1. Search the image for the ASCII tags `VNSA`, `VNSD`, `VNSE` and `MST_ACCP`.
2. The **lowest-offset** hit wins. Control images also contain a cross-model family table near the
   end, so several tags can be present; the image's own tag (~0x18xx) comes first. E3 Control
   images carry `VNSEE3-0`.
3. If no tag is found, fall back to the filename: `vnsa`/`va_inv` → A, `vnsd`/`vd_inv` → D,
   `vnse` → E 3.0, `ac_app`/`hmg-50`/`hmg_50` → E v1/v2.

One early E3 BMS image (bms v106) has no tag and is recognised only by filename.

**Model of the connected device:** from the BLE name (§1.5).

**⚠ Important.** The **device-side** model check on E3 (`0x08004624`) is
`strstr("VNSEE3-0", <RAM string>)`. It does **not** inspect the uploaded image. The **client-side
model check is the only real guard** against flashing another model's EMS image. [C] only warns;
**clients should block on mismatch** (Venus Local does).

### 5.2 Frame codec (OTA frames, §2.3)

```
buildOtaFrame(cmd, p)  = 73 | LEN_HI LEN_LO (=5+p.size) | cmd | p | XOR(all prev)
buildTransitionHm(cmd, p) = 73 | LEN_HI LEN_LO (=6+p.size) | 23 | cmd | p | XOR
```

| Step | Direction | Frame / payload |
|---|---|---|
| Activate, part 1 | → | OTA frame cmd `0x54`, payload `[0x10]` = `73 00 06 54 10 31` (CAP). No ACK awaited. |
| Activate, part 2 | → | Transition-HM cmd `0x10`, payload `[0xAA]` = `73 00 07 23 10 AA ED` (CAP) |
| Activate ACK | ← | Transition-HM cmd **`0x00`**, payload **`[0x01, 0xAA]`** = `73 00 08 23 00 01 AA F3` (CAP). Any other payload means rejected. |
| Discover | → | OTA cmd `0x3A`, payload `[0x10, 0xD7, 0x00, typeFlag, 0xAA, 0xBB]`. CAP with type 3 (BMS): `73 00 0B 3A 10 D7 00 03 AA BB 97`. EMS: `73 00 0B 3A 10 D7 00 00 AA BB 94`. |
| Discover ACK | ← | OTA cmd `0x3A`, payload, 7 bytes: `[0x00][u32 resumeOffset][status][0xAA]`. Requires direction `0x00`, resumeOffset **== 0**, status `0x01`, last byte `0xAA`. CAP: `73 00 0C 3A 00 00 00 00 00 01 AA EE`. |
| Size | → | OTA cmd `0x50`, payload, 9 bytes: `[0x10][u32 LE size][u32 LE checksum]`. CAP: `73 00 0E 50 10 00 20 01 00 1B A6 92 FF CC` (size 0x00012000 = 73,728 B, checksum 0xFF92A61B). |
| Size ACK | ← | OTA cmd `0x50`, payload, 9 bytes: `[0x00][size][checksum]`. **Both values must equal what was sent.** CAP: `73 00 0E 50 00 00 20 01 00 1B A6 92 FF DC`. |
| Chunk | → | OTA cmd `0x51`, payload, **133 bytes**: `[0x10][u32 LE offset][128 data bytes]`. Frame length 138 (`73 00 8A 51 10 …`). The final chunk is **zero-padded** to 128; the size field still carries the real file length. |
| Chunk ACK | ← | OTA cmd `0x51`, payload, 5 bytes: `[0x00][u32 LE offset]`, e.g. `73 00 0A 51 00 00 00 00 00 28`. |
| Finalize | → | OTA cmd `0x52`, payload `[0x10]` = `73 00 06 52 10 37` |
| Finalize ACK | ← | OTA cmd `0x52`, payload `[0x00, status]`. Status `0x01` = accepted; anything else = rejected (CRC mismatch or component signature failure; not distinguishable). |

The CAP annotation file mis-reads the size and checksum ("0x00200100", "0x001ba692ff"). The
correct values are the ones given in the table above.

Direction byte: `0x10` = host → device, `0x00` = device → host. [C] `requirePayload` checks for an
exact payload length **and** `payload[0] == 0x00`.

[M]'s helper `buildSizeFrame` builds an 8-byte payload with no `0x10`. That helper is stale and
unused: [M]'s real `sendFirmwareSize` uses the 9-byte form, which matches the CAP.

### 5.3 Sequence and timing ([C] `OtaManager.run`)

1. **Suspend the STATE poll** (`suspendPolling`). [M] also blocks all other commands while OTA is
   in progress. All OTA writes are **Write Without Response** through the same 25 ms TX mutex.
2. **Activate:**
   1. Write the `0x54` frame.
   2. Wait 100 ms.
   3. Exchange the transition `0x10 [AA]` frame, expecting the `0x00` ACK within **3 s**.
3. Wait **1500 ms** for the mode switch.
4. **Discover:** exchange `0x3A` with the type flag; the ACK timeout is **2 s**. Up to **3
   attempts**, 1 s apart. Retry only on timeout; a NAK or bad payload aborts.
5. **Size:** exchange `0x50`; ACK timeout **5 s**.
6. **Chunks (stop-and-wait):**
   - For each 128-byte slice at `offset = 0, 128, 256, …`, exchange `0x51` with a **1.5 s** ACK
     timeout.
   - Up to **3 attempts** per chunk with a 100 ms pause between them. Retry on timeout only.
   - **ACK offset handling:**
     - `ackOffset < offset`: a stale ACK for an earlier chunk. Ignore it and keep waiting.
     - `ackOffset > offset`, or any other mismatch: error.
     - `ackOffset == offset`: accept.
   - Total chunks = `ceil(size / 128)`.
7. **Finalize:** exchange `0x52`; ACK timeout **3 s**. Status must be 0x01.
8. **Always** (success or failure): clear the reassembly buffer and resume polling.
9. The device restarts. "Transfer accepted by controller; installed version must be checked after
   reconnecting" (DEVICE_INFO `dev_ver` / `bms_ver` / `inv_ver`).
10. There is no resume: a failed run restarts from scratch. Discovery insists on resume offset 0.

**Exchange semantics** (`OtaManager.exchange`):

- Subscribe to complete frames **before** writing, so a fast reply is not lost.
- Complete only when **both** the write has resolved **and** a matching ACK has arrived. The ACK
  may arrive before the write promise resolves.
- Match on `decoded.cmd == expectedCmd`, checksum valid, and frame type ≠ normalHM. Unrelated or
  invalid frames never consume the waiter.
- The timer started at write time covers both the write and the ACK.

**Bridge timings** (ESP32 relay over Wi-Fi; not needed for direct BLE):

| Step | Timeout / attempts |
|---|---|
| Activate | 8 s |
| Discover | 6 s × 4 attempts |
| Size | 12 s |
| Chunk | 5 s × 5 attempts |
| Finalize | 10 s |

Source: [C] `OtaTimings.ts`.

**Decoding incoming OTA-era frames** (`decodeIncomingFrame`):

- **normalHM** if `b[2] == 0x23 && b[1] == b.size`.
- Else **transitionHM** if `b[3] == 0x23`.
- Else **OTA**.
- The declared length must equal the frame size.

### 5.4 Firmware archive (optional source of images)

- **Index URL:** `https://raw.githubusercontent.com/sphings79/marstek-firmware-archiv/main/index.json`
  (fetched with no-cache). Repository: `https://github.com/sphings79/marstek-firmware-archiv`.
- **Index shape:**

  ```json
  { "devices": { "<code>": { "model": "...", "firmwares": [ ArchiveFirmware ] } } }
  ```

  Each `ArchiveFirmware` has these fields:

  | Field | Type / meaning |
  |---|---|
  | `type` | `"Control"`, `"BMS"` or `"Micro"` |
  | `version` | string |
  | `display` | string |
  | `beta` | bool |
  | `file` | repository-relative path |
  | `size` | number or null |
  | `sha256` | hex string or null |
  | `date` | string or null |
  | `noteEN` / `noteDE` | release notes |

- **Device codes:** Venus A → `VNSA-0`, Venus D → `VNSD-0`, **Venus E 3.0 → `VNSE3-0`**. E v1/v2 is
  not in the archive mapping (and has no BLE OTA).
- **Download URL:** `https://raw.githubusercontent.com/sphings79/marstek-firmware-archiv/main/` +
  the `file` path, with each `/`-separated segment URI-encoded.
- **Verification:** the size must match `size` if non-null, and the SHA-256 must match `sha256`
  (case-insensitive) if non-null.
- The downloaded image then goes through the same analysis as a user-picked file.
- **Installed-version keys** in DEVICE_INFO: Control → `dev_ver`, BMS → `bms_ver`, Micro →
  `inv_ver`.

### 5.5 OTA model support

| Model | BLE OTA |
|---|---|
| Venus A | ✔ (same validator, FW) |
| Venus D | ✔ HW |
| **Venus E 3.0** | ✔ HW |
| Venus E v1/v2 | **No BLE OTA** (0x52 / 0x3A absent; 0x10 / 0x1B only update the FC41D radio module). Not offered. |

---

## 6. Known gaps, unknowns, FIXMEs, conflicts

### E 3.0-specific

1. **README inconsistency.** The [C] README's supported-devices table says E 3.0 is "Supported, but
   not yet tested on real hardware". The same README and CHANGELOG v1.3.8 say E3 is confirmed
   working (state, control, CT, OTA). Treat individual features as tagged in §3.
2. **Discharge limit 0x17 does not stick on E3** (HW). Use power class 0x15 (600 / 800 / 2500)
   instead. The power class is **not readable**; STATE byte 74 reflects its effect.
3. **Peak shaving** exists only from Control 150 on E3; older EMS (e.g. 147/148) is unverified. Its
   state is not readable.
4. **Factory reset type semantics** (1 vs 2) contradict between [C] and [M], and are unverified on
   E3. Gate behind strong confirmation, or omit.
5. **Assumed shared, not verified on E3:**
   - 0x0A schedule read layout and 0x09 slot write layout.
   - UPS slot 9 support.
   - CT readings (0x1A) and phase detection (0x1D) layouts.
   - Backup power and LED command effect. The read-back offsets are HW-confirmed; the setters are
     FW-present.
6. **Unknown STATE bytes on E3:** 102–104, 107–111, 114–115, 118–119, and 125+. EMS 150 adds a 6-byte
   trailing block of unknown content. There is no "grid connected" flag (FIXME in
   `StatePayload.ts`).
7. **OTA:** no resume support. The device-side model check ignores image contents, so do the
   client-side check and block on mismatch.

### General (from source FIXMEs and comments)

- `PHASE` value 0x04 is unknown ("FIXME What is 0x04?", `VenusConst.ts`).
- `MonthlyEnergyIn` uses a different scale (×1) from the other counters (×10). Unexplained.
- The device's time reference is unknown. The FIXME asks "how does the thing even know the time?".
  The clock cannot be read back via [C] commands.
- `RemainingEnergy` may include capacity below the DoD floor (code comment).
- The DEVICE_INFO / 0x0A request right after connect is usually dropped, hence the retry loops.
- **0x1A / 0x1D conflict.** [M] labels them "HM Summary" and "System Restart" (no payload) for the
  E v1/v2 line. [C] uses them as CT readings / phase detection with payload `[0A 0B 0C]`. Do not
  send 0x1D without that payload, and be aware it may restart some firmware.
- **0x53 semantics.** [M] calls it "BLE Lock" (1 = locked). [C] calls it "Bluetooth enabled"
  (1 = on); E3 HW evidence supports [C].
- The 12 trailing ASCII bytes of 0x18 are the meter MAC per [M]. [C] always sends `"0"×12`; the
  effect for MAC-paired meters is unknown.
- **0x0A and 0x03 request payload differences:** [C] sends `[0x01]` for 0x0A and nothing for 0x03.
  [M] sends nothing for 0x0A, and the vendor app sends `[0x01]` for 0x03. All work.
- **Set-command responses** are not parsed or used by [C]. The formats from [M] are E v1/v2 only.
- **CT type values 0x01 / 0x05 / 0x06 naming** differs slightly between [C] and [M] (§3.9).

### Explicitly untested statements in the sources

- [C] `OTA_IMPLEMENTATION.md`: "Not yet live-tested". This was written before the later HW
  confirmations in CHANGELOG v1.3.8.
- [C] `FirmwareAnalysis.ts`: the type-flag mapping is "NOT YET CONFIRMED by an actual successful
  flash". This was later superseded by HW reports for EMS / BMS / VNS.
- [C] `VenusE12View.tsx`: the whole E v1/v2 view is "NOT TESTED ON REAL HARDWARE".
- [C] `VenusDView.tsx` / `VENUS_D_SUPPORT.md`: Venus D command layouts other than STATE /
  DEVICE_INFO were inferred, not read from decompiled firmware.

---

## 7. Attribution

This document describes the protocol in its own words, from reading these open-source projects and
from observing the hardware:

- **[marstek-ble-control](https://github.com/sphings79/marstek-ble-control)**, Apache License 2.0. A fork of
  [Hypfer/venuscontrol](https://github.com/Hypfer/venuscontrol), continued by sphings79 (Venus D /
  E 3.0 support, OTA). It also credits rweijnen/marstek-firmware-archive and
  rweijnen/marstek-venus-monitor.
- **[marstek-venus-monitor](https://github.com/rweijnen/marstek-venus-monitor)** (rweijnen), MIT
  License, "Copyright (c) 2025 Marstek Venus E Monitor Contributors".
- The firmware image archive referenced in §5.4 is
  [sphings79/marstek-firmware-archiv](https://github.com/sphings79/marstek-firmware-archiv).

Code or substantial text taken from either project keeps its license notice (Apache-2.0: the
license text plus a statement of changes; MIT: the copyright notice); see
[THIRD_PARTY_NOTICES.md](../THIRD_PARTY_NOTICES.md). "Marstek" and "Venus" are trademarks of their owner. These projects
are unofficial and not affiliated with Marstek.

---

## 8. Hardware findings (Venus E 3.0, Control 148)

- **Suspected: an open Bluetooth link degrades Wi-Fi.** Once, with a link open, the local UDP API
  answered 0 of 6 requests and recovered to 11 of 12 about two minutes after the link closed. Long
  Bluetooth sessions also preceded a full Wi-Fi drop. But the API also dropped
  with no Bluetooth link at all, so this is a correlation, not a confirmed cause. Clients should
  still keep Bluetooth links short rather than hold one "just in case".
- **One Bluetooth client at a time.** While the vendor app was connected, other clients got no answer.
- **Writes must be Write Without Response.** Characteristics FF01/FF02/FF06 all report properties
  `0x14` (write-no-response + notify). Acknowledged writes are accepted by Android but ignored.
- **STATE request:** the battery answered `73 06 23 03 01 54` (vendor form with a `0x01` argument).
- **UPS is slot 9** (see §3.3.3).
- **A DoD change makes firmware 148 fetch `backup-configs` from the cloud** and retry until it gets
  an answer (see [server/README.md](../server/README.md)).
- **Wait for the acknowledgement between 0x09 writes.** Mode select (`09 01`) followed 27 ms later
  by a slot write (`09 01 09 …`) got one acknowledgement, and the slot write was silently dropped.
  Awaiting each `73 06 23 09 01` acknowledgement before the next write fixes it.
- **Verified writes:** schedule slot add/edit/delete (read back via 0x0A), mode Manual/UPS, UPS
  power, backup output (`0x0F 00/01`, backup load dropped to 0 W and returned), three-phase
  (`0x19 00/01`), meter type (`0x18`, type byte + 12 ASCII `0`).
- **Passive mode does not end by itself.** After `cd_time` of the Open API `ES.SetMode` Passive
  runs out, the battery stays in Passive at 0 W; it doesn't return to its previous mode. Clients
  must switch back themselves. Passive power had no effect while the grid input was unplugged.
- **Changing the meter type mid-run silently stops passive power.** The battery keeps reporting
  Passive but moves 0 W; re-sending `ES.SetMode` Passive with the remaining time resumes it.
- **Lost frames happen.** A three-phase write (`0x19`) once got no acknowledgement and wasn't
  applied; a resend after the read-back timeout went through.
- **Power class (`0x15`) is ignored on Control 148.** `15 58 02` (600 W) got no acknowledgement and
  the discharge limit stayed at 800 W, while other commands on the same link were answered. The app
  offers it from firmware 150 only.
- **Command pile-ups lock up and reboot the battery.** In an 11-minute session of normal
  use, the battery went silent three times for 1–2.5 minutes and fully restarted once (Bluetooth, Wi-Fi
  and LEDs off, back about 5–7 s later). Before each lockup, commands had been sent back to back: four
  within 150 ms, a STATE poll 27 ms after every write, or a schedule-slot write while a 0x0A read was
  still unanswered. Twice the last frame was a disable of UPS slot 9, once followed by a resend of that
  write. Clients must send one command at a time, wait for its reply or a timeout, leave a gap
  (300 ms works) and never resend writes blindly.
- **WIFI_INFO (0x08) is harmful on Control 148.** It was answered once out of 15 requests. Afterwards
  the battery often ignored the next commands for about 3 s, and once the link dropped. Don't send it
  routinely.
- **Unsolicited 0x50 frame after a restart.** About 30 s after the battery came back from a lockup, it
  sent `73 1d 23 50` with ASCII `a1B2c3D4e5F6g7H8i9J0k1L2`: the battery's MQTT topic id ([mqtt-protocol.md](mqtt-protocol.md)).
- **SET_TIME (0x0B) went unanswered once**, and the link dropped 30 s later.
- **`backup-configs` retries are not the cause of the reboots.** Lockups were often preceded by
  bursts of `backup-configs` requests. The vendor cloud's reply is `200 OK` with an empty body; with
  that reply replayed the battery still retried and still rebooted. The bursts follow the same user actions as the
  lockups (UPS, backup and LED changes) and appear to be a side effect.
- **Lockups follow UPS slot 9 writes and backup output (0x0F) toggles (unconfirmed).** Six of seven
  lockups came within ~70 s of a slot 9 enable or disable, and two followed a 0x0F on/off pair. Many
  identical writes did not cause one. The slot 9 encoding used matches the vendor app's. Untested:
  whether the same actions from another client lock the battery up as well.
- **No reboots with a Bluetooth-only client.** The same UPS and backup toggles from a browser client
  (Bluetooth only) caused no network drop, and the battery's Wi-Fi API kept answering the
  home server throughout. With a client that also polled Wi-Fi during Bluetooth sessions, the Wi-Fi
  API stopped answering and the battery rebooted. Clients should stay off Wi-Fi while a Bluetooth
  link is open.
- **Firmware 148 restores its cloud configuration backup.** `backup-configs?latest=true`
  returns the backup the vendor app uploads (`time=…;wm=…;nm=0..9,bt=,et=,wk=,vv=,as=;bl=;up=;ap=;po=;`
  `sv=;mc=;md=;ws=;wp=;dv=;ht=;ty=;bu=`). Served one, the battery stopped retrying, and switched from
  Manual to UPS as the backup said. An empty reply (what the vendor cloud sends a device without a
  backup) or a bare `"code":0` makes it retry every 12 s, and those bursts preceded the lockups.


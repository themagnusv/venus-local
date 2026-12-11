# Marstek Venus MQTT protocol (focus: Venus E 3.0)

How the battery talks to its MQTT broker (the vendor cloud, or `venus-local-mqtt` here) and what the
status answer means.

Sources: field names and command numbers from [tomquist/hm2mqtt](https://github.com/tomquist/hm2mqtt)
(`docs/venus.md`, `src/device/venus.ts`); everything marked **HW** was checked on the test unit
(Venus E 3.0, Control 148, BMS 114, inverter 117) against the Open API and the hub's samples.

## Topics

| Direction | Topic |
|---|---|
| Request (app → battery) | `marstek_energy/VNSE3-0/App/<id>/ctrl` |
| Answer (battery → app) | `marstek_energy/VNSE3-0/device/<id>/ctrl` |

`<id>` is per battery; the server learns it when the battery connects and keeps it in
`data/mqtt-batteries.txt`. It is also the ASCII in the unsolicited Bluetooth `0x50` frame the
battery sends after a restart ([ble-protocol.md](ble-protocol.md) §8), so a phone can learn it during setup.
Older firmware uses `hame_energy/` instead of `marstek_energy/`.
Payloads are plain text `cd=<n>,key=value,...`.

On connect the battery publishes `cd=01` on its own request topic. The broker echoes it back and the
battery ignores the echo, so the server sends its own `cd=01` a second later and then every
`MQTT_POLL_SECONDS` (15 s by default).

## cd=01: status

Request `cd=01`; answer `cd=1,<76 pairs>` within a second (Control 148). Older firmware leaves out
the leading `cd=1`. Parser: `driver/.../mqtt/MqttStatus.kt`, fixtures in
`driver/marstek-venus/src/test/resources/mqtt/`.

Energy counters are in units of 10 Wh. Powers are in W.

| Key | Meaning | Check |
|---|---|---|
| `tot_i` / `tot_o` | total charged / discharged (10 Wh) | **HW** `tot_i=877` ↔ Open API 8772 Wh |
| `ele_d` / `ele_m` | charged today / this month (10 Wh) | |
| `grd_d` / `grd_m` | discharged today / this month (10 Wh) | stayed 0 through a 2.5 h backup discharge: the socket isn't counted |
| `inc_d` / `inc_m` / `inc_a` | income day / month / total (0.001 €) | cloud feature, 0 |
| `grd_f` | load on the backup socket (VA) | **HW** ≈ Open API `backup_w` |
| `grd_o` | AC power on the grid side, − charging, + discharging | **HW** `-1067` = Open API `grid_w` |
| `grd_t` | inverter state: 0 sleep, 1 standby, 2 charging, 3 discharging, 4 backup (off-grid), 5 OTA, 6 bypass | **HW** 6 when full on mains, 4 during the outage, 2 charging |
| `gct_s` | meter link: 0 none, 1 connected, 2 weak | 0 (no meter) |
| `cel_s` | battery: 1 idle, 2 charging, 3 discharging | **HW** |
| `cel_p` | stored energy (10 Wh) | **HW** 512 at 100 % on a 5.12 kWh unit |
| `cel_c` | SOC (%) | **HW** = Open API |
| `err_t` / `err_a` | fault / warning code | 800 / 1 all day on this unit, meaning unknown |
| `dev_n` | Control (EMS) firmware | **HW** 148 |
| `grd_y` | grid code (0 auto, 1 EN50549, 2 NL, 3 DE, 4 AT, 5 UK, 6 ES, 7 PL, 8 IT, 9 CN) | 0 |
| `wor_m` | work mode: 0 self-consumption, 1 manual, 2 trading, 5 AI | **HW** 1 = Open API `Manual` |
| `tim_0`..`tim_9` | schedule slots `sh\|sm\|eh\|em\|days\|power\|enabled`, same fields and sign rules as Bluetooth 0x0A; slot 9 is UPS | **HW** `tim_9=0\|0\|23\|59\|127\|-2200\|1` = UPS on, 2200 W |
| `cts_m` | switch mode by meter signal | 0 |
| `bac_u` | backup output on | 1 |
| `tra_a` / `tra_i` / `tra_o` | trading-mode region and prices | cloud feature |
| `htt_p` | HTTP server type | 0 |
| `prc_c` / `prc_d` | regional charge / discharge price | cloud feature |
| `wif_s` | Wi-Fi signal, RSSI without the sign | **HW** 31 ↔ Open API −31 dBm |
| `set_v` | power class code (not watts) | 1 |
| `mcp_w` / `mdp_w` | max charge / discharge power | 2500 / 800 |
| `ct_t` | meter type (E 3.0 code space, same as `cd=18 meter=`) | 4 |
| `phase_t` | phase of the unit (0 unknown, 1-3 A-C, 4 not detected) | 0 |
| `dchrg_t` | single / three-phase supply | 0 |
| `bms_v` / `inv_v` | BMS / inverter firmware | **HW** 114 / 117 |
| `fc_v` | Wi-Fi module version | **HW** 202512040647 |
| `wifi_n` | Wi-Fi network name | **HW** |
| `dod` | depth of discharge (%) | 88; hm2mqtt says 88 is sent as 0 on other models, not on the E 3.0 148 |
| `led` | status LED on | 1 |
| `api` / `port` | local API on / port | **HW** 1 / 30000 |
| `ble` | Bluetooth state | moved between 1, 2 and 3 during the day; not the on/off setting, likely connection state; unconfirmed |
| `bp` | battery power measured at the battery, **+ charging**, − discharging | **HW** +1023 while the grid side drew 1067; −21 idle in bypass |
| `rp` | calculated battery power | equal to `bp` on every answer seen |
| `gp` | `grd_o − grd_f`: grid draw including the socket's pass-through load in bypass | **HW** −1067 − 101 = −1168 |
| `vp` | inverter AC power: `grd_o` on mains, `grd_f` off-grid | **HW** |
| `ei` | protection flags (inverter) | `0` on grid, `80` running the backup socket off-grid, `1200000080` for the minute the output was cut off-grid when a load started (a protection trip, red light on the unit). The hub keeps every change as an event; anything but `0`/`80` is a protection trip |
| `eb` | protection flags (battery side, by the name) | `0` so far; kept like `ei` |
| `seq_s`, `ctrl_r`, `par`, `gen`, `shelly_p`, `c_ratio`, `udp`, `net`, `id`, `lk`, `bl`, `bl_p`, `as`, `lf` | partly known (see hm2mqtt); not used | constant so far |

Not sent by the E 3.0 on 148: `fu` (surplus feed-in), `peak_status` / `peak_power`, `pv1`..`pv4`,
`pack`, `mppt`.

The Open API's `bat_power` (and the hub's `battery_w`) is derived from grid and backup power, so it
includes inverter losses: 992 W there vs. `bp` 1023 W at the same moment while charging.

### Firmware 151

Not captured: the test unit runs 148 on the local broker. Whether 151 answers the same way is
unknown.

## Commands

Numbers from hm2mqtt. Results on the test unit (Control 148), sent one at a time from
the broker right after a poll answer, read back from the next `cd=1`, every change reverted.

| cd | Purpose | Payload | Answer on 148 | Result |
|---|---|---|---|---|
| 2 | work mode | `cd=2,md=0` / `md=1` (2 trading, `md=5,nl=1` AI) | `cd=2,md=<n>` | ✅ incl. AI (`wor_m=5`); UPS slot kept |
| 3 | schedule slot | `cd=3,md=1,nm=<slot>,bt=HH:MM,et=HH:MM,wk=<mask>,vv=<power>,as=<0/1>` | `cd=3,md=1` | ✅ `tim_<slot>` reads back exactly, slot 9 (UPS) included: off stops the charging, power change stored; times must be zero-padded |
| 4 | device time | `cd=4,yy=2026,mm=11,rr=22,hh=0,mn=40` (month 1-12) | `cd=4,2026-11-22 0:40:0` | ✅ |
| 10 | Wi-Fi module version | `cd=10` | `wifi_v=202512040647` | ✅ read |
| 11 | backup output | `cd=11,bc=0` / `bc=1` | `cd=11,ret=1` | ✅ `bac_u` follows; the socket goes dead while off |
| 14 | BMS details | `cd=14` | `cd=14,b_ver=114,...,b_vo1..16=<mV>` | ✅ read (see below) |
| 15 | power class | `cd=15,vs=<W>` | `cd=15,ret=1` / `ret=0` | ✅ 800 → 2500 (`set_v=0`, `mdp_w=2500`) → 800; 600 refused (`ret=0`); Bluetooth 0x15 is ignored on 148 |
| 16 | max charge power | `cd=16,cp=<W>` | `cd=16,ret=1` | ✅ `mcp_w` 2500 → 2000 → 2500 |
| 26 | network info | `cd=26` | `cd=26,dev_net_info:ip:...,gate:...,mask:...,dns:...` | ✅ read |
| 30 | local API | `cd=30,api=0/1,port=<n>` | `cd=30,ret=<on>,port=<n>` | ✅ off, on, port 30001 and back |
| 43 | surplus feed-in | `cd=43,full_d=0` | none | ⛔ ignored (A/D feature) |
| 55 | Bluetooth advertising | `cd=55,adv=0/1` | `cd=55,ret=<on>` | ✅ off: the battery stops advertising; on again over MQTT, no restart needed. `ble` in the status doesn't follow it (read 1 while advertising) |
| 56 | depth of discharge | `cd=56,dod=<30-88>` | `cd=56, ret = 1;    set dod = 80, now dod = 80` | ✅ 88 → 80 → 88 |
| 59 | LED | `cd=59,led=0/1` | `cd=59,ret=<new state>` | ✅ |
| 63 | peak shaving | `cd=63,as=0` | none | ⛔ ignored on 148 (fw 150+) |

Not offered over MQTT on purpose: 5 (factory reset), 9 and 20 (Wi-Fi module firmware), 18 and 19
(meter; the meter status hung 148), 23 (parallel operation).

After a write the battery sometimes skips the next poll (no answer, no reconnect, no restart).
About 1 poll in 20 goes unanswered even without writes. So: wait for the answer with a timeout,
treat a missing answer as "unknown" and confirm with the next `cd=1`, never resend a write.

### cd=14 (BMS)

`b_vol` 0.01 V (5400 = 54.00 V), `b_cur` 0.1 A, `b_soc` %, `b_cap` Wh (5120), `b_chv` 0.1 V (charge
voltage 57.6 V), `b_tem` °C, `b_mot` and `b_tp1..4` 0.1 °C on the E 3.0 (271 = 27.1 °C), `b_vo1..16`
cell mV. `b_soh` 0 on this firmware.

The hub reads `cd=14` every 5 minutes (first read a minute after start, only while
the battery answers its polls, through the same queue) and keeps it in `bms_sample`.

## Load tests (Control 148, battery off-grid, nothing else talking to it)

| Load | Result |
|---|---|
| Local API, ES.GetStatus + ES.GetMode every 5 s (+ Bat/Device every 30 s), like the app | hang, then watchdog restart after ~11 min |
| Local API, the same every second (~0.5 requests/s after retries) | hang after ~6.5 min: local API silent, MQTT slow, restart ~40 s later |
| MQTT `cd=01` every 5 s through the hub | no restart in 15 min; 141/149 answered; once the battery dropped its MQTT session itself ("Protocol error") and reconnected cleanly |
| MQTT `cd=01` every 60 s (hub only) | no restart |

Almost every local-API request was answered only on the second attempt (the first goes unanswered
for 1.5 s, the retry within ~100 ms), so a client sends about twice what it thinks. While busy the
battery also skips its own cloud calls (time, reports) and sends the backlog afterwards: two reports
seconds apart are two different records, not a resend.
So nothing polls the local API while the hub answers; the hub asks over MQTT instead.

Firmware 148 locks up when requests pile up: one request at a time, wait for the answer or a
timeout, never resend a write blindly ([ble-protocol.md](ble-protocol.md) §8, "Command pile-ups").

# Feature parity with the official app

Status of every user-facing feature of the official Marstek app (v1.6.79, Venus E 3.0) in Venus Local.
✅ done · 🟡 partial / differs · ❌ missing · ⛔ out of scope (needs the vendor cloud)

## Device list
| Feature | Status | Notes |
|---|---|---|
| Card: name, online chip, power, SOC | ✅ | |
| Card: today's savings | ❌ | needs electricity price (local setting) |
| Per-device menu (rename, remove) | ✅ | |
| Add device | ✅ | auto-discovery (Wi-Fi sweep + Bluetooth) + manual IP; better than original |
| Notifications bell | 🟡 | hub alerts (low battery, offline) via ntfy / Home Assistant; no in-app list yet |
| Groups (parallel units) | ❌ | needs a second unit to test |

## Dashboard
| Feature | Status | Notes |
|---|---|---|
| Stored kWh, state, SOC bar | ✅ | shown instantly from cache on start |
| Live flow: grid, backup | ✅ | own diagram instead of house photo |
| Header connection icons (Wi-Fi / Bluetooth) | ✅ | |
| Charged today, split Grid / Solar | 🟡 | total only, no split |
| Discharged today | ✅ | |
| Savings € | ❌ | needs electricity price |
| CT tile → CT screen | ⛔ | not included (no meter to test with) |
| Mode tile → Mode | ✅ | |
| Firmware update prompt | 🟡 | no prompt on the dashboard; Settings → Device firmware lists newer versions |
| Connection-problem banner with a repair action | ✅ | header icons; reconnect via Wi-Fi screen; follows the battery to a new IP |

## Settings (original order)
| # | Feature | Status | Notes |
|---|---|---|---|
| 1 | Wi-Fi (IP, reconnect form) | ✅ | status, network, signal, IP; network picker + reconnect over Bluetooth (switching networks verified on hardware) |
| 2 | Electricity pricing | ❌ | local flat/time-of-use price → savings; no cloud |
| 3 | Mode | ✅ | |
| 4 | Time | ✅ | "Sync now" (verified on hardware) |
| 5 | Backup power | ✅ | |
| 6 | Disable Bluetooth | ✅ | with confirmation |
| 7 | LED light | ✅ | verified on hardware |
| 8 | Grid power limit (max charge + max discharge, one screen) | ✅ | charging limit verified on hardware |
| 9 | DoD sheet (discharged / backup reserve, 30–88 %) | ✅ | verified on hardware (note: a change makes fw 148 fetch backup-configs from the cloud) |
| 10 | Local API toggle + port | ✅ | |
| 11 | Statistics (Now/Day/Month/Year/Total, charts) | ✅ | Day/Month/Year/Total from the home hub; charge-level curve per day |
| 12 | Wi-Fi historical signal | ✅ | 24 h / 7 days from the home hub |
| 13 | Share device | ⛔ | cloud accounts |
| 14 | Help & feedback | ✅ | replaced by "About Venus Local" (version, credits) |
| 15 | Warranty | ⛔ | cloud |
| 16 | Device firmware (version, update) | 🟡 | control firmware over Bluetooth, from the community archive or a file; transfer follows marstek-ble-control; 148 → 151 verified on hardware |
| 17 | Communication module version | 🟡 | shown in Battery information |
| 18 | Factory reset | ✅ | in Battery information |

## Mode
| Feature | Status | Notes |
|---|---|---|
| Radio cards with explanations + OK | ✅ | |
| Self-consumption / AI / Manual / UPS | ✅ | UPS detected from slot 9 (hardware-verified) |
| UPS charge power | ✅ | |
| Manual rule list, add rule | ✅ | |
| Refresh icon on Manual | ✅ | |
| Rule editor: wheel time picker | ✅ | inline wheels |
| Rule power range follows output limit (e.g. 100–800 W) | ✅ | live, per direction |
| Charge / discharge selector | ✅ | |
| Charge now / Supply now | ✅ | timed passive mode; app restores the previous mode afterwards (battery doesn't); verified on hardware |

## CT (smart meter)
Not included: there was no meter to test with, and `EM.GetStatus` hung firmware 148 without one.

| Feature | Status | Notes |
|---|---|---|
| Meter model card + Change | ✅ | |
| Online / offline status | ✅ | connected / not connected |
| Live chart W over time, phase chips | ✅ | while the screen is open |
| Phase detection | ✅ | |

## General
| Feature | Status | Notes |
|---|---|---|
| Works without internet | ✅ | |
| Works without Wi-Fi (Bluetooth fallback) | ✅ | original can't |
| Ukrainian translation | ✅ | per-app language (Android 13+) |
| App icon, release signing | ✅ | keystore.properties, debug-key fallback |
| UI automation | ✅ | stable test tags exposed as resource ids; `tools/ui.py` |
| Home server (history 24/7, alerts, fake cloud) | ✅ | Docker Compose with TimescaleDB; see [server/README.md](../server/README.md) |

# Venus Local

[![CI](https://github.com/themagnusv/venus-local/actions/workflows/ci.yml/badge.svg)](https://github.com/themagnusv/venus-local/actions/workflows/ci.yml)
[![Images](https://github.com/themagnusv/venus-local/actions/workflows/images.yml/badge.svg)](https://github.com/themagnusv/venus-local/actions/workflows/images.yml)
[![Release](https://img.shields.io/github/v/release/themagnusv/venus-local?sort=semver)](https://github.com/themagnusv/venus-local/releases/latest)
[![Server image](https://img.shields.io/badge/ghcr.io-venus--local-blue?logo=docker)](https://github.com/themagnusv/venus-local/pkgs/container/venus-local)
[![Web image](https://img.shields.io/badge/ghcr.io-venus--web-blue?logo=docker)](https://github.com/themagnusv/venus-local/pkgs/container/venus-web)
[![Licence: AGPL-3.0](https://img.shields.io/badge/licence-AGPL--3.0-blue)](LICENSE)

Cloud-free control of **Marstek Venus** home batteries: an Android app, a small self-hosted server
and a web UI. Everything stays on your network and keeps working when the internet is down, which
is exactly when the vendor app stops working.

<p align="center">
  <a href="https://fdroid.link/#https://themagnusv.github.io/venus-local/fdroid/repo?fingerprint=0E839BE0CB3BF0202C3F700F691C9A9D4FEA176C745DD5CE25DE3A15246F43D3"><img src="https://fdroid.gitlab.io/artwork/badge/get-it-on.png" height="60" alt="Get it on F-Droid"></a>
  <a href="https://apps.obtainium.imranr.dev/redirect?r=obtainium://add/https://github.com/themagnusv/venus-local"><img src="https://raw.githubusercontent.com/ImranR98/Obtainium/main/assets/graphics/badge_obtainium.png" height="60" alt="Get it on Obtainium"></a>
  <a href="https://github.com/themagnusv/venus-local/releases/latest"><img src="https://raw.githubusercontent.com/Kunzisoft/Github-badge/main/get-it-on-github.png" height="60" alt="Get it on GitHub"></a>
</p>

<p>
  <img src="docs/images/web-dashboard.png" width="64%" alt="Web UI dashboard">
  <img src="docs/images/app-dashboard.png" width="22%" alt="App dashboard">
</p>

## Why

The vendor app needs Marstek's cloud: no internet, no login, no control. A Venus battery that can't
reach the cloud also misbehaves: it resets its network chip or restarts every few minutes, backup
output included. Venus Local answers the battery's cloud calls and runs its MQTT broker on your own
network, so a firewalled battery stays stable and keeps the right time, and you control it over
Wi-Fi or Bluetooth.

## Features

**App** (Android)
- Dashboard: charge, stored energy, live power flow to the grid and the backup socket, mode,
  temperature; opens instantly from the last known state
- Modes: self-consumption, AI optimisation, manual schedule with per-rule power, UPS; timed
  charge and discharge
- Settings: backup power, usable capacity, charging and output limits, LED, Bluetooth, local API,
  clock sync and more
- Statistics: energy, power, temperature, battery cells, Wi-Fi signal, events, live server log
- Wi-Fi setup and firmware updates over Bluetooth
- Works over the server, the battery's local API or Bluetooth, and follows the battery when its
  address changes

**Server** (Docker)
- Stands in for the vendor cloud and its MQTT broker
- Records every battery: history, statistics, alerts, events and protection trips, in SQLite or
  PostgreSQL/TimescaleDB
- Controls over Wi-Fi through MQTT, one change at a time, verified by reading back
- [API](docs/api-v2.yaml) with a live event stream; [integration plugins](docs/integrations.md)
- [A second server](docs/two-servers.md) that takes over when the first one dies (optional)
- Home Assistant (readings and controls), ntfy, Home Assistant webhook, Telegram, Pushover
- Installer, setup check and optional DNS

**Web UI** (optional)
- Dashboard, mode and schedule, settings, statistics, events, server status, live log, server
  settings and integrations
- Light and dark, phone and desktop

Everything is in English and Ukrainian.

## Supported batteries

| Model | Status |
|---|---|
| Venus E 3.0 | Tested on hardware (Control firmware 148) |
| Venus A, D, E v1/v2, C | Modelled from public protocol research; testers wanted |

What works on which model and firmware: [`docs/firmware-coverage.md`](docs/firmware-coverage.md)
and [`docs/feature-routes.md`](docs/feature-routes.md). Compared with the vendor app:
[`docs/parity.md`](docs/parity.md).

## Screenshots

| Web UI | |
|---|---|
| ![Dashboard, dark](docs/images/web-dashboard-dark.png) | ![Statistics](docs/images/web-stats.png) |

| App | | |
|---|---|---|
| ![Dashboard](docs/images/app-dashboard.png) | ![Mode](docs/images/app-mode.png) | ![Statistics](docs/images/app-stats.png) |

## Install

The app works on its own over Bluetooth, and over Wi-Fi for status and modes. The server adds every
setting over Wi-Fi, history, the web UI and Home Assistant, and keeps a battery without internet
from restarting.

### App

Android 8 or newer.

<details>
<summary><b>F-Droid</b>, Droid-ify or Neo Store (updates included)</summary>
<br>

Scan the code or open [the repository link](https://fdroid.link/#https://themagnusv.github.io/venus-local/fdroid/repo?fingerprint=0E839BE0CB3BF0202C3F700F691C9A9D4FEA176C745DD5CE25DE3A15246F43D3) on the phone. Venus Local has
its own repository; it isn't in F-Droid's main one.

<img src="docs/images/fdroid-repo-qr.png" width="180" alt="QR code of the Venus Local F-Droid repository">

Repository `https://themagnusv.github.io/venus-local/fdroid/repo`<br>
Fingerprint `0E839BE0CB3BF0202C3F700F691C9A9D4FEA176C745DD5CE25DE3A15246F43D3`

</details>

<details>
<summary><b>Obtainium</b> (updates included)</summary>
<br>

Scan the code or open [the Obtainium link](https://apps.obtainium.imranr.dev/redirect?r=obtainium://add/https://github.com/themagnusv/venus-local) on the phone, or add
`https://github.com/themagnusv/venus-local` in Obtainium.

<img src="docs/images/obtainium-qr.png" width="180" alt="QR code to add Venus Local to Obtainium">

</details>

<details>
<summary><b>APK</b> (updates by hand)</summary>
<br>

Scan the code or open the [latest release](https://github.com/themagnusv/venus-local/releases/latest) on the phone and download the APK.

<img src="docs/images/apk-qr.png" width="180" alt="QR code of the latest release">

</details>

### Server

An always-on machine on the same network as the battery (a Raspberry Pi 4 is plenty) with Docker
and ports 80, 443, 8080 and 8883 free.

<details>
<summary><b>Installer</b></summary>

```sh
curl -fsSL https://raw.githubusercontent.com/themagnusv/venus-local/main/deploy/install.sh | sh
```

It downloads the newest release to `~/venus-local`, installs Docker if you want it to, and shows a menu:
quick or custom setup, a second server, a check, updates. At the end it tells you what to change on the
router. Later: `~/venus-local/deploy/install.sh`.

</details>

<details>
<summary><b>By hand</b></summary>

```sh
git clone https://github.com/themagnusv/venus-local.git
cd venus-local
cp .env.example .env    # edit it, see Configuration
docker compose up -d
```

Then point the battery's DNS at the server, so it finds it under the vendor's names: either the
optional DNS container (`dns` profile) or a rewrite in the DNS you already run (AdGuard Home,
Pi-hole, OpenWrt, Unbound). Details:
[`server/README.md`](server/README.md#2-point-the-batterys-dns-at-it).

</details>

Keep the battery on Wi-Fi: over Ethernet it rejects the local broker. `./deploy/check.sh` (or
Server in the web UI) checks the setup from what the battery actually does and says what to fix.

## Configuration

Everything is in `.env`; [`.env.example`](.env.example) lists it with comments and
[`server/README.md`](server/README.md#configuration) explains every option. The essentials:

| Variable | Meaning |
|---|---|
| `TZ` | Your time zone; the battery's schedules and the statistics follow it |
| `API_TOKEN` | Token for the API (`Authorization: Bearer …`); the installer generates one |
| `WEB_PASSWORD` | The web UI's password; left empty, the first visitor chooses it |
| `COMPOSE_PROFILES` | Optional parts, comma-separated (below) |
| `VENUS_TAG` | Image release to run (default `latest`) |

Optional parts for `COMPOSE_PROFILES`:

| Profile | Adds |
|---|---|
| `web` | The web UI on `WEB_PORT` (default 8081) |
| `dns` | A DNS server that points the vendor's names at this server and forwards the rest |
| `postgres` | PostgreSQL/TimescaleDB for history instead of the SQLite file |

Integrations can also be set up in the web UI (Server › Integrations); a value in `.env` wins.

## App

Add the battery by Wi-Fi search, Bluetooth or its address, and the server under Statistics for
history and control over the server.

No analytics and no cloud ([privacy](PRIVACY.md)). Location is asked for only because Android needs
it to list nearby Wi-Fi networks. Firmware updates come from the community
[marstek-firmware-archiv](https://github.com/sphings79/marstek-firmware-archiv) and are checked
against its published size and checksum before anything is sent to the battery.

## Home Assistant

Set `HA_MQTT_URL` (and user and password) to Home Assistant's MQTT broker, in `.env` or the web UI.
The batteries appear through MQTT discovery with their readings and controls: mode, charge power,
settings. Switches that can cut power (backup output, Bluetooth, local API) are read-only unless
`HA_ALLOW_RISKY=1`. See [`server/README.md`](server/README.md#home-assistant).

## Development

```sh
./gradlew test                    # unit tests: app, driver, server
./gradlew :app:assembleDebug      # debug APK
cd web && npm ci && npm run dev   # web UI against a fake server
```

The project layout, conventions and release process are in [CONTRIBUTING.md](CONTRIBUTING.md).
Protocol notes: [Bluetooth](docs/ble-protocol.md), [MQTT](docs/mqtt-protocol.md), the
[cloud endpoints](server/README.md#what-the-battery-calls).

## Credits and licence

Built on public protocol research by the projects listed in
[THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).

Venus Local is free software under the [GNU Affero General Public License v3.0](LICENSE) or any later
version: you may use, change and share it, and a changed version you distribute or run for others
must be offered under the same licence, with its source.

"Marstek" and "Venus" are trademarks of their owner. This project is not affiliated with or
endorsed by Marstek.

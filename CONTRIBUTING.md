# Contributing

Bug reports, hardware results and pull requests are welcome. Results from batteries and firmware
versions other than the Venus E 3.0 on Control 148 are especially useful: see
[`docs/firmware-coverage.md`](docs/firmware-coverage.md) for what has been verified where.

By contributing you agree that your contribution is licensed under the project's licence,
[AGPL-3.0-or-later](LICENSE).

## The one rule

**The battery must not notice a refactor.** Everything sent to it (Bluetooth frames, local API
calls, MQTT commands, the stand-in cloud's replies, timing and retries) is covered by recorded-payload
and snapshot tests. A change to what reaches the battery is a feature, not a cleanup: say so in the
pull request and describe the hardware it was tested on. Never update a snapshot to make a test pass
without reviewing the diff.

## Setup

| Part | Needs |
|---|---|
| App, driver, server | JDK 17; the Android SDK (compile SDK 37) for the app modules |
| Server only | JDK 17; `VENUS_SERVER_ONLY=1` skips the Android modules |
| Web UI | Node 22+ |
| Images | Docker with Buildx |

```sh
./gradlew test                              # all unit tests
./gradlew :app:assembleDebug                # debug APK
VENUS_SERVER_ONLY=1 ./gradlew :server:app:installDist
docker compose build                        # server and web images from this checkout

cd web && npm ci
npm run dev                                 # web UI against a fake server
npm run dev -- --mode server                # against a real one: VENUS_API=http://<server>:8080
npm run check                               # strings, types, lint, tests
```

The fake server takes `?state=` (`supply`, `none`, `signin`, `first`, `down`, …) to show every
situation. Some tests need Docker (PostgreSQL, Mosquitto) and are skipped without it.
`VENUS_LIVE=1` runs the read-only driver tests against a real battery on your network.
`tools/fake-battery.py` behaves like a Venus E 3.0 on the network (DNS, time, uploads, broker, local
API), for trying an install end to end without a battery; the Install test workflow uses it.

## Layout

| Path | What |
|---|---|
| `core/model`, `core/device` | Data types, the `Device` and capability contracts, settings, driver registry (pure Kotlin) |
| `core/data`, `core/designsystem`, `core/ui` | Saved devices and cache, theme and components, shared device UI (Android) |
| `core/hubapi` | Client for the server's API, used by the app |
| `transport/udp`, `transport/ble` | Local API over UDP; Bluetooth LE |
| `driver/marstek-venus` | The Venus driver: Bluetooth, local API and MQTT routes, feature specs per model and firmware |
| `feature/*` | App screens: devices, dashboard, mode, settings, statistics |
| `app` | The Android app: composition root and navigation |
| `server/cloud` | Battery-facing: stand-in cloud endpoints, MQTT gateway |
| `server/hub` | Batteries, history, statistics, alerts, events |
| `server/api` | HTTP API ([`docs/api-v2.yaml`](docs/api-v2.yaml)) |
| `server/integration-api`, `server/integrations/*` | Integration contract ([`docs/integrations.md`](docs/integrations.md)); Home Assistant, ntfy, webhook, Telegram, Pushover |
| `server/app` | The server process: configuration and wiring |
| `web` | The web UI (React, TypeScript, Vite), served by Caddy |
| `deploy` | Installer, setup check, DNS |
| `tools` | Protocol helpers: Bluetooth capture decoder, local API client, app UI driver over adb |

Screens only see `Device` and its capabilities. Each feature is declared once in
`driver/marstek-venus/.../features/` with every route to it, the models and firmware each route
applies to and where it was verified; [`docs/feature-routes.md`](docs/feature-routes.md) is generated
from those specs (`UPDATE_SNAPSHOTS=1 ./gradlew :driver:marstek-venus:test`).

### Adding a battery family

1. Create `driver/<family>` (pure Kotlin) implementing `DeviceDriver`: discovery, probing a manual
   address, and opening a `Device`.
2. Publish what the hardware can do as capabilities (`WorkModeControl`, `ScheduleControl`, …) and
   settings (`ToggleSetting`, `NumberSetting`, `ChoiceSetting` with a well-known `SettingId`).
3. Register the driver in the app's `DriverRegistry` (`VenusApp`) and the server's.

No screen changes are needed for the standard capabilities and settings.

## Conventions

- **Strings.** Every user-visible string exists in English and Ukrainian: `values/strings.xml` and
  `values-uk/strings.xml` in the app, `web/src/i18n/en.json` and `uk.json` in the web UI. The web
  has its own strings, never the app's. Labels only; no explanatory sentences.
- **Comments** explain why, not what. No history or narration; that belongs in the commit message.
- **Vendor material.** Nothing from the vendor's app, firmware or documents goes into the repository:
  protocol facts in your own words, with their source, only.
- **Commits** describe the change as the user sees it, in plain sentences.
- **Changelog.** User-visible changes go under "Unreleased" in [`CHANGELOG.md`](CHANGELOG.md).

## Releasing

1. Move the "Unreleased" entries in `CHANGELOG.md` under a new `## [X.Y.Z] - YYYY-MM-DD` heading,
   and add the app's notes as `fastlane/metadata/android/<language>/changelogs/<version code>.txt`.
2. Commit, tag `vX.Y.Z` and push the tag.
3. `release.yml` builds the signed APK and creates the GitHub release from that changelog section;
   `images.yml` publishes `ghcr.io/<owner>/venus-local` and `venus-web` as `X.Y.Z`, `X.Y` and
   `latest`. Every push to `main` publishes `main` and `sha-<commit>`. After the release,
   `fdroid.yml` republishes the F-Droid repository on GitHub Pages.

The APK's version name is the tag; its version code is `X*10000 + Y*100 + Z`. Signing uses the
repository secrets listed in `release.yml`; locally, `keystore.properties` (git-ignored) with
`storeFile`, `storePassword`, `keyAlias` and `keyPassword`.

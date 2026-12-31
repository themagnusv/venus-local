# Changelog

All notable changes are listed here. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/) and versions follow
[Semantic Versioning](https://semver.org/).

## [Unreleased]

## [0.2.0] - 2026-12-31

### Server
- Two servers for the same batteries (`PEER_URL`, `PEER_SECRET`): when one dies the battery connects to
  the other, and both keep the same history, settings and backups. See `docs/two-servers.md`. With one
  server nothing changes.
- The installer starts with one pasted command and a menu: quick or custom setup, a second server
  (one line to paste on the other machine sets it up), a check, and updates.
- New image `venus-address`: the address two servers share moves by itself to the one that works
  (`SHARED_ADDRESS`, compose profile `address`), with the battery's DNS names on it.

### Web UI
- The Server page shows the second server and the shared address.

### App
- The charge ring shows the reserve, as in the web page.
- Home server on one page: how the server is; with two, both of them, the address they share and which
  one the battery is on. The search starts by itself, shows a pair as one server, and the password is
  asked only when the server needs it.
- With two servers the app moves to the address they share by itself.
- Install and update through Obtainium or the project's own F-Droid repository.
- Opening the app shows the last values from the home server instead of an old state for a few seconds.

## [0.1.1] - 2026-12-12

### App
- About links the privacy policy.
- Store listing texts, icon and screenshots for F-Droid.

### Web UI
- Shorter texts: labels instead of explanations; errors, empty states and confirm dialogs say it in
  a few words.

## [0.1.0] - 2026-12-10

First public release.

### App
- Dashboard, modes and schedule, settings, statistics and events for Marstek Venus batteries,
  over Wi-Fi (local API or MQTT through the server) or Bluetooth, without the vendor's cloud.
- Wi-Fi setup and firmware updates over Bluetooth.
- English and Ukrainian.

### Server
- Stand-in for the vendor cloud and its MQTT broker, so a battery without internet keeps running
  stably and keeps the right time.
- History, statistics, alerts and events, in SQLite or PostgreSQL/TimescaleDB.
- API v2 with a live event stream; Home Assistant (readings and controls), ntfy, Home Assistant
  webhook, Telegram and Pushover integrations; integration plugins.
- Installer, setup check and optional DNS.

### Web UI
- Dashboard, mode and schedule, settings, statistics, events, server status, live log, server
  settings and integrations, in English and Ukrainian.

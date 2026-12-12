# Changelog

All notable changes are listed here. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/) and versions follow
[Semantic Versioning](https://semver.org/).

## [Unreleased]

### App
- Install and update through Obtainium or the project's own F-Droid repository.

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

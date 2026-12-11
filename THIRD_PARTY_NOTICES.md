# Third-party notices

Venus Local talks to Marstek batteries using protocol knowledge published by these projects. Code
was ported to Kotlin and adapted; no files are included verbatim. Their licences are reproduced in
[`LICENSES/`](LICENSES).

| Project | Licence | Used for |
|---|---|---|
| [sphings79/marstek-ble-control](https://github.com/sphings79/marstek-ble-control) (fork of [Hypfer/venuscontrol](https://github.com/Hypfer/venuscontrol)) | Apache-2.0 ([text](LICENSES/Apache-2.0-marstek-ble-control.txt)) | Bluetooth (HM) framing, command set, STATE/schedule layouts, per-model behaviour, the firmware update transfer and its timings (`driver/marstek-venus`, `docs/ble-protocol.md`) |
| [rweijnen/marstek-venus-monitor](https://github.com/rweijnen/marstek-venus-monitor) | MIT, © 2025 Marstek Venus E Monitor Contributors ([text](LICENSES/MIT-marstek-venus-monitor.txt)) | Cross-checking framing and commands, Wi-Fi/network info commands |
| [sphings79/Marstek-offline-endpoint](https://github.com/sphings79/Marstek-offline-endpoint) | MIT, © 2026 sphings79 ([text](LICENSES/MIT-marstek-offline-endpoint.txt)) | Cloud stand-in replies reproduced byte for byte, connection handling (`server/`) |
| [tomquist/hm2mqtt](https://github.com/tomquist/hm2mqtt) | no licence file found (2026-11-21); facts only, no code or text taken | MQTT topics, `cd=01` field names and command numbers (`docs/mqtt-protocol.md`) |
| [sphings79/marstek-firmware-archiv](https://github.com/sphings79/marstek-firmware-archiv) | not part of this repository | Firmware images the app downloads for an update, at the user's request; nothing from it is included here |
| [Roboto Flex](https://github.com/googlefonts/roboto-flex) font | SIL Open Font License 1.1, © 2011 The Roboto Flex Project Authors ([text](LICENSES/OFL-1.1-roboto-flex.txt)) | Typeface of the web UI (`web/public/fonts`) |
| [React](https://react.dev), React DOM, scheduler | MIT, © Meta Platforms, Inc. and affiliates | The web UI (`web/`), bundled into the `venus-web` image |
| [React Router](https://reactrouter.com), cookie, set-cookie-parser | MIT, © Remix Software Inc. / their authors | The web UI's pages |
| [Caddy](https://caddyserver.com) | Apache-2.0 | Serves the web UI and passes `/api` to the server (`venus-web` image base, unmodified) |

Changes relative to the originals: reimplemented in Kotlin; Android Bluetooth transport;
firmware-gated feature matrix; firmware-148 cloud endpoints, UPS detection via schedule slot 9 and
Wi-Fi provisioning observed on a Venus E 3.0 (documented in `docs/ble-protocol.md` §8).

The Marstek Open API reference (Rev 3.1.2) is © Marstek and is not redistributed here; see
https://static-eu.marstekcloud.com/ems/resource/agreement/MarstekDeviceOpenApi.pdf.

"Marstek" and "Venus" are trademarks of their owner. This project is not affiliated with or
endorsed by Marstek.

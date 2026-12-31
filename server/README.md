# Venus Local server

A small container that stands in for the Marstek cloud on your LAN.

**Why:** a Venus battery that can't reach its cloud keeps undelivered telemetry in a buffer and, on
current firmware, periodically resets its own network chip because of it (every 15 min on Wi-Fi,
30 min on Ethernet; newer firmware reboots the controller instead). This server accepts those uploads
locally, so the buffer stays empty and the network stays stable. It also answers the battery's
time requests, so its clock (which your schedules run on) stays correct without internet.

Nothing leaves your network. Everything the battery tried to send is logged to `data/`.

The reply format and the reasons behind it come from
[Marstek-offline-endpoint](https://github.com/sphings79/Marstek-offline-endpoint) (MIT), which
measured on real hardware that the battery only accepts replies that match the real cloud byte for byte.

## 1. Start it

On any always-on machine on your LAN (a Raspberry Pi 4 or better is plenty) with Docker and ports 80,
443, 8080 and 8883 free:

```sh
curl -fsSL https://raw.githubusercontent.com/themagnusv/venus-local/main/deploy/install.sh | sh
```

The installer downloads the newest release to `~/venus-local`. *Quick setup* finds out what it can and asks
the rest; *Custom setup* asks for everything. It writes `.env`, starts the server, tells you what to change
on the router and runs the setup check. Run `./deploy/install.sh` there again to change the answers, check,
update or [add a second server](../docs/two-servers.md). By hand, from a checkout:
`cp .env.example .env`, edit it, `docker compose up -d`.

Set `TZ` in `.env` to your time zone. The battery's schedules follow the clock this server gives it,
and statistics use it for day boundaries.

The images come from ghcr.io (`VENUS_TAG` picks a release, default `latest`); `docker compose build`
builds them from the checkout instead.

## 2. Point the battery's DNS at it

The battery must resolve these two domains (and all their subdomains) to the server's LAN IP:

```
marstekcloud.com
hamedata.com
```

And, so the battery stays connected without internet, its cloud MQTT broker too. For EU batteries
that's the AWS IoT host below; check which name yours looks up (the DNS server's query log, or the
`mqtt` container log once it connects):

```
a40nr6osvmmaw-ats.iot.eu-west-3.amazonaws.com
```

**Why the broker matters:** without a working MQTT connection, firmware 148 and 151 restart the
whole battery every 2–3 minutes, backup output included. The `mqtt` service answers it locally.
Measured on a Venus E 3.0: rebooting every ~3 min with the broker unreachable, connected and stable
on the local broker. **Keep the battery on Wi-Fi:** over Wi-Fi it accepts the broker's self-signed
certificate, over Ethernet it rejects it ("unknown ca") and the restarts continue. The official app
loses its cloud features (remote control, cloud firmware updates); Bluetooth keeps working.

**The easy way:** let this server do it. Add `dns` to `COMPOSE_PROFILES` (the installer asks) and
set `SERVER_IP` and `UPSTREAM_DNS` (your router). It answers exactly those names with this server's
address and passes every other name to your router, so you can hand it out as the DNS server in the
router's DHCP settings, for the battery alone or for the whole network. If this machine is off, the
devices using it lose DNS too, so prefer setting it for the battery alone where your router allows.

**Or in the DNS server you already run:**

| DNS server | How |
|---|---|
| **AdGuard Home** | Filters → DNS rewrites → add `*.marstekcloud.com` and `*.hamedata.com` (and the bare domains) → server IP |
| **Pi-hole** | Local DNS → DNS Records for each host, or a dnsmasq file: `address=/marstekcloud.com/192.168.0.x` and `address=/hamedata.com/192.168.0.x` |
| **dnsmasq / OpenWrt** | `address=/marstekcloud.com/192.168.0.x` and `address=/hamedata.com/192.168.0.x` |
| **Unbound** | `local-zone: "marstekcloud.com." redirect` + `local-data: "marstekcloud.com. A 192.168.0.x"` (same for `hamedata.com.`) |

If the battery ignores your DNS server, a firewall DNAT rule that sends its TCP 80/443 to the server
works too.

Keep your firewall blocking the battery's internet access; it only needs to reach this server.

## 3. Check it works

`./deploy/check.sh` (or `GET /api/v2/setup`) checks it from what the battery does: whether it calls
this server, gets its time, has its uploads taken, sits on the local broker and gets recorded, and
says what to fix for each that doesn't. By hand:

Within a few minutes the log shows lines like:

```
https ACCEPT POST /data-upload/v1/venus/... from 192.168.0.111
http  TIME   /app/neng/getDateInfo.php from 192.168.0.111 -> _2026_11_14_02_39_31_04_0_0_0
```

`ACCEPT` lines arriving regularly (about every 5 minutes) mean the backlog is being drained.

## What the battery calls

| Endpoint | Firmware | Reply |
|---|---|---|
| `GET /app/neng/getDateInfo*.php` (http) | all | current time, byte-exact |
| `POST /data-upload/v1/venus/…` (https) | 150+ | `"code":0` with the cloud gateway's headers |
| `GET /prod/api/v1/setVenusDReporting?v=…` (http) | 148 | `"code":0` |
| `GET /external-services/api/v1/devices/backup-configs?…` (http) | 148, after a settings change | the stored backup, else `"code":0` |
| `POST /external-services/api/v2/devices/backup-configs` (https, from the vendor app) | | stored as the device's backup |
| anything else | | 404 |

The two firmware-148 calls were observed on a Venus E 3.0 (Control 148). Answering them with 404
made the battery retry every ~12 s, which left its controller too busy to serve the local API and
Bluetooth reliably. The real cloud's exact replies for them haven't been captured; `"code":0` is
the success marker this firmware family checks for. `ANSWER_LEGACY_API=0` restores the 404s.

## Home hub: history, statistics, alerts

The same container records your battery 24/7 and sends alerts. History goes into a SQLite file
(`data/history.db`) unless `DATABASE_URL` points at PostgreSQL (TimescaleDB is used automatically when
available); both behave the same, PostgreSQL suits years of data from several batteries. The phone app keeps talking to the battery directly; the hub is an
extra reader that polls gently (every 30 s by default) and serves history and statistics.

1. It runs with the installer's setup as it is. Batteries on the broker are found by themselves; for
   batteries without it, set `LAN_SUBNET` (your home network) and the hub searches it.
2. For PostgreSQL instead of the SQLite file: `postgres` in `COMPOSE_PROFILES` and `DATABASE_URL` (the installer asks).
3. Check: `curl http://<server>:8080/api/v1/devices` shows the battery and its latest reading.

The battery doesn't need a fixed address. When it stops answering (the router gave it a new one),
the hub looks for it on its network by its ID and carries on there; after a restart it finds a
battery it has recorded before the same way.

With `HUB=0` the hub stays off and the container is just the stand-in cloud. With `CLOUD=0` it's the
other way round: hub only, nothing on ports 80/443/8883.

| Variable | Default | Meaning |
|---|---|---|
| `LAN_SUBNET` | /24 around known batteries | network the hub searches for batteries, e.g. `192.168.0.0/24` (/24 to /30). Every battery found is registered and recorded; one that moves to a new address is found again by its ID |
| `DISCOVER_MINUTES` | 5 | how often the hub searches; 0 = only `BATTERIES` |
| `BATTERIES` | | optional extra batteries discovery can't reach, comma-separated IPs, optional `:port` |
| `POLL_SECONDS` | 30 | seconds between local-API readings (5–600); only used while the hub polls the local API (see `HUB_LOCAL_API`) |
| `HUB_LOCAL_API` | 0 | With the `mqtt` service running and the battery known, the hub records from the MQTT status it asks for once a minute and never polls the battery's local API (Control 148 hangs and restarts when polled too often). The local API is still used on first start to find the battery. 1 = always poll it |
| `API_TOKEN` | | if set, the API needs `Authorization: Bearer <token>` |
| `ALERT_LOW_BATTERY_PERCENT` | 20 | alert at or below this charge; clears 5 points above; 0 = off |
| `ALERT_OFFLINE_MINUTES` | 10 | alert when the battery hasn't answered for this long |
| `NTFY_URL`, `NTFY_TOKEN` | | ntfy topic URL (ntfy.sh or self-hosted) and optional access token |
| `HA_WEBHOOK_URL` | | Home Assistant webhook that receives each alert as JSON |
| `TELEGRAM_BOT_TOKEN`, `TELEGRAM_CHAT_ID` | | Telegram bot (from @BotFather) and the chat it sends alerts to; the all-clear ones arrive silently |
| `PUSHOVER_TOKEN`, `PUSHOVER_USER` | | Pushover application token and user (or group) key; warnings go out with high priority |
| `PLUGINS_DIR` | `/plugins` | integration plugins (JARs) to load besides the built-in ones; see [docs/integrations.md](../docs/integrations.md) |

**Statistics** are computed from the recorded power, not from the battery's own counters, which
on firmware 148 don't count the backup socket. A gap longer than 5 minutes (hub or battery down)
is not filled in.

**Mode:** the hub reads over Wi-Fi only, where UPS mode shows as `Manual` (UPS is a schedule slot
that only Bluetooth can read).

### Home Assistant

The batteries appear in Home Assistant by themselves through MQTT discovery, on the broker Home
Assistant already uses (its Mosquitto add-on, for example). Each battery becomes a device with:

- readings: charge, stored energy, battery / grid / backup power, activity, and charged / discharged
  today and in total (the totals work in the Energy dashboard as battery in / out)
- controls: work mode, depth of discharge, max charge power, power class, LED, peak shaving and the
  other settings the battery has on its firmware, plus a "Sync clock" button

Changes from Home Assistant go through the same queue as the app's, sent to the battery once. When the
battery doesn't take one, Home Assistant goes back to the battery's value.

Backup output, Bluetooth, local API and its port show as read-only: switching them off can cut the
power on the backup socket or the way back to the battery, and automations run unattended.
`HA_ALLOW_RISKY=1` makes them switches too. Factory reset isn't offered.

| Variable | Default | Meaning |
|---|---|---|
| `HA_MQTT_URL` | | Home Assistant's broker, e.g. `tcp://homeassistant.local:1883` (`ssl://` for TLS); turns the integration on |
| `HA_MQTT_USER`, `HA_MQTT_PASSWORD` | | broker login, if it needs one |
| `HA_DISCOVERY_PREFIX` | `homeassistant` | as set in Home Assistant's MQTT integration |
| `HA_TOPIC_PREFIX` | `venus-local` | where states and commands go: `<prefix>/<battery id>/status`, `.../setting/<id>/set`, ... |
| `HA_ALLOW_RISKY` | 0 | 1 = backup output, Bluetooth and local API become switches |

This is a different broker from the `mqtt` service, which only the battery uses.

### Alerts in Home Assistant (webhook)

Create an automation with a webhook trigger whose ID matches the end of `HA_WEBHOOK_URL`, e.g.
`http://homeassistant.local:8123/api/webhook/venus-local`:

```yaml
alias: Venus Local alerts
trigger:
  - platform: webhook
    webhook_id: venus-local
    local_only: true
action:
  - service: notify.notify
    data:
      title: "{{ trigger.json.title }}"
      message: "{{ trigger.json.message }}"
```

The JSON also carries `device`, `device_id`, `kind` (`LowBattery`, `BatteryRecovered`, `Offline`,
`BackOnline`), `severity` and `time`.

### API

| Call | Returns |
|---|---|
| `GET /api/v1/health` | `{"ok":true,"zone":"Europe/Kyiv"}` (never needs the token) |
| `GET /api/v1/devices` | batteries with their latest reading |
| `GET /api/v1/devices/{id}/samples?from=&to=&points=500` | chart points (ISO-8601 instants; default last 24 h), including `temperatureC` (from the BMS reads) |
| `GET /api/v1/devices/{id}/bms/latest` | the newest BMS reading: pack `voltageV`, `currentA`, `soc`, `capacityWh`, `chargeVoltageV`, `bmsTempC`, `mosfetTempC`, `cellTempsC` (sensors 1..4), `cellsMv` (cells 1..16), `errorCode`, `warningCode`; 404 when there's none. With the broker running, the hub reads the BMS (`cd=14`) every 5 minutes through the same queue as everything else |
| `GET /api/v1/devices/{id}/bms?from=&to=&points=300` | BMS history averaged per bucket like `/samples` (lists per cell; codes are the bucket's highest) |
| `GET /api/v1/devices/{id}/energy?period=day\|month\|year\|total&date=YYYY-MM-DD` | charged from the grid and delivered, per hour/day/month/year |
| `GET /api/v1/devices/{id}/outages?from=&to=` | grid outages (from what the battery did: off-grid `Backup` until it needs the grid again); no `to`: still going on; `toKnown: false`: the data stops at `to` |
| `GET /api/v1/events?device=&from=&limit=50` | alerts, newest first (`from`: only since then); `params` hold the values in the texts. Kinds: `LowBattery`, `BatteryRecovered`, `Offline`, `BackOnline`, `GridLost`, `GridBack`, `battery-incident` |
| `GET /api/v1/log?after=0&limit=300` | the server's console log, kept in memory (last 3000 lines): `lines` (`seq`, `ts`, `source` = `mqtt`/`http`/`hub`/`other`, `text`, MQTT messages in full) after `after`, oldest first, at most `limit` (1..1000); `after=0` gives the newest. Ask again with `next` |
| `GET /api/v1/devices/{key}/mqtt` | the battery's last MQTT status answer (`payload` as sent, `at`, `online`); 404 without an MQTT link to it |
| `POST /api/v1/devices/{key}/mqtt` | `{"payload":"cd=59,led=0"}`: sends one request to the battery and returns its `answer` plus, for changes, a `status` read right after (both null when unanswered). All requests, polls included, share one queue (one at a time, 2 s apart, never resent). Factory reset, firmware, meter and parallel-mode commands are refused. See docs/mqtt-protocol.md |
| `GET /api/v1/incidents` | battery failures the server noticed, newest first, each with a plain summary (last status, when it went quiet, whether it restarted, everything sent to it in the 30 minutes before). The hour of log before each one is kept in `data/incidents/<time>/log.jsonl`, outside the rolling window, and the failure also appears as an event |

### API v2: control from other systems

With the `mqtt` service running, every battery the hub records can also be read and changed through
API v2, built from the same driver as the app: its settings with their kinds, ranges and options, its
work modes, its schedule rules and its clock, plus a live event stream. The full description is
[`docs/api-v2.yaml`](../docs/api-v2.yaml) (OpenAPI).

```sh
curl http://<server>:8080/api/v2/devices
curl http://<server>:8080/api/v2/devices/<id>/settings
curl -X PUT -H 'Content-Type: application/json' -d '{"value":false}' http://<server>:8080/api/v2/devices/<id>/settings/LedLight
curl -N http://<server>:8080/api/v2/events
```

The hub talks to the battery the way the app does through it: only over MQTT, one request at a time
through the gateway's queue, never resent, and nothing at all until a change is asked for. Changes from
the app, API v2 and anything else share that queue. A request waits up to 60 s for the battery's answer;
after that it returns 202 and the outcome follows as a `change` event.

Besides the batteries, API v2 describes the server itself: `/api/v2/setup` (the setup check),
`/api/v2/server` (version, uptime, history store, the server's own outages, told apart as clean
restarts or power loss / crashes), `/api/v2/activity` (each battery's calls to this server and its
broker status), `/api/v2/integrations`, `/api/v2/alerts/active` (what's wrong right now) and
`/api/v2/support` (a zip for a bug report, with addresses, MACs, ids and Wi-Fi names masked).

**Access.** Programs send `Authorization: Bearer <API_TOKEN>`. A browser signs in once at
`/api/v2/session` with the token or `WEB_PASSWORD` and then uses a session cookie (30 days from its
last use, kept across restarts as a hash in `data/sessions.txt`); five wrong attempts from one address
lock it out for 15 minutes. With neither set, the API is open to the LAN.

| Variable | Default | Meaning |
|---|---|---|
| `WEB_PASSWORD` | | a password for signing in from a browser, besides the token |
| `UNTESTED_ROUTES` | 0 | 1 = also offer controls whose route hasn't been verified on hardware for that model (like the app's "Show untested controls") |

## Configuration backups

The vendor app uploads the battery's whole configuration to the cloud: mode, schedule slots, limits,
DoD, and the Wi-Fi name and password. After a settings change, firmware 148 fetches the latest backup
and retries every ~12 s until it gets one. Long retry bursts coincide with the battery dropping off the
network and rebooting.

The server keeps the most recent backup the vendor app sends it, one per device, in
`data/backups/<device id>.txt`, and serves it on the battery's fetch, wrapped in the vendor cloud's
usual `code` / `message` / `data` envelope. With a backup served, the battery fetches once instead
of retrying every 12 s (verified on Control 148).

**The battery restores what it fetches.** Settings that differ from the backup are reverted. So the
app keeps the backup in line with the battery: while it's connected over Bluetooth, it sends what the
battery reports (mode, DoD, local API and port, all 10 schedule slots) to
`POST /api/v1/backups/{devid}` on the hub API, and the server updates just those fields. Only fields
with a known meaning are accepted, each with a strict value format. The Wi-Fi name and password, and
fields of unknown meaning, are never written.

A backup can only start from a genuine one, because the app can't produce the Wi-Fi password. The
vendor app uploads one when the user changes a setting in it while it can reach this server (same
DNS as the battery). The file is readable by its owner only, and the Wi-Fi password is masked in
the logs.

## Capturing a reply the battery needs (opt-in)

Some calls need real data back, not just a success marker. After a reserve (DoD) change, and after
UPS or backup changes, firmware 148 fetches `backup-configs` and retries every 10–25 s. For a battery
without an account the vendor cloud answers `200 OK` with an empty body, and the battery keeps
retrying even then, so the retries are expected behaviour. The server can still fetch the genuine
reply **once** and replay it locally afterwards, so the battery gets exactly what the real cloud
would send. In `.env`:

```sh
CAPTURE=backup-configs        # only endpoints on a fixed allow-list can be captured
UPSTREAM_IP=3.122.27.237      # eu.hamedata.com, looked up via a public resolver (e.g. dig @1.1.1.1)
```

The battery's request is forwarded as is (it carries the battery's device ID, no measurements). Only a
successful reply is stored, in `data/captured/backup-configs.http`. The vendor endpoint is often
rate-limited (HTTP 429): such replies are answered locally and not stored, and the battery's next
retry passes through again. Every later request is answered from the file. Telemetry is never
forwarded. Once the file exists, the two variables can be removed again.

The container needs outbound access to that IP on port 80 for the one request.

## Privacy

The official Marstek app also calls these domains while your phone uses the same DNS. Its requests
carry your account email and session tokens. Logs never show query strings on the console, and the
JSONL files mask `token`, `mailbox`, `email` and password parameters.

## Configuration

| Variable | Default | Meaning |
|---|---|---|
| `CLOUD` | `1` | `0` turns the stand-in cloud off (hub only) |
| `TZ` | system | Time zone for the battery's clock and the hub's statistics |
| `TIME_LOCAL` | `1` | `0` answers the time request in UTC instead of local time |
| `ANSWER_TIME` | `1` | `0` leaves time requests unanswered |
| `ANSWER_LEGACY_API` | `1` | `0` answers firmware-148 reporting/config calls with 404 |
| `CAPTURE` | (none) | Comma list of endpoints to capture once from the vendor cloud (`backup-configs`) |
| `UPSTREAM_IP` | (none) | Vendor cloud IP for captures (`eu.hamedata.com`) |
| `HOLD_SECONDS_HTTP` | `25` | Seconds a plain-HTTP connection stays open after a reply (TLS always 25) |
| `HTTP_PORT` / `HTTPS_PORT` / `MQTT_PORT` | 80 / 443 / 8883 | Listening ports. `MQTT_PORT` is a logger for connection attempts; compose sets it to 0 because the `mqtt` service answers 8883 |
| `MQTT_BROKER` | (unset) | Local broker to record from, e.g. `tcp://mqtt:1883`: every MQTT message goes into `data/cloud-*.jsonl` as `kind: mqtt-msg` (topic, payload as text or hex), and the broker's own log (connects, drops and reasons) as `kind: mqtt-log` |
| `MQTT_POLL_SECONDS` | 15 | With `MQTT_BROKER` set: ask each battery for its data this often over MQTT (the vendor cloud asks every minute; 15 s keeps the app live and held up in a 30 min test, while the local API crashes Control 148 when polled) (`cd=01`, first one a second after it connects). A battery whose broker never talks to it restarts every 20–30 min. 0 = off. Battery topics are remembered in `data/mqtt-batteries.txt` |
| `MQTT_IDS` | (unset) | Only with more than one battery: pairs the app's device key (Bluetooth MAC without colons) with the battery's MQTT topic id, `0a1b2c3de4f5=a1B2c3D4e5F6g7H8i9J0k1L2,...`. With a single battery the hub pairs it by itself |
| `LOG_KEEP_HOURS` | 24 | Raw logs in `data/` (`cloud-<date>T<hour>.jsonl`) are written per hour; files older than this are deleted, oldest first. They hold everything exchanged with the battery: HTTP requests (`api`, `time`, `upload`, …) with our exact `reply` (status, size, body), every connection (`conn-open`, `tls`, `conn-close` with who closed it and after how long, `reply-failed`), MQTT messages (`mqtt-msg`), the broker's log (`mqtt-log`), which requests the hub queued and whether they were answered (`mqtt-answered` / `mqtt-unanswered`), and the hub's own local-API traffic (`udp-send`, `udp-reply`, `udp-timeout`, `udp-stray`, `udp-sweep`, `udp-sweep-reply`) |
| `DATA_DIR` | `/data` | Where request logs go |
| `DATABASE_URL` / `DATABASE_USER` / `DATABASE_PASSWORD` | `jdbc:sqlite:/data/history.db` / `venus` / | Hub history: a SQLite file, or `jdbc:postgresql://...` |
| `HUB` | `1` | `0` turns the hub off (stand-in cloud only) |
| `API_PORT` | `8080` | Hub API port |

Hub settings (batteries, alerts) are listed under "Home hub" above.

## Build resources

The server Docker build overrides the Android project's 4 GB Gradle heap default.
Set these environment variables (or entries in a local Compose `.env` file) before
`docker compose build` to configure the build without editing the Dockerfile:

| Variable | Default | Meaning |
|---|---|---|
| `GRADLE_JVM_ARGS` | `-Xmx512m -XX:MaxMetaspaceSize=512m -XX:+UseSerialGC -XX:ReservedCodeCacheSize=64m -XX:ActiveProcessorCount=1 -Dfile.encoding=UTF-8` | Gradle JVM heap, metaspace, GC, code cache, CPU count and encoding settings |
| `GRADLE_MAX_WORKERS` | `1` | Maximum concurrent Gradle workers |
| `KOTLIN_COMPILER_EXECUTION_STRATEGY` | `in-process` | Run Kotlin inside Gradle instead of starting a separate compiler daemon |

For example: `GRADLE_MAX_WORKERS=2 docker compose build`.
For direct `docker build`, pass the same names with `--build-arg`.
These are build-time settings, not runtime server variables. JVM settings are not
a hard total-memory limit: cap the BuildKit builder separately on constrained hosts.

## Security

TLS here deliberately allows old protocol versions, because the battery's embedded TLS stack needs
them. Run it on your LAN only; never forward these ports from the internet.

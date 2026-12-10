// A fake Venus Local server for `npm run dev`: a sample day relative to
// now, with two batteries and a live stream. Typed with the page's own API types, so the fixtures can't
// drift from what the page expects. The page's `?state=` picks the situation (read from the Referer):
//   (none) live: Garage charging after the second outage of the day; Hall offline
//   supply   the second outage is still on: Garage supplies the backup socket
//   pending  a setting is being applied (spinner on the mode card)
//   one      a single battery (no battery strip)
//   none     no battery yet (setup check)
//   signin   signing in is needed (password: venus-local)
//   first    the first visit: choose the password
//   down     the server can't be reached
//   slow     every answer takes 2.5 s (loading states)
//   lost     the page loaded, then the stream stopped answering
//   manual   Garage in Manual mode with four rules (the Mode page)
//   norules  Manual without rules
//   fullrules  Manual with every slot used
//   slowchange  changes are answered "still applying" (202); the outcome follows on the stream
//   refuse   the battery refuses every change
//   fresh    the server started minutes ago: no outages yet (the Server page)
//   quiet    the live log is empty;  logfail  the live log can't be read (500)
//   password a web password is set (current: venus-local), signed in;  envpass  it is WEB_PASSWORD in .env
//   envlogs  LOG_KEEP_HOURS is set in .env (48 h)
//   calm     no battery failures (Events shows the alerts alone)
//   envint   ntfy's address is set in .env (locked on the Integrations page)
// Changes are kept in memory per state until a page is opened again.
import { existsSync, readFileSync } from "node:fs";
import type { IncomingMessage, ServerResponse } from "node:http";
import { dirname, resolve } from "node:path";
import { fileURLToPath } from "node:url";
import type { Plugin } from "vite";
import type { Device, Energy, EventRow, Incident, Integration, LiveEvent, Outage, Rule, SamplePoint, Schedule, Session, BmsReading, Setting, ServerInfo, ServerSettings, SettingValue, SetupFinding, Status, WorkMode, CallerActivity, LogLine, LogPage } from "../src/api/types";

const ZONE = "Europe/Kyiv";
const REPO = resolve(dirname(fileURLToPath(import.meta.url)), "..", "..");
const H = 3_600_000;
const GARAGE = "0a1b2c3de4f5";
const HALL = "4b7e21c09a55";
const CAPACITY = 5120;

type State = "live" | "supply" | "pending" | "one" | "none" | "signin" | "first" | "down" | "slow" | "lost" | "manual" | "norules" | "fullrules" | "slowchange" | "refuse" | "fresh" | "quiet" | "logfail" | "password" | "envpass" | "envlogs" | "calm" | "envint";

const MANUAL: State[] = ["manual", "norules", "fullrules", "slowchange", "refuse"];
const EVERY: Rule["days"] = ["MONDAY", "TUESDAY", "WEDNESDAY", "THURSDAY", "FRIDAY", "SATURDAY", "SUNDAY"];
const RULES: Rule[] = [
  { slot: 0, start: "01:00", end: "06:00", days: EVERY, action: "Charge", powerW: 2500, enabled: true },
  { slot: 1, start: "07:00", end: "08:00", days: ["MONDAY", "WEDNESDAY", "FRIDAY"], action: "Charge", powerW: 1500, enabled: true },
  { slot: 2, start: "12:00", end: "14:00", days: ["SATURDAY", "SUNDAY"], action: "SelfConsumption", powerW: 0, enabled: false },
  { slot: 3, start: "17:00", end: "21:00", days: EVERY.slice(0, 5), action: "Discharge", powerW: 800, enabled: true },
];

/** What the fake batteries hold for one state, and the open streams to tell. */
interface World {
  mode: WorkMode;
  /** Garage's setting values by id. */
  values: Record<string, SettingValue>;
  names: Record<string, string>;
  removed: Set<string>;
  rules: Rule[];
  streams: Set<(e: LiveEvent, type: string) => void>;
}
const worlds = new Map<State, World>();
function world(state: State): World {
  let w = worlds.get(state);
  if (!w) {
    const rules = state === "norules" ? [] : state === "fullrules" ? Array.from({ length: 9 }, (_, slot) => ({ ...RULES[slot % 4]!, slot, start: `${String(slot * 2 + 1).padStart(2, "0")}:00`, end: `${String(slot * 2 + 2).padStart(2, "0")}:00` })) : structuredClone(RULES);
    const values: Record<string, SettingValue> = {
      UpsChargePower: 2500, DepthOfDischarge: 88, BackupPower: true, Bluetooth: true, LedLight: true, LocalApi: true, LocalApiPort: 30000,
      MaxChargePower: 2500, PowerClass: 800, MaxDischargePower: 800, PeakShaving: false, PeakShavingLimit: 1000, FanMode: false,
    };
    w = { mode: MANUAL.includes(state) ? "Manual" : "Ups", values, names: { [GARAGE]: "Garage", [HALL]: "Hall" }, removed: new Set(), rules, streams: new Set() };
    worlds.set(state, w);
  }
  return w;
}

/** The day's shape in hours before now, repeating every 24 h for the longer ranges. */
function garageAt(hoursAgo: number, state: State): { soc: number; gridIn: number; backup: number; activity: Status["activity"] } {
  const h = hoursAgo % 24;
  const supplyNow = state === "supply";
  if (h < 1.0 && !supplyNow) return { soc: 31 + (1 - h) * 49, gridIn: 2500, backup: 160, activity: "Charging" };
  if (h < 2.83) {
    if (supplyNow) return { soc: 100 - ((2.83 - h) / 2.83) * 17, gridIn: 0, backup: 310, activity: "Backup" };
    return { soc: 100 - ((2.83 - h) / 1.83) * 69, gridIn: 0, backup: 1930, activity: "Backup" };
  }
  if (h < 6.87) return { soc: 100, gridIn: 0, backup: 160, activity: "Bypass" };
  if (h < 8.67) return { soc: 12 + ((8.67 - h) / 1.8) * 88, gridIn: 2500, backup: 160, activity: "Charging" };
  if (h < 9.5) return { soc: 12, gridIn: 0, backup: 0, activity: "Standby" };
  if (h < 12.17) return { soc: 100 - ((12.17 - h) / 2.67) * 88, gridIn: 0, backup: 1690, activity: "Backup" };
  return { soc: 100, gridIn: 0, backup: 160, activity: "Bypass" };
}

const HALL_SILENT_H = 0.3;
const hallAt = (hoursAgo: number, state: State) => {
  const g = garageAt(hoursAgo, state === "supply" ? "live" : state);
  return { soc: 12 + (g.soc - 12) * 0.5, gridIn: g.gridIn ? 2000 : 0, backup: Math.round(g.backup * 0.5) };
};

function status(id: string, state: State, now: number): Status {
  const g = garageAt(0.001, state);
  if (id === HALL) {
    const h = hallAt(HALL_SILENT_H, state);
    return { ts: new Date(now - HALL_SILENT_H * H).toISOString(), soc: Math.round(h.soc), capacityWh: CAPACITY, storedWh: Math.round((h.soc / 100) * CAPACITY), mode: "Ups" };
  }
  const soc = Math.round(g.soc);
  return {
    ts: new Date(now).toISOString(),
    soc,
    activity: g.activity,
    storedWh: Math.round((g.soc / 100) * CAPACITY),
    capacityWh: CAPACITY,
    batteryW: g.gridIn ? g.gridIn - g.backup : -g.backup,
    gridW: -g.gridIn,
    backupW: g.backup,
    temperatureC: 24.0,
    wifiRssi: -64,
    reservePercent: 12,
    mode: world(state).mode,
    timeLeft: state === "supply" ? { kind: "untilReserve", minutes: 700, reservePercent: 12 } : { kind: "untilFull", minutes: 25 },
  };
}

function devices(state: State, now: number): Device[] {
  if (state === "none") return [];
  const garage: Device = { id: GARAGE, name: world(state).names[GARAGE]!, model: "Venus E 3.0", firmware: "148", online: true, status: status(GARAGE, state, now), modes: ["Manual", "Ups"], features: ["schedule", "clock"] };
  const hall: Device = { id: HALL, name: world(state).names[HALL]!, model: "Venus E 3.0", firmware: "148", online: false, status: status(HALL, state, now), modes: ["Manual", "Ups"], features: ["schedule", "clock"] };
  const all = state === "one" ? [garage] : [garage, hall];
  return all.filter((d) => !world(state).removed.has(d.id));
}

function samples(id: string, state: State, from: number, to: number, points: number): SamplePoint[] {
  const bucket = (to - from) / points;
  const out: SamplePoint[] = [];
  for (let t = Math.ceil(from / bucket) * bucket; t < to; t += bucket) {
    const hoursAgo = (to - (t + bucket / 2)) / H;
    if (id === HALL && hoursAgo < HALL_SILENT_H) continue;
    const v = id === HALL ? hallAt(hoursAgo, state) : garageAt(hoursAgo, state);
    out.push({
      ts: new Date(t).toISOString(), soc: v.soc, gridW: -v.gridIn, backupW: v.backup, batteryW: v.gridIn - v.backup,
      // Warmer while charging hard, a slow daily swing; the signal wobbles and dips now and then.
      temperatureC: Math.round((21 + 3 * Math.sin(t / (6 * H)) + (v.gridIn > 0 ? 4 : 0)) * 10) / 10,
      wifiRssi: Math.round(-63 + 5 * Math.sin(t / (5 * H)) - (Math.floor(t / H) % 17 === 0 ? 14 : 0)),
    });
  }
  return out;
}

/** The fake history begins here (its first sample), so Total has a start. */
const HISTORY_START = Date.UTC(2026, 8, 14) - 2 * H;
/** Kyiv in winter; the fake calendar doesn't need summer time. */
const ZONE_OFFSET = 2 * H;

/** One hour's energy from the sample day: charged from the grid, delivered through the backup socket (every 9th day has none recorded). */
function hourEnergy(t: number, now: number) {
  if (t < HISTORY_START || t >= now || Math.floor((t + ZONE_OFFSET) / (24 * H)) % 9 === 4) return null;
  const g = garageAt(((now - t) / H) % 24, "live");
  const supplying = g.activity === "Backup" || g.activity === "Discharging";
  // Days differ a little; some evenings the battery also feeds the house through the grid connection.
  const day = Math.floor((t + ZONE_OFFSET) / (24 * H));
  const scale = 0.75 + ((day * 37) % 10) / 20;
  const hour = Math.floor(((t + ZONE_OFFSET) / H) % 24);
  const house = day % 3 === 0 && hour >= 18 && hour < 21 ? 350 : 0;
  return { gridInWh: g.gridIn * scale, gridOutWh: house, backupWh: supplying ? g.backup * scale * 0.85 : 0 };
}

/** The energy endpoint: the period holding [date] in buckets of hours, days, months or years. */
function energyOf(period: string, date: string, now: number): Energy {
  const [y, m, d] = date.split("-").map(Number) as [number, number, number];
  const local = (yy: number, mm: number, dd: number) => Date.UTC(yy, mm - 1, dd) - ZONE_OFFSET;
  const [from, to, bucket] =
    period === "day" ? [local(y, m, d), local(y, m, d + 1), "hour"]
    : period === "month" ? [local(y, m, 1), local(y, m + 1, 1), "day"]
    : period === "year" ? [local(y, 1, 1), local(y + 1, 1, 1), "month"]
    : [HISTORY_START, now, "year"];
  const buckets = new Map<string, { start: string; gridInWh: number; gridOutWh: number; backupWh: number }>();
  for (let t = from; t < Math.min(to, now); t += H) {
    const e = hourEnergy(t, now);
    if (!e) continue;
    const at = new Date(t + ZONE_OFFSET);
    const start =
      bucket === "hour" ? t
      : bucket === "day" ? local(at.getUTCFullYear(), at.getUTCMonth() + 1, at.getUTCDate())
      : bucket === "month" ? local(at.getUTCFullYear(), at.getUTCMonth() + 1, 1)
      : local(at.getUTCFullYear(), 1, 1);
    const key = new Date(start).toISOString();
    const b = buckets.get(key) ?? { start: key, gridInWh: 0, gridOutWh: 0, backupWh: 0 };
    b.gridInWh += e.gridInWh;
    b.gridOutWh += e.gridOutWh;
    b.backupWh += e.backupWh;
    buckets.set(key, b);
  }
  const list = [...buckets.values()].map((b) => ({ ...b, gridInWh: Math.round(b.gridInWh), gridOutWh: Math.round(b.gridOutWh), backupWh: Math.round(b.backupWh) }));
  return {
    period, from: new Date(from).toISOString(), to: new Date(to).toISOString(),
    gridInWh: list.reduce((a, b) => a + b.gridInWh, 0), deliveredWh: list.reduce((a, b) => a + b.gridOutWh + b.backupWh, 0), buckets: list,
  };
}

/** A BMS reading at [t]: 16 cells around the charge's voltage, cell 7 a little high, four cell sensors. */
function bmsAt(t: number, now: number): BmsReading {
  const g = garageAt(((now - t) / H) % 24, "live");
  const base = 3200 + g.soc * 1.6;
  const cellsMv = Array.from({ length: 16 }, (_, i) => Math.round(base + Math.sin(i * 1.7 + t / H) * 6 + (i === 6 ? 22 + (g.soc > 95 ? 40 : 0) : 0)));
  const currentA = Math.round(((g.gridIn - g.backup) / 51.2) * 10) / 10;
  const warm = 21 + 3 * Math.sin(t / (6 * H)) + (g.gridIn > 0 ? 4 : 0);
  return {
    ts: new Date(t).toISOString(), voltageV: Math.round(cellsMv.reduce((a, b) => a + b, 0)) / 1000, currentA, soc: Math.round(g.soc), capacityWh: CAPACITY,
    chargeVoltageV: 55.2, bmsTempC: Math.round((warm + 2) * 10) / 10, mosfetTempC: Math.round((warm + 6 + Math.abs(currentA) / 6) * 10) / 10,
    cellTempsC: [0, 1, 2, 3].map((i) => Math.round((warm - 1 + i * 0.6) * 10) / 10), cellsMv,
  };
}

function outages(state: State, from: number, now: number): Outage[] {
  const out: Outage[] = [];
  for (let d = 0; d * 24 * H < now - from + 24 * H; d++) {
    const at = (h: number) => new Date(now - (h + d * 24) * H).toISOString();
    out.push({ from: at(12.17), to: at(8.67), toKnown: true });
    if (d === 0 && state === "supply") out.push({ from: at(2.83), toKnown: true });
    else out.push({ from: at(2.83), to: at(1.0), toKnown: true });
  }
  return out.filter((o) => Date.parse(o.to ?? new Date(now).toISOString()) >= from);
}

function events(id: string, state: State, from: number, now: number, limit: number): EventRow[] {
  const out: EventRow[] = [];
  let n = 1;
  const add = (hoursAgo: number, kind: string, severity: EventRow["severity"], params: Record<string, string>) =>
    out.push({ id: n++, deviceId: id, ts: new Date(now - hoursAgo * H).toISOString(), kind, severity, title: `${kind}`, message: "", params });
  const name = id === HALL ? "Hall" : "Garage";
  if (id === HALL) add(HALL_SILENT_H - 10 / 60, "Offline", "warning", { name, minutes: "10" });
  for (let d = 0; d < 31; d++) {
    const o = d * 24;
    if (!(d === 0 && state === "supply")) add(o + 1.0, "GridBack", "info", { name });
    add(o + 2.83, "GridLost", "info", { name });
    add(o + 8.67, "GridBack", "info", { name });
    add(o + 9.75, "LowBattery", "warning", { name, soc: "20" });
    add(o + 12.17, "GridLost", "info", { name });
  }
  // A load too big for the battery off-grid, in today's second outage: the output is cut for a minute.
  add(2.5, "ProtectionTrip", "warning", { name, flag: "ei", code: "1200000080", was: "80", fault: "12" });
  add(2.5 - 1 / 60, "ProtectionCleared", "info", { name, flag: "ei", code: "80", was: "1200000080" });
  // A battery failure as the hub stores it (no values; the failures list tells it), and one event stored before values were kept.
  // With more than one battery the real server stores it without a battery, so only "one" lists it here.
  if (state === "one") add(2 * 24 + 3, "battery-incident", "warning", {});
  add(40 * 24, "LowBattery", "warning", {});
  return out.filter((e) => Date.parse(e.ts) >= from).sort((a, b) => Date.parse(b.ts) - Date.parse(a.ts)).slice(0, limit);
}

/** Two battery failures in the server's shape (one restart, one stopped answering); none in `calm`. */
function incidents(state: State, now: number): Incident[] {
  if (state === "calm" || state === "none") return [];
  const id = (at: number) => new Date(at).toISOString().slice(0, 19).replace(/:/g, "-");
  const summary = (at: string, restarted: boolean) =>
    [
      `# Battery incident ${at}`,
      "",
      "**Why recorded:** the battery stopped answering status requests on the broker",
      "**Last answer:** 02:11:48 (cd=1, soc 41 %)",
      "**First unanswered request:** 02:12:03",
      restarted ? "**Restarted:** yes (startup time request at 02:13:20)" : "**Restarted:** no startup time request seen: a network drop, not a restart",
      "**Answering again:** 02:14:05",
      "",
      "## Last status before",
      "cd=1,pe=41,vv=148,grd_t=6,grd_o=0,bc=7843,bs=9210",
      "UPS slot: 0:00-23:59, every day",
      "",
      "## The 30 minutes before (UTC)",
      "- Commands to the battery over MQTT: none",
      "- Hub's status requests: every 15 s, the last answered at 02:11:48",
      "  - 02:12:03 cd=01 (no answer)",
      "- HTTP calls: 02:05:11 POST /app/neng/v2/report (1240 B)",
      "- Local API (UDP): none",
      "",
      "Full log of the window: log.jsonl",
    ].join("\n");
  const a = now - 2 * 24 * H - 3 * H;
  const b = now - 9 * 24 * H;
  return [
    { id: id(a), summary: summary(new Date(a).toISOString(), true) },
    { id: id(b), summary: summary(new Date(b).toISOString(), false) },
  ];
}

/** Garage's settings as the server lists them over MQTT; "pending": UPS power and the light on their way. */
function settings(state: State): Setting[] {
  const v = world(state).values;
  const pending = (value: SettingValue) => (state === "pending" ? { pending: value } : {});
  const watts = (id: string, min: number, max: number) => ({ id, kind: "number" as const, value: v[id], readable: true, unit: "W", min, max, step: 50 });
  return [
    { ...watts("UpsChargePower", 100, 2500), ...pending(2000) },
    { id: "DepthOfDischarge", kind: "number", value: v.DepthOfDischarge, readable: true, unit: "%", min: 30, max: 88, step: 1 },
    { id: "BackupPower", kind: "toggle", value: v.BackupPower, readable: true },
    // Over MQTT the battery doesn't report it: the last value sent.
    { id: "Bluetooth", kind: "toggle", value: v.Bluetooth, readable: false },
    { id: "LedLight", kind: "toggle", value: v.LedLight, readable: true, ...pending(false) },
    { id: "LocalApi", kind: "toggle", value: v.LocalApi, readable: true },
    { id: "LocalApiPort", kind: "number", value: v.LocalApiPort, readable: true, min: 1024, max: 65535, step: 1 },
    watts("MaxChargePower", 0, 2500),
    { id: "PowerClass", kind: "choice", value: v.PowerClass, readable: true, unit: "W", options: [800, 2500] },
    watts("MaxDischargePower", 0, 2500),
    { id: "PeakShaving", kind: "toggle", value: v.PeakShaving, readable: false },
    { ...watts("PeakShavingLimit", 0, 2500), readable: false },
    { id: "FanMode", title: "Fan", kind: "toggle", value: v.FanMode, readable: true },
  ];
}

const setup = (state: State): SetupFinding[] => [
  { id: "cloud", state: "ok", title: "", detail: "" },
  { id: "time", state: "ok", title: "", detail: "" },
  { id: "uploads", state: state === "none" ? "warn" : "ok", title: "", detail: "" },
  { id: "broker", state: state === "none" ? "fail" : "ok", title: "", detail: "" },
  { id: "history", state: state === "none" ? "warn" : "ok", title: "", detail: "" },
];

/** The live log: one line a second since ten minutes before the fake server started, the same line for the same seq. */
const LOG_START = Date.now() - 10 * 60_000;
const STATUS = "cd=1,p1=0,p2=0,w1=0,w2=0,pe=76,vv=148,sv=9,cs=0,cd=0,am=0,o1=0,o2=0,do=88,lv=800,cj=2,kn=4130,g1=0,g2=0,b1=0,b2=0,md=0,d1=1,e1=0:0,f1=23:59,h1=127,bc=7843,bs=9210,pt=8031,it=7012,m1=0,m2=0,m3=0,m4=0,lmo=1931,lmi=1920,lmf=0,c0=255,c1=255,c2=255,tc_dis=1,uv=148,bl=1,ld=1,ps=0,pn=0,grd_t=6,grd_o=1,wifi_r=-58";
function logLine(seq: number): LogLine {
  const ts = new Date(LOG_START + seq * 1000).toISOString();
  const garage = `marstek_energy/VNSE3-0/App/${GARAGE}/ctrl`;
  const back = `marstek_energy/VNSE3-0/device/${GARAGE}/ctrl`;
  const lines: [string, string][] = [
    ["mqtt", `mqtt   ${garage} cd=01`],
    ["mqtt", `mqtt   ${back} ${STATUS}`],
    ["hub", `hub: found Garage (${GARAGE}) at 192.168.0.50`],
    ["mqtt", `mqtt   marstek_energy/VNSE3-0/App/${HALL}/ctrl cd=01`],
    ["http", "http TIME   /prod/api/v1/getDateInfoeu from 192.168.0.50 -> 2026-12-09 14:20:05"],
    ["mqtt", `mqtt   ${garage} cd=01`],
    ["mqtt", `mqtt   ${back} ${STATUS}`],
    ["http", "http ACCEPT POST /app/neng/v2/report from 192.168.0.50 (1240 B)"],
    ["hub", "hub: recording Garage, Hall from the MQTT status; local API not polled (HUB_LOCAL_API=1 to poll it)"],
  ];
  const [source, text] = lines[seq % lines.length]!;
  return { seq, ts, source, text };
}

function log(state: State, after: number, limit: number, now: number): LogPage {
  if (state === "quiet") return { lines: [], next: after };
  const last = Math.floor((now - LOG_START) / 1000);
  // As the server's ring: the newest 3000 lines are kept.
  const from = after <= 0 || after > last ? Math.max(1, last - limit + 1) : Math.max(after + 1, last - 2999);
  const to = Math.min(last, from + limit - 1);
  const lines = to >= from ? Array.from({ length: to - from + 1 }, (_, i) => logLine(from + i)) : [];
  return { lines, next: lines.length ? to : after };
}

/** The integrations as the server keeps them: stored values (secrets too; never sent back), on/off; `envint` sets ntfy's address in .env. */
const FIELDS: Record<string, { name: string; secret?: boolean; required?: boolean; default?: string }[]> = {
  homeassistant: [{ name: "HA_MQTT_URL", required: true }, { name: "HA_MQTT_USER" }, { name: "HA_MQTT_PASSWORD", secret: true }, { name: "HA_DISCOVERY_PREFIX", default: "homeassistant" }, { name: "HA_TOPIC_PREFIX", default: "venus-local" }, { name: "HA_ALLOW_RISKY" }],
  "homeassistant-webhook": [{ name: "HA_WEBHOOK_URL", secret: true, required: true }],
  ntfy: [{ name: "NTFY_URL", secret: true, required: true }, { name: "NTFY_TOKEN", secret: true }],
  pushover: [{ name: "PUSHOVER_TOKEN", secret: true, required: true }, { name: "PUSHOVER_USER", secret: true, required: true }],
  telegram: [{ name: "TELEGRAM_BOT_TOKEN", secret: true, required: true }, { name: "TELEGRAM_CHAT_ID", required: true }],
};
const stored = new Map<string, string>(Object.entries({
  TELEGRAM_BOT_TOKEN: "123:abc", TELEGRAM_CHAT_ID: "-100200300", HA_MQTT_URL: "tcp://homeassistant.local:1883", HA_MQTT_USER: "venus", HA_MQTT_PASSWORD: "secret", NTFY_URL: "https://ntfy.sh/garage-battery", NTFY_TOKEN: "tk_x" }));
const off = new Set<string>();
const alertKinds: Record<string, boolean> = { LowBattery: true, BatteryRecovered: true, Offline: true, BackOnline: true, BatteryFailure: true, GridLost: true, GridBack: true, ProtectionTrip: true, ProtectionCleared: true };
const since = new Date(Date.now() - 3 * H).toISOString();

function integrationOf(id: string, state: State): Integration {
  const env = (name: string) => (state === "envint" && name === "NTFY_URL" ? "https://ntfy.sh/from-env" : undefined);
  const value = (name: string) => env(name) ?? stored.get(name);
  const fields = FIELDS[id]!.map((f) => ({ name: f.name, secret: !!f.secret, required: !!f.required, locked: env(f.name) !== undefined, set: value(f.name) !== undefined, value: f.secret ? undefined : value(f.name), default: f.default }));
  const configured = FIELDS[id]!.filter((f) => f.required).every((f) => value(f.name) !== undefined);
  const enabled = !off.has(id);
  if (!configured) return { id, configured, text: "Not configured", since, enabled, fields };
  if (!enabled) return { id, configured, text: "Switched off", since, enabled, fields };
  if (id === "homeassistant") return { id, configured, ok: true, text: `Connected to ${value("HA_MQTT_URL")}`, since, enabled, fields };
  if (id === "ntfy") return { id, configured, ok: false, text: "The last alert couldn't be sent to ntfy.sh: HTTP 403", since, enabled, fields };
  if (id === "telegram") return { id, configured, ok: true, text: "Sends alerts to api.telegram.org", since, enabled, fields };
  if (id === "pushover") return { id, configured, ok: true, text: "Sends alerts to api.pushover.net", since, enabled, fields };
  return { id, configured, ok: true, text: "Sends alerts to homeassistant.local", since, enabled, fields };
}

/** Raw logs kept (LOG_KEEP_HOURS): changed in the page; `envlogs` sets it in .env (48 h, locked). */
let logKeepHours = 24;
const serverSettings = (state: State): ServerSettings => ({
  logKeepHours: state === "envlogs" ? { value: 48, locked: true, min: 1, max: 2160 } : { value: logKeepHours, locked: false, min: 1, max: 2160 },
});

/** The server: up since last night; `fresh` started minutes ago with nothing recorded down yet. */
function serverInfo(state: State, now: number): ServerInfo {
  const at = (ms: number) => new Date(now - ms).toISOString();
  const fresh = state === "fresh";
  const outages = fresh
    ? []
    : [
        { from: at(15 * H + 40_000), to: at(15 * H), seconds: 40, clean: true },
        { from: at(9 * 24 * H + 72 * 60_000), to: at(9 * 24 * H), seconds: 72 * 60, clean: false },
        { from: at(12 * 24 * H + 25 * 60_000), to: at(12 * 24 * H), seconds: 25 * 60, clean: true },
        { from: at(21 * 24 * H + 3 * H), to: at(21 * 24 * H), seconds: 3 * 3600, clean: false },
      ];
  return {
    version: "4cd2844e0b5d1a7f3c9b2e8d6a4f1c0b9e7d5a3f",
    startedAt: at(fresh ? 6 * 60_000 : 15 * H),
    zone: ZONE,
    cloud: true,
    broker: true,
    historyStore: "SQLite",
    historyBytes: fresh ? 180_000 : 41_800_000,
    logBytes: fresh ? 52_000 : 63_400_000,
    dataBytes: fresh ? 240_000 : 118_300_000,
    availability: {
      recordedSince: at(fresh ? 6 * 60_000 : 27 * 24 * H),
      // The outages listed above: 40 s this week; 4 h 38 min in 30 days.
      last7Days: fresh ? 1 : 0.99993,
      last30Days: fresh ? 1 : 0.99357,
      outages,
    },
  };
}

/** The batteries' calls: Garage and Hall, then the vendor app on a phone; none before a battery is found. */
function activity(state: State, now: number): CallerActivity[] {
  const at = (ms: number) => new Date(now - ms).toISOString();
  const phone: CallerActivity = { address: "192.168.0.77", lastTimeRequest: at(70 * 60_000) };
  if (state === "none") return [];
  const garage: CallerActivity = {
    deviceId: GARAGE, name: "Garage", address: "192.168.0.50", modelCode: "VNSE3-0", firmware: 148,
    lastTimeRequest: at(4 * 60_000), timeRequestEverySeconds: 600, lastUpload: at(2 * 60_000), uploadEverySeconds: 300,
    lastBrokerStatus: at(10_000), brokerOnline: true,
  };
  const hall: CallerActivity = {
    deviceId: HALL, name: "Hall", address: "192.168.0.51", modelCode: "VNSE3-0", firmware: 151,
    lastTimeRequest: at(3 * H), timeRequestEverySeconds: 600, lastUpload: at(3 * H), uploadEverySeconds: 300,
    lastBrokerStatus: at(3 * H), brokerOnline: false,
  };
  return state === "one" ? [garage] : [garage, hall, phone];
}

export function mockApi(): Plugin {
  const auth = { signedIn: false, passwordSet: false };
  return {
    name: "venus-mock-api",
    configureServer(server) {
      server.middlewares.use(async (req: IncomingMessage, res: ServerResponse, next) => {
        const url = new URL(req.url ?? "/", "http://mock");
        // Opening a page starts the state's battery afresh; reconnects within a visit keep it.
        if (req.headers["sec-fetch-mode"] === "navigate") worlds.delete((url.searchParams.get("state") ?? "live") as State);
        // The licence texts the venus-web image serves, from the repository.
        const licence = /^\/licenses\/([\w-]+(?:\.[\w-]+)*)$/.exec(url.pathname);
        if (licence) {
          const name = licence[1]!;
          const file = name === "THIRD_PARTY_NOTICES.md" ? resolve(REPO, name) : resolve(REPO, "LICENSES", name);
          if (!existsSync(file)) return next();
          res.setHeader("Content-Type", "text/plain; charset=utf-8");
          return res.end(readFileSync(file));
        }
        if (!url.pathname.startsWith("/api/")) return next();
        const state = (new URL(req.headers.referer ?? "http://mock/").searchParams.get("state") ?? "live") as State;
        const now = Date.now();
        const json = (body: unknown, code = 200) => {
          res.statusCode = code;
          res.setHeader("Content-Type", "application/json");
          res.end(JSON.stringify(body));
        };
        const body = async () => {
          let text = "";
          for await (const chunk of req) text += chunk;
          return JSON.parse(text || "{}") as Record<string, string>;
        };
        if (state === "slow") await new Promise((r) => setTimeout(r, 2500));
        if (state === "down") return json({ error: "Bad gateway" }, 502);

        // "password" and "envpass" open signed in with a password set (in .env for "envpass").
        const preSigned = state === "password" || state === "envpass";
        const required = state === "signin" || preSigned || (state === "first" && auth.passwordSet);
        const signedIn = auth.signedIn || preSigned;
        const path = url.pathname;
        const q = (k: string) => url.searchParams.get(k);

        if (path === "/api/v2/session") {
          if (req.method === "POST") {
            const { secret } = await body();
            if (secret !== "venus-local") return json({ error: "Wrong token or password" }, 401);
            auth.signedIn = true;
            return json({ required: true, signedIn: true, canSetPassword: false } satisfies Session);
          }
          if (req.method === "DELETE") return (auth.signedIn = false), (res.statusCode = 204), res.end();
          const canSetPassword = state === "first" && !auth.passwordSet;
          const passwordSet = state === "signin" || preSigned || auth.passwordSet;
          return json({ required, signedIn: !required || signedIn, canSetPassword, passwordSet, passwordLocked: state === "envpass" } satisfies Session);
        }
        if (path === "/api/v2/session/password" && req.method === "PUT") {
          const { current, password } = await body();
          if (state === "envpass") return json({ error: "The password is set in .env" }, 409);
          if (current !== "venus-local") return json({ error: "Wrong password" }, 401);
          if ((password ?? "").length < 8) return json({ error: "At least 8 characters" }, 400);
          return json({ required: true, signedIn: true, canSetPassword: false, passwordSet: true, passwordLocked: false } satisfies Session);
        }
        if (path === "/api/v2/session/password") {
          const { password } = await body();
          if ((password ?? "").length < 8) return json({ error: "At least 8 characters" }, 400);
          if (state !== "first" || auth.passwordSet) return json({ error: "A password is set already" }, 409);
          auth.passwordSet = auth.signedIn = true;
          return json({ required: true, signedIn: true, canSetPassword: false } satisfies Session);
        }
        if (path === "/api/v1/health") return json({ ok: true, zone: ZONE });
        if (required && !signedIn) return json({ error: "missing or wrong token" }, 401);

        // "lost": the page loaded, then the stream stopped answering (the server went away mid-visit).
        if (path === "/api/v2/events" && state === "lost") return json({ error: "Bad gateway" }, 502);
        if (path === "/api/v2/events") {
          res.setHeader("Content-Type", "text/event-stream");
          res.setHeader("Cache-Control", "no-cache");
          const send = (e: LiveEvent | Record<string, never>, type: string) => res.write(`event: ${type}\ndata: ${JSON.stringify(e)}\n\n`);
          for (const d of devices(state, now)) {
            send({ type: "status", deviceId: d.id, ts: d.status!.ts, status: d.status }, "status");
            send({ type: "online", deviceId: d.id, ts: new Date(now).toISOString(), online: d.online }, "online");
          }
          const ticks = setInterval(() => {
            const g = devices(state, Date.now())[0];
            if (g) send({ type: "status", deviceId: g.id, ts: g.status!.ts, status: g.status }, "status");
          }, 15_000);
          const pings = setInterval(() => send({}, "ping"), 20_000);
          world(state).streams.add(send);
          req.on("close", () => (clearInterval(ticks), clearInterval(pings), world(state).streams.delete(send)));
          return;
        }
        if (path === "/api/v2/devices") return json(devices(state, now));

        // Changes, as the server answers them: after a moment, or (slowchange) "still applying" and the
        // outcome on the stream; refuse: the battery says no.
        const w = world(state);
        const tell = (e: LiveEvent, type: string) => w.streams.forEach((send) => send(e, type));
        const change = (id: string, subject: string, apply: () => void) => {
          const finish = (ok: boolean) => {
            if (ok) apply();
            tell({ type: "change", deviceId: id, ts: new Date().toISOString(), subject, ok }, "change");
          };
          if (state === "refuse") return void setTimeout(() => (finish(false), json({ ok: false, error: "The battery didn't accept the change" }, 409)), 1200);
          if (state === "slowchange") return void setTimeout(() => (json({ ok: false, error: "Still being applied" }, 202), setTimeout(() => finish(true), 4000)), 2000);
          setTimeout(() => (finish(true), json({ ok: true })), 1500);
        };
        const garageStatus = (id: string) => {
          const d = devices(state, Date.now()).find((x) => x.id === id);
          if (d?.status) tell({ type: "status", deviceId: id, ts: d.status.ts, status: d.status }, "status");
        };
        const c = path.match(/^\/api\/v2\/devices\/([^/]+)(?:\/(mode|settings\/(\w+)|schedule|schedule\/rules\/(\d+)|details|name|clock\/sync))?$/);
        if (c) {
          const [, id, what, setting, slot] = c;
          // As the server: only batteries it controls.
          if (!devices(state, now).some((d) => d.id === id)) return json({ error: "No battery with this id is controlled through the hub" }, 404);
          if (what === undefined && req.method === "DELETE") return setTimeout(() => (w.removed.add(id!), (res.statusCode = 204), res.end()), 800);
          if (what === "details") {
            return json({ id: id!, name: w.names[id!]!, model: "Venus E 3.0", firmware: [{ part: "Control", version: "148" }, { part: "Battery (BMS)", version: "114" }, { part: "Inverter", version: "117" }], properties: { SerialNumber: "VNSE3A2501234", WifiNetwork: "home", WifiSignal: "-64 dBm", IpAddress: "192.168.0.111", BluetoothAddress: "0A:1B:2C:3D:E4:F5" } });
          }
          if (what === "name" && req.method === "PUT") {
            const name = (await body()).name?.trim() ?? "";
            if (name.length < 1 || name.length > 60) return json({ error: "name: 1 to 60 characters" }, 400);
            w.names[id!] = name;
            return setTimeout(() => json(devices(state, Date.now()).find((d) => d.id === id)), 600);
          }
          if (what === "clock/sync" && req.method === "POST") return change(id!, "clock", () => undefined);
          if (what === "schedule") {
            return json({ rules: w.rules, maxRules: 9, chargePowerW: { min: 100, max: 2500 }, dischargePowerW: { min: 100, max: 800 }, powerStepW: 50 } satisfies Schedule);
          }
          if (what === "mode" && req.method === "PUT") {
            const { mode } = (await body()) as { mode: WorkMode };
            return change(id!, "mode", () => {
              w.mode = mode;
              tell({ type: "mode", deviceId: id!, ts: new Date().toISOString(), mode }, "mode");
              garageStatus(id!);
            });
          }
          if (setting !== undefined && req.method === "PUT") {
            const { value } = (await body()) as unknown as { value: SettingValue };
            return change(id!, `setting:${setting}`, () => {
              w.values[setting] = value;
              tell({ type: "setting", deviceId: id!, ts: new Date().toISOString(), setting: settings(state).find((x) => x.id === setting) }, "setting");
            });
          }
          if (slot !== undefined && req.method === "PUT") {
            const rule = { ...((await body()) as unknown as Rule), slot: Number(slot) };
            return change(id!, `rule:${slot}`, () => (w.rules = [...w.rules.filter((r) => r.slot !== rule.slot), rule]));
          }
          if (slot !== undefined && req.method === "DELETE") {
            return change(id!, `rule:${slot}`, () => (w.rules = w.rules.filter((r) => r.slot !== Number(slot))));
          }
        }
        if (path === "/api/v2/setup") return json(setup(state));
        if (path === "/api/v2/server") return json(serverInfo(state, now));
        if (path === "/api/v2/activity") return json(activity(state, now));
        if (path === "/api/v2/server/settings/logKeepHours" && req.method === "PUT") {
          const value = Number((await body()).value);
          if (state === "envlogs") return json({ error: "LOG_KEEP_HOURS is set in .env" }, 409);
          if (!(value >= 1 && value <= 2160)) return json({ error: "From 1 to 2160 hours" }, 400);
          logKeepHours = value;
          return setTimeout(() => json(serverSettings(state)), 600);
        }
        if (path === "/api/v2/server/settings") return json(serverSettings(state));
        if (path === "/api/v2/integrations") return json(Object.keys(FIELDS).sort().map((id) => integrationOf(id, state)));
        const integration = path.match(/^\/api\/v2\/integrations\/([\w-]+)(\/test)?$/);
        if (integration && FIELDS[integration[1]!]) {
          const id = integration[1]!;
          if (integration[2]) {
            const ok = id !== "ntfy";
            const host: Record<string, string> = { telegram: "api.telegram.org", pushover: "api.pushover.net", "homeassistant-webhook": "homeassistant.local" };
            const text = ok ? (id === "homeassistant" ? `Connected to ${stored.get("HA_MQTT_URL") ?? ""}` : `Sent to ${host[id] ?? id}`) : "Couldn't send to ntfy.sh: HTTP 403";
            return setTimeout(() => json({ ok, text }), 900);
          }
          const change = (await body()) as unknown as { enabled?: boolean; values?: Record<string, string>; clear?: string[] };
          change.clear?.forEach((name) => stored.delete(name));
          const values = change.values ?? {};
          if (state === "envint" && "NTFY_URL" in values && values.NTFY_URL !== "") return json({ error: "Set in .env" }, 409);
          for (const [name, v] of Object.entries(values)) {
            const secret = FIELDS[id]!.find((f) => f.name === name)?.secret;
            if (secret && v === "") continue;
            if (v.trim() === "") stored.delete(name);
            else stored.set(name, v.trim());
          }
          if (change.enabled === false) off.add(id);
          if (change.enabled === true) off.delete(id);
          return setTimeout(() => json(integrationOf(id, state)), 700);
        }
        if (path === "/api/v2/alerts/kinds" && req.method === "PUT") {
          Object.assign(alertKinds, await body());
          return setTimeout(() => json(alertKinds), 500);
        }
        if (path === "/api/v2/alerts/kinds") return json(alertKinds);
        if (path === "/api/v2/support") {
          res.setHeader("Content-Type", "application/zip");
          res.setHeader("Content-Disposition", 'attachment; filename="venus-local-support-fake.zip"');
          // An empty zip: the end-of-directory record alone.
          return res.end(Buffer.from([0x50, 0x4b, 0x05, 0x06, ...new Array<number>(18).fill(0)]));
        }
        if (path === "/api/v1/log" && state === "logfail") return json({ error: "log unavailable" }, 500);
        if (path === "/api/v1/log") return json(log(state, Number(q("after") ?? 0), Math.min(1000, Number(q("limit") ?? 300)), now));

        const latest = path.match(/^\/api\/v1\/devices\/([^/]+)\/bms\/latest$/);
        if (latest) return latest[1] === HALL ? json({ error: "no BMS reading for this device" }, 404) : json(bmsAt(now - 2 * 60_000, now));
        const m = path.match(/^\/api\/(?:v1|v2)\/devices\/([^/]+)\/(\w+)$/);
        if (m) {
          const [, id, what] = m;
          const from = Date.parse(q("from") ?? new Date(now - 24 * H).toISOString());
          const to = Date.parse(q("to") ?? new Date(now).toISOString());
          if (what === "settings") return json(settings(state));
          if (what === "samples") return json(samples(id!, state, from, to, Number(q("points") ?? 96)));
          if (what === "outages") return json(id === HALL ? outages("live", from, now) : outages(state, from, to));
          if (what === "energy") {
            // The dashboard's "today" keeps its fixed figures; the statistics ask for a date.
            if (!q("date")) {
              const supply = state === "supply";
              return json({ period: "day", from: "", to: "", gridInWh: supply ? 4500 : 7000, deliveredWh: supply ? 5380 : 8030, buckets: [] } satisfies Energy);
            }
            return json(energyOf(q("period") ?? "day", q("date")!, now));
          }
          if (what === "bms") {
            if (id === HALL) return json([]);
            const points = Math.min(300, Number(q("points") ?? 300));
            const step = (to - from) / points;
            return json(Array.from({ length: points }, (_, i) => bmsAt(from + i * step, now)));
          }
        }
        if (path === "/api/v1/incidents") return json(incidents(state, now));
        if (path === "/api/v1/events") return json(events(q("device") ?? GARAGE, state, Date.parse(q("from") ?? "1970-01-01"), now, Number(q("limit") ?? 50)));
        return json({ error: "Not in the mock" }, 404);
      });
    },
  };
}

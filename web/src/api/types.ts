// The server's wire format, as in core/hubapi (HubDtos.kt, DeviceApiDtos.kt) and docs/api-v2.yaml.
// Times are ISO-8601 instants (UTC); powers in W, energies in Wh.

export type Activity = "Standby" | "Charging" | "Discharging" | "Backup" | "Sleeping" | "Updating" | "Bypass";
export type WorkMode = "SelfConsumption" | "Manual" | "Ups" | "AiOptimization" | "Passive";

export interface TimeLeft {
  kind: "untilFull" | "untilReserve" | "atReserve";
  minutes?: number;
  reservePercent?: number;
}

export interface Status {
  ts: string;
  soc: number;
  activity?: Activity;
  storedWh?: number;
  capacityWh?: number;
  /** Cell side: + charging, − discharging. */
  batteryW?: number;
  /** Grid side: − charging, + delivering. */
  gridW?: number;
  backupW?: number;
  solarW?: number;
  temperatureC?: number;
  wifiRssi?: number;
  /** 100 − usable capacity: what the battery keeps. */
  reservePercent?: number;
  mode?: WorkMode;
  timeLeft?: TimeLeft;
}

export interface Device {
  id: string;
  name: string;
  model: string;
  firmware?: string;
  /** The battery answers over the server's MQTT link. */
  online: boolean;
  status?: Status;
  modes: WorkMode[];
  features: string[];
}

export type SettingValue = boolean | number | string;

export interface Setting {
  id: string;
  title?: string;
  kind: "toggle" | "number" | "choice";
  value?: SettingValue;
  /** The value being applied while a change waits. */
  pending?: SettingValue;
  /** False when the battery can't report it; `value` is then the last one sent. */
  readable: boolean;
  unit?: string;
  min?: number;
  max?: number;
  step?: number;
  /** A choice's values. */
  options?: number[];
}

/** Firmware parts, addresses and network of one battery; properties only what's known. */
export interface DeviceDetails {
  id: string;
  name: string;
  model: string;
  firmware: { part: string; version: string }[];
  properties: Partial<Record<"SerialNumber" | "WifiNetwork" | "WifiSignal" | "IpAddress" | "BluetoothAddress" | "WifiMac", string>>;
}

export interface Session {
  required: boolean;
  signedIn: boolean;
  canSetPassword: boolean;
  /** A web password exists (it can be changed), and whether WEB_PASSWORD in .env sets it. */
  passwordSet?: boolean;
  passwordLocked?: boolean;
}

/** One setting of an integration by its environment name; a secret's value is never sent, only whether it is set. */
export interface IntegrationField {
  name: string;
  secret: boolean;
  required: boolean;
  locked: boolean;
  set: boolean;
  value?: string;
  /** What applies while it is empty. */
  default?: string;
}

/** GET /api/v2/integrations: how one is doing, and its settings. */
export interface Integration {
  id: string;
  configured: boolean;
  ok?: boolean;
  text: string;
  since: string;
  enabled?: boolean;
  fields?: IntegrationField[];
}

/** GET /api/v2/server/settings: what the page may change; locked while .env sets it. */
export interface ServerSetting {
  value: number;
  locked: boolean;
  min: number;
  max: number;
}

export interface ServerSettings {
  logKeepHours: ServerSetting;
}

export interface Health {
  ok: boolean;
  zone: string;
}

export interface SetupFinding {
  id: string;
  state: "ok" | "warn" | "fail" | "off";
  title: string;
  detail: string;
}

/** GET /api/v1/log: one line of the server's live log (kept in memory, the newest 3000). */
export interface LogLine {
  seq: number;
  ts: string;
  /** "mqtt", "http", "hub" or "other". */
  source: string;
  text: string;
}

export interface LogPage {
  lines: LogLine[];
  /** The `after` for the next page. */
  next: number;
}

/** GET /api/v2/server: the server itself and when it was down. */
export interface ServerInfo {
  version: string;
  startedAt: string;
  zone: string;
  cloud: boolean;
  broker: boolean;
  historyStore: "SQLite" | "PostgreSQL";
  historyBytes?: number | null;
  dataBytes?: number | null;
  /** The raw logs alone (hourly cloud-*.jsonl files). */
  logBytes?: number | null;
  availability: {
    recordedSince?: string;
    last7Days?: number;
    last30Days?: number;
    /** Newest first, at most 50; clean: stopped on purpose (restart, update). */
    outages?: { from: string; to: string; seconds: number; clean: boolean }[];
  };
  /** The second server for the same batteries; absent without one. */
  peer?: { url: string; batteriesHere: boolean; reachable: boolean; lastContact?: string; version?: string; problem?: string; catchingUp: boolean; clockAheadMillis?: number };
  sharedAddress?: string;
}

/** GET /api/v2/activity: a recorded battery's calls (with deviceId), or another caller's. */
export interface CallerActivity {
  deviceId?: string;
  name?: string;
  address?: string;
  modelCode?: string;
  firmware?: number;
  lastTimeRequest?: string;
  timeRequestEverySeconds?: number;
  lastUpload?: string;
  uploadEverySeconds?: number;
  lastBrokerStatus?: string;
  brokerOnline?: boolean;
}

export interface SamplePoint {
  ts: string;
  soc?: number;
  batteryW?: number;
  gridW?: number;
  backupW?: number;
  wifiRssi?: number;
  /** The warmest cell sensor the battery reports. */
  temperatureC?: number;
}

/** One reading of the battery's management system (history: averages per bucket). */
export interface BmsReading {
  ts: string;
  voltageV?: number;
  /** + charging, − discharging. */
  currentA?: number;
  soc?: number;
  capacityWh?: number;
  chargeVoltageV?: number;
  bmsTempC?: number;
  /** The power switches. */
  mosfetTempC?: number;
  cellTempsC: number[];
  cellsMv: number[];
  errorCode?: number;
  warningCode?: number;
}

export type Period = "day" | "month" | "year" | "total";

export interface EnergyBucket {
  start: string;
  gridInWh: number;
  gridOutWh: number;
  backupWh: number;
}

/** A grid outage. No [to]: still running. [toKnown] false: the data stops at [to]; when the grid came back is unknown. */
export interface Outage {
  from: string;
  to?: string;
  toKnown: boolean;
}

export interface Energy {
  period: string;
  from: string;
  to: string;
  /** Charged from the grid. */
  gridInWh: number;
  /** Delivered through the grid connection and the backup socket. */
  deliveredWh: number;
  buckets: EnergyBucket[];
}

/** GET /api/v1/incidents: a battery failure the server recorded; [summary] is its English Markdown report. */
export interface Incident {
  id: string;
  summary: string;
}

export interface EventRow {
  id: number;
  deviceId?: string;
  ts: string;
  kind: string;
  severity: "info" | "warning";
  title: string;
  message: string;
  params?: Record<string, string>;
}

export interface Alert {
  deviceId?: string;
  deviceName?: string;
  kind: string;
  severity: string;
  title: string;
  message: string;
  at: string;
  params?: Record<string, string>;
}

/** One message of `/api/v2/events`; the SSE event name is `type`. */
export interface LiveEvent {
  type: "status" | "online" | "mode" | "setting" | "change" | "alert";
  deviceId: string | null;
  ts: string;
  status?: Status;
  online?: boolean;
  setting?: Setting;
  mode?: WorkMode;
  subject?: string;
  ok?: boolean;
  error?: string;
  alert?: Alert;
}

export type Day = "MONDAY" | "TUESDAY" | "WEDNESDAY" | "THURSDAY" | "FRIDAY" | "SATURDAY" | "SUNDAY";
export type RuleAction = "Charge" | "Discharge" | "SelfConsumption";

/** A Manual-mode rule; times "HH:mm" on the battery's clock, end after start (no overnight). */
export interface Rule {
  slot: number;
  start: string;
  end: string;
  days: Day[];
  action: RuleAction;
  powerW: number;
  enabled: boolean;
}

export interface Range {
  min: number;
  max: number;
}

export interface Schedule {
  rules: Rule[];
  maxRules: number;
  chargePowerW: Range;
  dischargePowerW: Range;
  powerStepW: number;
  /** What a rule may do on this battery; absent from older servers (then all three). */
  actions?: RuleAction[];
}

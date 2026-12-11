import type { BmsReading, CallerActivity, Device, DeviceDetails, Energy, EventRow, Health, Incident, Integration, LogPage, Outage, Rule, SamplePoint, Schedule, Session, Setting, SettingValue, ServerInfo, ServerSettings, SetupFinding, WorkMode, Period } from "./types";

/** A reply that isn't 2xx: [status] and the server's error text. */
export class HttpError extends Error {
  constructor(
    readonly status: number,
    message: string,
  ) {
    super(message);
  }
}

const unauthorized = new Set<() => void>();

/** Called when a request finds the browser signed out (the session ran out or the password changed). */
export function onUnauthorized(listener: () => void): () => void {
  unauthorized.add(listener);
  return () => unauthorized.delete(listener);
}

const gone = new Set<() => void>();

/** Called when a call about one battery finds it gone (404): it was removed, here or elsewhere. */
export function onDeviceGone(listener: () => void): () => void {
  gone.add(listener);
  return () => gone.delete(listener);
}

/** Same origin: the cookie goes along; changes carry the header the server requires from browsers. */
async function send(method: "GET" | "POST" | "PUT" | "DELETE", path: string, body?: unknown): Promise<Response> {
  const headers: Record<string, string> = { Accept: "application/json" };
  if (method !== "GET") headers["X-Requested-With"] = "venus-web";
  if (body !== undefined) headers["Content-Type"] = "application/json";
  const response = await fetch(path, { method, headers, body: body === undefined ? undefined : JSON.stringify(body) });
  if (response.status === 401 && !path.startsWith("/api/v2/session")) unauthorized.forEach((l) => l());
  // Only the battery's own paths: a battery that is there can still answer 404 for, say, no schedule.
  if (response.status === 404 && /^\/api\/v2\/devices\/[^/?]+(\/(name|details|settings))?(\?|$)/.test(path)) gone.forEach((l) => l());
  if (!response.ok) throw await failure(response);
  return response;
}

async function request<T>(method: "GET" | "POST" | "PUT" | "DELETE", path: string, body?: unknown): Promise<T> {
  const response = await send(method, path, body);
  return (response.status === 204 ? undefined : await response.json()) as T;
}

async function failure(response: Response): Promise<HttpError> {
  const text = await response.text();
  let message = text;
  try {
    message = (JSON.parse(text) as { error?: string }).error ?? text;
  } catch {
    // Not JSON: a proxy's page; keep the text.
  }
  return new HttpError(response.status, message);
}

const query = (params: Record<string, string | number>) =>
  "?" + Object.entries(params).map(([k, v]) => `${k}=${encodeURIComponent(v)}`).join("&");

/** How a change ended: done (200), or still being applied (202, its outcome follows as a `change` event). */
export type Applied = "done" | "running";

async function change(method: "POST" | "PUT" | "DELETE", path: string, body?: unknown): Promise<Applied> {
  return (await send(method, path, body)).status === 202 ? "running" : "done";
}

/** Every call the page makes; the paths are the server's (docs/api-v2.yaml). */
export const api = {
  session: () => request<Session>("GET", "/api/v2/session"),
  signIn: (secret: string) => request<Session>("POST", "/api/v2/session", { secret }),
  setPassword: (password: string) => request<Session>("POST", "/api/v2/session/password", { password }),
  signOut: () => request<undefined>("DELETE", "/api/v2/session"),
  changePassword: (current: string, password: string) => request<Session>("PUT", "/api/v2/session/password", { current, password }),

  health: () => request<Health>("GET", "/api/v1/health"),
  setup: () => request<SetupFinding[]>("GET", "/api/v2/setup"),
  server: () => request<ServerInfo>("GET", "/api/v2/server"),
  integrations: () => request<Integration[]>("GET", "/api/v2/integrations"),
  saveIntegration: (id: string, change: { enabled?: boolean; values?: Record<string, string>; clear?: string[] }) => request<Integration>("PUT", `/api/v2/integrations/${id}`, change),
  testIntegration: (id: string) => request<{ ok: boolean; text: string }>("POST", `/api/v2/integrations/${id}/test`),
  alertKinds: () => request<Record<string, boolean>>("GET", "/api/v2/alerts/kinds"),
  setAlertKinds: (kinds: Record<string, boolean>) => request<Record<string, boolean>>("PUT", "/api/v2/alerts/kinds", kinds),
  serverSettings: () => request<ServerSettings>("GET", "/api/v2/server/settings"),
  setLogKeepHours: (value: number) => request<ServerSettings>("PUT", "/api/v2/server/settings/logKeepHours", { value }),
  activity: () => request<CallerActivity[]>("GET", "/api/v2/activity"),
  /** Lines after [after] (0: the newest [limit]), oldest first. */
  log: (after: number, limit: number) => request<LogPage>("GET", "/api/v1/log" + query({ after, limit })),
  /** Batteries controlled through the server; none (404) without its MQTT broker. */
  devices: () =>
    request<Device[]>("GET", "/api/v2/devices").catch((e: unknown) => {
      if (e instanceof HttpError && e.status === 404) return [];
      throw e;
    }),
  details: (id: string) => request<DeviceDetails>("GET", `/api/v2/devices/${id}/details`),
  rename: (id: string, name: string) => request<Device>("PUT", `/api/v2/devices/${id}/name`, { name }),
  removeDevice: (id: string) => request<undefined>("DELETE", `/api/v2/devices/${id}`),
  syncClock: (id: string) => change("POST", `/api/v2/devices/${id}/clock/sync`),
  settings: (id: string) => request<Setting[]>("GET", `/api/v2/devices/${id}/settings`),

  samples: (id: string, from: Date, to: Date, points: number) =>
    request<SamplePoint[]>("GET", `/api/v1/devices/${id}/samples` + query({ from: from.toISOString(), to: to.toISOString(), points })),
  outages: (id: string, from: Date, to: Date) =>
    request<Outage[]>("GET", `/api/v1/devices/${id}/outages` + query({ from: from.toISOString(), to: to.toISOString() })),
  events: (id: string, from: Date, limit: number) =>
    request<EventRow[]>("GET", "/api/v1/events" + query({ device: id, from: from.toISOString(), limit })),
  incidents: () => request<Incident[]>("GET", "/api/v1/incidents"),
  schedule: (id: string) => request<Schedule>("GET", `/api/v2/devices/${id}/schedule`),
  setMode: (id: string, mode: WorkMode) => change("PUT", `/api/v2/devices/${id}/mode`, { mode }),
  setSetting: (id: string, setting: string, value: SettingValue) => change("PUT", `/api/v2/devices/${id}/settings/${setting}`, { value }),
  saveRule: (id: string, rule: Rule) => change("PUT", `/api/v2/devices/${id}/schedule/rules/${rule.slot}`, rule),
  deleteRule: (id: string, slot: number) => change("DELETE", `/api/v2/devices/${id}/schedule/rules/${slot}`),
  /** The period that holds [date] ("2026-12-08"), with its buckets (hours, days, months or years). */
  energy: (id: string, period: Period, date: string) => request<Energy>("GET", `/api/v1/devices/${id}/energy` + query({ period, date })),
  bms: (id: string, from: Date, to: Date, points: number) =>
    request<BmsReading[]>("GET", `/api/v1/devices/${id}/bms` + query({ from: from.toISOString(), to: to.toISOString(), points })),
  /** The newest BMS reading; null when none was read yet (404). */
  bmsLatest: (id: string) =>
    request<BmsReading>("GET", `/api/v1/devices/${id}/bms/latest`).catch((e: unknown) => {
      if (e instanceof HttpError && e.status === 404) return null;
      throw e;
    }),
  energyToday: (id: string) => request<Energy>("GET", `/api/v1/devices/${id}/energy?period=day`),
};
